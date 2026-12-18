package io.combatturbo.agent;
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
    /** Collects obfuscated pre-existing member names containing '.' from the unmodified input class. */
    static Set<String> dottedNames(byte[] bytes){
        if(bytes==null)return Set.of();
        Set<String> found=new HashSet<>();
        new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9){
            void note(String s){if(s!=null&&s.indexOf('.')>=0)found.add(s);}
            void noteHandle(Handle h){if(h!=null)note(h.getName());}
            @Override public FieldVisitor visitField(int a,String n,String d,String s,Object v){note(n);return null;}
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
        @Override protected boolean isInterface(Type t){return h.isInterface(t.getInternalName());}
        @Override protected Type getSuperClass(Type t){String p=h.parent(t.getInternalName());return p==null?null:Type.getObjectType(p);}
        @Override protected boolean isAssignableFrom(Type t,Type s){return h.assign(t.getInternalName(),s.getInternalName());}
        @Override protected Class<?> getClass(Type t){throw new IllegalArgumentException("refusing reflective verifier fallback: "+t);}
    }
}
