package io.combatturbo.agent;
import java.io.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.tree.analysis.*;
import org.objectweb.asm.util.CheckClassAdapter;
final class BytecodeChecks {
    static ClassNode read(byte[] bytes){ClassNode n=new ClassNode();new ClassReader(bytes).accept(n,ClassReader.EXPAND_FRAMES);return n;}
    static ClassNode verify(byte[] bytes,Hierarchy h) throws AnalyzerException {return verify(null,bytes,h);}
    static ClassNode verify(byte[] originalBytes,byte[] bytes,Hierarchy h) throws AnalyzerException {
        Set<String> allowed=dottedNames(originalBytes);
        ClassVisitor checker=new CheckClassAdapter(new ClassNode(),false);
        if(!allowed.isEmpty())checker=new SanitizePreExistingDotted(checker,allowed);
        new ClassReader(bytes).accept(checker,ClassReader.EXPAND_FRAMES);
        ClassNode out=read(bytes);
        var typed=new HeaderVerifier(out,h);
        for(MethodNode m:out.methods){
            if((m.access&(Opcodes.ACC_ABSTRACT|Opcodes.ACC_NATIVE))!=0)continue;
            new Analyzer<>(new BasicVerifier()).analyze(out.name,m);
            new Analyzer<>(typed).analyze(out.name,m);
        }return out;
    }
    /** Fast pure-byte check matching HotSpot's strict CFLH field/method name verification (including NameAndType refs). */
    static boolean hasDottedMemberName(byte[] bytes){
        if(bytes==null)return false;
        try(DataInputStream in=new DataInputStream(new ByteArrayInputStream(bytes))){
            if(in.readInt()!=0xCAFEBABE)return true;
            in.readUnsignedShort(); // minor
            in.readUnsignedShort(); // major
            int cpCount=in.readUnsignedShort();
            String[] utf8=new String[cpCount];
            int[] natNameIdx=null;
            int natCount=0;
            for(int i=1;i<cpCount;i++){
                int tag=in.readUnsignedByte();
                switch(tag){
                    case 1 -> utf8[i]=in.readUTF();
                    case 3,4,9,10,11,17,18 -> in.readInt();
                    case 5,6 -> { in.readLong(); i++; }
                    case 7,8,16,19,20 -> in.readUnsignedShort();
                    case 12 -> {
                        int nameIdx=in.readUnsignedShort();
                        in.readUnsignedShort(); // descriptor_index
                        if(natNameIdx==null)natNameIdx=new int[16];
                        else if(natCount==natNameIdx.length)natNameIdx=Arrays.copyOf(natNameIdx,natNameIdx.length*2);
                        natNameIdx[natCount++]=nameIdx;
                    }
                    case 15 -> { in.readUnsignedByte(); in.readUnsignedShort(); }
                    default -> { return !dottedNames(bytes).isEmpty(); }
                }
            }
            for(int i=0;i<natCount;i++){
                int idx=natNameIdx[i];
                if(idx>0&&idx<cpCount&&utf8[idx]!=null&&utf8[idx].indexOf('.')>=0)return true;
            }
            in.readUnsignedShort(); // access_flags
            in.readUnsignedShort(); // this_class
            in.readUnsignedShort(); // super_class
            int ifCount=in.readUnsignedShort();
            skipFully(in,ifCount*2L);
            for(int section=0;section<2;section++){ // fields, then methods
                int memberCount=in.readUnsignedShort();
                for(int i=0;i<memberCount;i++){
                    in.readUnsignedShort(); // access_flags
                    int nameIdx=in.readUnsignedShort();
                    in.readUnsignedShort(); // descriptor_index
                    if(nameIdx>0&&nameIdx<cpCount&&utf8[nameIdx]!=null&&utf8[nameIdx].indexOf('.')>=0)return true;
                    int attrCount=in.readUnsignedShort();
                    for(int j=0;j<attrCount;j++){
                        in.readUnsignedShort(); // attribute_name_index
                        long attrLen=in.readInt()&0xFFFFFFFFL;
                        skipFully(in,attrLen);
                    }
                }
            }
            return false;
        }catch(Throwable ignored){
            return !dottedNames(bytes).isEmpty();
        }
    }
    private static void skipFully(DataInputStream in,long count) throws IOException {
        long remaining=count;
        while(remaining>0){
            long skipped=in.skip(remaining);
            if(skipped<=0){
                if(in.read()<0)throw new EOFException();
                remaining--;
            }else{
                remaining-=skipped;
            }
        }
    }
    /** Collects dotted member/handle/invokedynamic/annotation names visible in class bytes. */
    static Set<String> dottedNames(byte[] bytes){
        if(bytes==null)return Set.of();
        Set<String> found=new HashSet<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9){
            void note(String s){if(s!=null&&s.indexOf('.')>=0)found.add(s);}
            void noteHandle(Handle h){if(h!=null)note(h.getName());}
            void noteValue(Object v){
                if(v instanceof Type t){note(t.getInternalName());note(t.getDescriptor());}
                else if(v instanceof Handle h)noteHandle(h);
            }
            AnnotationVisitor annotation(AnnotationVisitor av){
                if(av==null)av=new AnnotationVisitor(Opcodes.ASM9){};
                return new AnnotationVisitor(Opcodes.ASM9,av){
                    @Override public void visit(String n,Object v){note(n);noteValue(v);super.visit(n,v);}
                    @Override public void visitEnum(String n,String d,String v){note(n);note(d);note(v);super.visitEnum(n,d,v);}
                    @Override public AnnotationVisitor visitAnnotation(String n,String d){note(n);note(d);return annotation(super.visitAnnotation(n,d));}
                    @Override public AnnotationVisitor visitArray(String n){note(n);return annotation(super.visitArray(n));}
                };
            }
            @Override public AnnotationVisitor visitAnnotation(String d,boolean v){note(d);return annotation(super.visitAnnotation(d,v));}
            @Override public AnnotationVisitor visitTypeAnnotation(int r,TypePath p,String d,boolean v){note(d);return annotation(super.visitTypeAnnotation(r,p,d,v));}
            @Override public void visitOuterClass(String o,String n,String d){note(n);}
            @Override public FieldVisitor visitField(int a,String n,String d,String s,Object v){
                note(n);
                return new FieldVisitor(Opcodes.ASM9,super.visitField(a,n,d,s,v)){
                    @Override public AnnotationVisitor visitAnnotation(String fd,boolean vis){note(fd);return annotation(super.visitAnnotation(fd,vis));}
                    @Override public AnnotationVisitor visitTypeAnnotation(int r,TypePath p,String fd,boolean vis){note(fd);return annotation(super.visitTypeAnnotation(r,p,fd,vis));}
                };
            }
            @Override public RecordComponentVisitor visitRecordComponent(String n,String d,String s){
                note(n);
                RecordComponentVisitor rv=super.visitRecordComponent(n,d,s);
                if(rv==null)rv=new RecordComponentVisitor(Opcodes.ASM9){};
                return new RecordComponentVisitor(Opcodes.ASM9,rv){
                    @Override public AnnotationVisitor visitAnnotation(String fd,boolean vis){note(fd);return annotation(super.visitAnnotation(fd,vis));}
                    @Override public AnnotationVisitor visitTypeAnnotation(int r,TypePath p,String fd,boolean vis){note(fd);return annotation(super.visitTypeAnnotation(r,p,fd,vis));}
                };
            }
            @Override public MethodVisitor visitMethod(int a,String n,String d,String s,String[] e){
                note(n);
                return new MethodVisitor(Opcodes.ASM9){
                    @Override public void visitFieldInsn(int op,String o,String fn,String fd){note(fn);}
                    @Override public void visitMethodInsn(int op,String o,String mn,String md,boolean itf){note(mn);}
                    @Override public void visitInvokeDynamicInsn(String mn,String md,Handle bsm,Object...args){
                        note(mn);noteHandle(bsm);
                        for(Object arg:args)if(arg instanceof Handle h)noteHandle(h);
                    }
                    @Override public void visitLdcInsn(Object v){if(v instanceof Handle h)noteHandle(h);}
                    @Override public void visitLocalVariable(String vn,String vd,String vs,Label st,Label en,int i){note(vn);}
                    @Override public void visitParameter(String pn,int pa){note(pn);}
                    @Override public AnnotationVisitor visitAnnotation(String d,boolean v){note(d);return annotation(super.visitAnnotation(d,v));}
                    @Override public AnnotationVisitor visitTypeAnnotation(int r,TypePath p,String d,boolean v){note(d);return annotation(super.visitTypeAnnotation(r,p,d,v));}
                    @Override public AnnotationVisitor visitParameterAnnotation(int p,String d,boolean v){note(d);return annotation(super.visitParameterAnnotation(p,d,v));}
                    @Override public AnnotationVisitor visitAnnotationDefault(){return annotation(super.visitAnnotationDefault());}
                    @Override public AnnotationVisitor visitInsnAnnotation(int r,TypePath p,String d,boolean v){note(d);return annotation(super.visitInsnAnnotation(r,p,d,v));}
                    @Override public AnnotationVisitor visitTryCatchAnnotation(int r,TypePath p,String d,boolean v){note(d);return annotation(super.visitTryCatchAnnotation(r,p,d,v));}
                    @Override public AnnotationVisitor visitLocalVariableAnnotation(int r,TypePath p,Label[] st,Label[] en,int[] ix,String d,boolean v){note(d);return annotation(super.visitLocalVariableAnnotation(r,p,st,en,ix,d,v));}
                };
            }
        },0);
        return found.isEmpty()?Set.of():Set.copyOf(found);
    }
    /** Sanitizes ONLY pre-existing dotted names during CheckClassAdapter pass; newly introduced illegal names still fail. */
    private static final class SanitizePreExistingDotted extends ClassVisitor {
        final Set<String> allowed;
        SanitizePreExistingDotted(ClassVisitor cv,Set<String> allowed){super(Opcodes.ASM9,cv);this.allowed=allowed;}
        String fix(String s){return s!=null&&allowed.contains(s)?s.replace('.','$'):s;}
        Handle fixHandle(Handle h){
            if(h==null)return null;
            String n=fix(h.getName());
            return n==h.getName()?h:new Handle(h.getTag(),h.getOwner(),n,h.getDesc(),h.isInterface());
        }
        @Override public FieldVisitor visitField(int a,String n,String d,String s,Object v){return super.visitField(a,fix(n),d,s,v);}
        @Override public MethodVisitor visitMethod(int a,String n,String d,String s,String[] e){
            MethodVisitor mv=super.visitMethod(a,fix(n),d,s,e);
            if(mv==null)return null;
            return new MethodVisitor(Opcodes.ASM9,mv){
                @Override public void visitFieldInsn(int op,String o,String fn,String fd){super.visitFieldInsn(op,o,fix(fn),fd);}
                @Override public void visitMethodInsn(int op,String o,String mn,String md,boolean itf){super.visitMethodInsn(op,o,fix(mn),md,itf);}
                @Override public void visitInvokeDynamicInsn(String mn,String md,Handle bsm,Object...args){
                    Object[] copy=args.clone();
                    for(int i=0;i<copy.length;i++)if(copy[i] instanceof Handle h)copy[i]=fixHandle(h);
                    super.visitInvokeDynamicInsn(fix(mn),md,fixHandle(bsm),copy);
                }
                @Override public void visitLdcInsn(Object v){super.visitLdcInsn(v instanceof Handle h?fixHandle(h):v);}
                @Override public void visitLocalVariable(String vn,String vd,String vs,Label st,Label en,int i){super.visitLocalVariable(fix(vn),vd,vs,st,en,i);}
                @Override public void visitParameter(String pn,int pa){super.visitParameter(fix(pn),pa);}
            };
        }
    }
    static final class HeaderVerifier extends SimpleVerifier {
        final Hierarchy h;
        HeaderVerifier(ClassNode n,Hierarchy h){super(Opcodes.ASM9,Type.getObjectType(n.name),n.superName==null?null:Type.getObjectType(n.superName),n.interfaces.stream().map(Type::getObjectType).toList(),(n.access&Opcodes.ACC_INTERFACE)!=0);this.h=h;}
        // A ternary in GraphicsLib feeds Integer/String into indy(Serializable). Preserve this
        // proven common interface rather than merging to Object and invoking a reflective fallback.
        @Override public BasicValue merge(BasicValue a,BasicValue b){
            Type x=a.getType(),y=b.getType();
            if(h.textureMerge && x!=null && y!=null && x.getSort()==Type.OBJECT && y.getSort()==Type.OBJECT
                && h.verifiedSerializablePair(x.getInternalName(),y.getInternalName()))
                return newValue(Type.getObjectType("java/io/Serializable"));
            return super.merge(a,b);
        }
        @Override protected boolean isInterface(Type t){return h.isInterface(t.getInternalName());}
        @Override protected Type getSuperClass(Type t){String p=h.parent(t.getInternalName());return p==null?null:Type.getObjectType(p);}
        @Override protected boolean isAssignableFrom(Type t,Type s){return h.assign(t.getInternalName(),s.getInternalName());}
        // Replicates SimpleVerifier's interface fallback ("Object.class.isAssignableFrom(v) == true"
        // for every reference type) without going through reflection. BasicShipAI contains a frame
        // where a merged Object-typed value flows into an interface-typed receiver; the raw class
        // itself fails verify() if this fallback is delegated to getClass(). Only the dedicated
        // reflective-fallback marker is caught: missing/corrupt class headers (from Hierarchy) and
        // primitive receivers still propagate and fail closed. Both class headers must resolve.
        @Override protected boolean isSubTypeOf(BasicValue value,BasicValue expected){
            try{return super.isSubTypeOf(value,expected);}
            catch(ReflectiveFallback fallback){
                Type e=expected.getType(),v=value.getType();
                if(e!=null&&e.getSort()==Type.OBJECT&&v!=null&&(v.getSort()==Type.OBJECT||v.getSort()==Type.ARRAY)
                    &&h.isInterface(e.getInternalName())){
                    Type ref=v.getSort()==Type.ARRAY?v.getElementType():v;
                    if(ref.getSort()==Type.OBJECT)h.isInterface(ref.getInternalName());
                    return true;
                }
                throw fallback;
            }
        }
        @Override protected Class<?> getClass(Type t){throw new ReflectiveFallback("refusing reflective verifier fallback: "+t);}
        private static final class ReflectiveFallback extends IllegalArgumentException{
            ReflectiveFallback(String message){super(message);}
        }
    }
}
