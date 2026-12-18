package io.combatturbo.agent;

import java.io.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.ShapePatch.seq;

final class Wave3Tess {
    static final String T="com/fs/starfarer/util/Tesselator", B="com/fs/starfarer/combat/E/o0OO",
        C="com/fs/starfarer/util/oo0O", D="com/fs/starfarer/util/Object",
        V="org/lwjgl/util/vector/Vector2f", GL="org/lwjgl/opengl/GL11",
        IMPL="org/lwjgl/util/glu/tessellation/GLUtessellatorImpl", CB="org/lwjgl/util/glu/GLUtessellatorCallback",
        CAP="io/combatturbo/agent/TessCapture", TMPL="io/combatturbo/agent/TessTemplate",
        CACHE="io$ct$tessCache", CAPTURE="io$ct$capture", OBJ="Ljava/lang/Object;",
        CAPD="L"+CAP+";", ARG="(L"+B+";FFF", DRAW=ARG+")V", ID=Config.TESSELATOR_BOUNDS;
    static final String B_RC10="com/fs/starfarer/combat/E/String", C_RC10="com/fs/starfarer/util/P";
    static String boundsOwner(boolean rc10){return rc10?B_RC10:B;}
    static String callbackOwner(boolean rc10){return rc10?C_RC10:C;}
    static String arrayField(boolean rc10){return rc10?"o00000":"super";}
    static String drawName(boolean rc10){return rc10?"super":"o00000";}
    static String geomDesc(boolean rc10){return "(L"+boundsOwner(rc10)+";)Ljava/util/List;";}
    static final int CARRIER=ACC_PUBLIC|ACC_TRANSIENT|ACC_SYNTHETIC;
    static List<CombatPatch> patches(){return List.of(new TessPatch());}
    static final class TessPatch implements CombatPatch {
        public String id(){return ID;}
        public String description(){return "Replay byte-exact hull bounds GLU primitives on unchanged geometry and color";}
        public boolean defaultEnabled(){return true;}
        public boolean targetCandidateFilter(String n){
            var profile=VersionProfile.current();
            return T.equals(n)||(profile==VersionProfile.UNKNOWN
                ? B.equals(n)||C.equals(n)||B_RC10.equals(n)||C_RC10.equals(n)
                : boundsOwner(profile.isRc10()).equals(n)||callbackOwner(profile.isRc10()).equals(n));
        }
        public MatchPlan inspect(ClassNode n){
            return targetCandidateFilter(n.name)&&n.fields.stream().noneMatch(f->f.name.startsWith("io$ct$"))&&
                n.methods.stream().noneMatch(m->m.name.startsWith("io$ct$"))?
                MatchPlan.hit(ID,"Verified bounds/callback/GLU contract"):MatchPlan.miss(ID+": foreign owner or injected member");
        }
        public MatchPlan inspectDependencies(ClassLoader loader,ClassNode actual,MatchPlan plan){
            try {
                if(loader==null||Class.forName(CAP.replace('/','.'),false,loader)!=TessCapture.class)
                    return MatchPlan.miss(ID+": runtime bridge invisible");
                var profile=VersionProfile.detect(loader);
                if(profile==VersionProfile.UNKNOWN)return MatchPlan.miss(ID+": unknown core symbols");
                boolean rc10=profile.isRc10();
                if(!Set.of(T,boundsOwner(rc10),callbackOwner(rc10)).contains(actual.name))
                    return MatchPlan.miss(ID+": defining loader/profile mismatch");
                for(String owner:TessShape.owners(rc10)){
                    try(var in=loader.getResourceAsStream(owner+".class")){
                        if(in==null)return MatchPlan.miss(ID+": absent "+owner);
                        var reference=BytecodeChecks.read(in.readAllBytes());
                        String reason=TessShape.check(reference,rc10);
                        if(!owner.equals(reference.name)||reason!=null)
                            return MatchPlan.miss(ID+": resource drift "+owner+" "+reason);
                        if(owner.equals(actual.name)&&(!Arrays.equals(Emitter.serialized(actual),Emitter.serialized(reference))||TessShape.check(actual,rc10)!=null))
                            return MatchPlan.miss(ID+": incoming transformation drift "+owner);
                    }catch(IllegalArgumentException|IndexOutOfBoundsException invalid){
                        return MatchPlan.miss(ID+": invalid resource "+owner);
                    }
                }
                return new MatchPlan(true,rc10?"RC10":"RC8","",plan.reason());
            }catch(Exception|LinkageError e){return MatchPlan.miss(ID+": dependency guard "+e);}
        }
        public void apply(ClassNode n,MatchPlan p){
            var e=new Emitter("RC10".equals(p.method()));
            if(e.B.equals(n.name))e.bounds(n);
            else if(e.C.equals(n.name))e.callback(n);
            else if(T.equals(n.name))e.tesselator(n);
            else throw new IllegalArgumentException(n.name);
        }
        public boolean postVerify(ClassNode n){
            boolean rc10=B_RC10.equals(n.name)||C_RC10.equals(n.name)||
                (T.equals(n.name)&&n.methods.stream().anyMatch(m->m.name.equals(drawName(true))&&m.desc.equals("(L"+B_RC10+";FFF)V")));
            return new Emitter(rc10).verify(n);
        }
    }
    private static final class Emitter {
        private final String B,C,ARG,DRAW,vertexArray,drawName;
        Emitter(boolean rc10){
            B=boundsOwner(rc10); C=callbackOwner(rc10); ARG="(L"+B+";FFF"; DRAW=ARG+")V"; vertexArray=arrayField(rc10); drawName=Wave3Tess.drawName(rc10);
        }
        boolean verify(ClassNode n){
            if(B.equals(n.name))return field(n,CACHE,CARRIER,OBJ) && invokes(n,"clone","()L"+B+";",B,CACHE,PUTFIELD)==1;
            if(C.equals(n.name))return field(n,CAPTURE,CARRIER,OBJ) && invokes(n,"begin","(I)V",CAP,"onBegin",INVOKEVIRTUAL)==1 &&
                    invokes(n,"vertex","("+OBJ+")V",CAP,"onVertex",INVOKEVIRTUAL)==1 &&
                    invokes(n,"end","()V",CAP,"onEnd",INVOKEVIRTUAL)==1 &&
                    invokes(n,"error","(I)V",CAP,"onError",INVOKEVIRTUAL)==1;
            return T.equals(n.name)&&field(n,"io$ct$ready",ACC_PRIVATE|ACC_STATIC|ACC_FINAL|ACC_SYNTHETIC,"Z") &&
                    invokes(n,drawName,DRAW,T,"io$ct$prepare",INVOKESTATIC)==1 &&
                    invokes(n,drawName,DRAW,T,"io$ct$publish",INVOKESTATIC)==1 &&
                    invokes(n,drawName,DRAW,C,CAPTURE,PUTFIELD)==1 &&
                    invokes(n,"io$ct$replay","(Lio/combatturbo/agent/TessReplayEntry;)V",GL,"glVertex3d",INVOKESTATIC)==1 &&
                    invokes(n,"io$ct$replay","(Lio/combatturbo/agent/TessReplayEntry;)V",GL,"glColor3d",INVOKESTATIC)==1;
        }
        private static byte[] serialized(ClassNode n){var w=new ClassWriter(0);n.accept(w);return w.toByteArray();}
        private static MethodNode method(ClassNode n,String name,String desc){
            return n.methods.stream().filter(m->m.name.equals(name)&&m.desc.equals(desc)).findFirst().orElseThrow();
        }
        private static boolean field(ClassNode n,String name,int access,String desc){
            return n.fields.stream().anyMatch(f->f.name.equals(name)&&f.access==access&&f.desc.equals(desc));
        }
        private static long invokes(ClassNode n,String m,String d,String owner,String name,int opcode){
            return Arrays.stream(method(n,m,d).instructions.toArray()).filter(i->i.getOpcode()==opcode&&
                (i instanceof MethodInsnNode x&&x.owner.equals(owner)&&x.name.equals(name)||
                 i instanceof FieldInsnNode f&&f.owner.equals(owner)&&f.name.equals(name))).count();
        }
        private static AbstractInsnNode at(MethodNode m,int op){
            return Arrays.stream(m.instructions.toArray()).filter(i->i.getOpcode()==op).findFirst().orElseThrow();
        }
        private static InsnNode op(int op){return new InsnNode(op);}
        private static VarInsnNode v(int op,int slot){return new VarInsnNode(op,slot);}
        private static FieldInsnNode f(int op,String o,String name,String desc){return new FieldInsnNode(op,o,name,desc);}
        private static MethodInsnNode c(int op,String o,String name,String desc){return new MethodInsnNode(op,o,name,desc,false);}
        private void bounds(ClassNode n){
            n.fields.add(new FieldNode(CARRIER,CACHE,OBJ,null,null));
            var clone=method(n,"clone","()L"+B+";");
            // Only the successful return is cleared; catch-path null return is untouched.
            clone.instructions.insertBefore(at(clone,ARETURN),seq(op(DUP),op(ACONST_NULL),f(PUTFIELD,B,CACHE,OBJ)));
        }
        private void callback(ClassNode n){
            n.fields.add(new FieldNode(CARRIER,CAPTURE,OBJ,null,null));
            var error=new MethodNode(ACC_PUBLIC,"error","(I)V",null,null);
            error.instructions.add(op(RETURN));n.methods.add(error);
            hook(method(n,"begin","(I)V"),"onBegin","(I)V",v(ILOAD,1));
            hook(method(n,"end","()V"),"onEnd","()V");
            hook(method(n,"vertex","("+OBJ+")V"),"onVertex","([D)V",v(ALOAD,2),f(GETFIELD,D,vertexArray,"[D"));
            hook(error,"onError","()V");
        }
        private void hook(MethodNode m,String name,String desc,AbstractInsnNode... inputs){
            var no=new LabelNode();var done=new LabelNode();
            var x=seq(v(ALOAD,0),f(GETFIELD,C,CAPTURE,OBJ),op(DUP),new JumpInsnNode(IFNULL,no),new TypeInsnNode(CHECKCAST,CAP));
            for(var i:inputs)x.add(i);
            x.add(seq(c(INVOKEVIRTUAL,CAP,name,desc),new JumpInsnNode(GOTO,done),no,op(POP),done));
            m.instructions.insertBefore(at(m,RETURN),x);
        }
        private static InsnList args(){return seq(v(ALOAD,0),v(FLOAD,1),v(FLOAD,2),v(FLOAD,3));}
        private void tesselator(ClassNode n){
            n.fields.add(new FieldNode(ACC_PRIVATE|ACC_STATIC|ACC_FINAL|ACC_SYNTHETIC,"io$ct$ready","Z",null,null));
            addTemplate(n);
            var clinit=method(n,"<clinit>","()V");
            clinit.instructions.insertBefore(at(clinit,RETURN),seq(new LdcInsnNode(Type.getObjectType(B)),new LdcInsnNode(Type.getObjectType(C)),
                c(INVOKESTATIC,CAP,"carriersReady","(Ljava/lang/Class;Ljava/lang/Class;)Z"),f(PUTSTATIC,T,"io$ct$ready","Z")));
            var m=method(n,drawName,DRAW);
            var callbackStore=Arrays.stream(m.instructions.toArray()).filter(i->i instanceof VarInsnNode s&&s.getOpcode()==ASTORE&&s.var==5).findFirst().orElseThrow();
            var normalReturn=at(m,RETURN);
            int cap=m.maxLocals++;
            var vanilla=new LabelNode();var prologue=args();
            prologue.add(seq(c(INVOKESTATIC,T,"io$ct$prepare",ARG+")"+CAPD),v(ASTORE,cap),
                v(ALOAD,cap),f(GETSTATIC,CAP,"HIT",CAPD),new JumpInsnNode(IF_ACMPNE,vanilla),op(RETURN),vanilla));
            m.instructions.insert(prologue);
            var noCapture=new LabelNode();
            m.instructions.insert(callbackStore,seq(v(ALOAD,cap),new JumpInsnNode(IFNULL,noCapture),
                v(ALOAD,5),v(ALOAD,cap),f(PUTFIELD,C,CAPTURE,OBJ),
                v(ALOAD,4),new LdcInsnNode(100103),v(ALOAD,5),c(INVOKEVIRTUAL,IMPL,"gluTessCallback","(IL"+CB+";)V"),noCapture));
            var end=new LabelNode();var epilogue=seq(v(ALOAD,cap),new JumpInsnNode(IFNULL,end));
            epilogue.add(args());epilogue.add(seq(v(ALOAD,cap),c(INVOKESTATIC,T,"io$ct$publish",ARG+CAPD+")V"),end));
            m.instructions.insertBefore(normalReturn,epilogue);
        }
        private void addTemplate(ClassNode n){
            var r=new SimpleRemapper(Map.of(TMPL,T,TMPL+"$Bounds",B,TMPL+"$Seg",B+"$o",TMPL+"$Vec",V,TMPL+"$Gl",GL));
            try(var in=Wave3Tess.class.getResourceAsStream("TessTemplate.class")){
                var visitor=new ClassVisitor(ASM9){
                    @Override public MethodVisitor visitMethod(int a,String name,String desc,String s,String[] e){
                        if(!name.startsWith("io$ct$"))return null;
                        var m=new MethodNode(a|ACC_SYNTHETIC,name,r.mapMethodDesc(desc),null,e);
                        n.methods.add(m);return new MethodRemapper(m,r);
                    }
                };
                new ClassReader(Objects.requireNonNull(in)).accept(visitor,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
            }catch(IOException e){throw new UncheckedIOException(e);}
        }
    }
}
