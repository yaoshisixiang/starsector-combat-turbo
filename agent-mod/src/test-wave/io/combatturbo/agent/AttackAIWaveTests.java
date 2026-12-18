package io.combatturbo.agent;

import java.net.*;
import java.nio.file.*;
import java.util.*;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;
import org.lwjgl.util.vector.Vector2f;
import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.CollisionGridPatch.*;
import static io.combatturbo.agent.AttackAIFastpathPatch.*;

public final class AttackAIWaveTests {
    public static void main(String...args) throws Exception {
        Path core=Path.of(args[0]);
        var patch=new AttackAIFastpathPatch();
        byte[] in=WaveTests.jar(core.resolve("starfarer_obf.jar"),TARGET);
        try(var files=Files.list(core);
            var loader=new URLClassLoader(files.filter(p->p.toString().endsWith(".jar")).map(p->{
                try{return p.toUri().toURL();}catch(MalformedURLException e){throw new IllegalArgumentException(e);}
                        }).toArray(URL[]::new),AttackAIWaveTests.class.getClassLoader()){
                @Override protected Class<?> findClass(String name)throws ClassNotFoundException {
                    if(!name.equals(UT.replace('/','.'))) return super.findClass(name);
                    try(var input=getResourceAsStream(UT+".class")){
                        var reader=new ClassReader(input);var out=new ClassWriter(0);
                        reader.accept(new ClassRemapper(out,new Remapper(){
                            @Override public String mapFieldName(String owner,String name,String desc){return name.replace('.','$');}
                            @Override public String mapMethodName(String owner,String name,String desc){return name.replace('.','$');}
                        }),0);
                        byte[] b=out.toByteArray();return defineClass(name,b,0,b.length);
                    }catch(java.io.IOException e){throw new ClassNotFoundException(name,e);}
                }
            }; var profile=VersionProfile.detect(loader).enter()) {
            var engine=new PatchEngine(new Config(new Properties()),List.of(patch));
            var n=BytecodeChecks.read(in);
            WaveTests.ok(patch.inspectDependencies(loader,n,patch.inspect(n)).matched(),"Utils nonescape contracts");
            AttackAIFastpathPatch.Plan p=scan(n);
            // Dependency drift: keep the referenced method signature but replace its
            // in-place normalization body. The real target bytes must stay untouched.
            ClassNode alteredUtils;
            try(var s=loader.getResourceAsStream(UT+".class")){alteredUtils=BytecodeChecks.read(s.readAllBytes());}
            var norm=(MethodInsnNode)p.a().get(p.first()+6);
            var altered=method(alteredUtils,norm.name,norm.desc);
            altered.instructions.clear();
            altered.instructions.add(seq(ld(0),new InsnNode(ARETURN)));
            var changedUtils=WaveTests.bytes(alteredUtils);
            var driftLoader=new ClassLoader(loader){
                @Override public java.io.InputStream getResourceAsStream(String name){
                    return name.equals(UT+".class")?new java.io.ByteArrayInputStream(changedUtils):super.getResourceAsStream(name);
                }
            };
            WaveTests.ok(!patch.inspectDependencies(driftLoader,n,patch.inspect(n)).matched(),"Utils normalization dependency drift");
            WaveTests.ok(engine.transform(driftLoader,TARGET,null,null,in)==null
                &&TurboRuntime.entry(patch.id()).state()==TurboRuntime.State.SKIPPED_STRUCTURAL,"dependency drift fail-open");
            // Descriptor-preserving drift in the matched, nonescaping math chain.
            var copy=(MethodInsnNode)p.a().get(p.third()+4);
            copy.name="unmatchedNormalise";
            byte[] drift=WaveTests.bytes(n);
            byte[] saved=drift.clone();
            WaveTests.ok(engine.transform(loader,TARGET,null,null,drift)==null
                &&TurboRuntime.entry(patch.id()).state()==TurboRuntime.State.SKIPPED_STRUCTURAL
                &&Arrays.equals(drift,saved),"vector drift fail-open");
            byte[] edited=engine.transform(loader,TARGET,null,null,in);
            WaveTests.ok(edited!=null&&TurboRuntime.entry(patch.id()).state()==TurboRuntime.State.APPLIED,TurboRuntime.snapshot());
            WaveTests.ok(engine.transform(loader,TARGET,null,null,edited)==null,"ownership idempotence");
            var raw=BytecodeChecks.read(in);
            var patched=BytecodeChecks.read(edited);
            var oldCode=ops(attackMethod(raw));
            var newCode=ops(attackMethod(patched));
            var oldRandom=ShapePatch.count(oldCode,i->invoke(i,INVOKESTATIC,"java/lang/Math","random","()D"));
            WaveTests.ok(oldRandom>0&&oldRandom==ShapePatch.count(newCode,i->invoke(i,INVOKESTATIC,"java/lang/Math","random","()D")),
                "no edits to stock attack RNG sites");
            differential(loader,scan(raw),patched);
            System.out.printf("PASS AttackAIModule real %d -> %d APPLIED; CheckClassAdapter, BasicVerifier, header SimpleVerifier; structural drift unchanged; idempotent%n",in.length,edited.length);
        }
    }

    public static final class Motion {
        public final Vector2f loc, vel;
        public Runnable velocityHook;
        Motion(float x,float y,float vx,float vy){loc=new Vector2f(x,y);vel=new Vector2f(vx,vy);}
        public Vector2f getLocation(){return loc;}
        public Vector2f getVelocity(){if(velocityHook!=null)velocityHook.run();return vel;}
    }
    static Class<?> fixture(ClassLoader loader,Plan p,ClassNode edited) throws Exception {
        boolean fast=edited!=null;
        String self="io/combatturbo/agent/AttackVectorFixture"+(fast?"Fast":"Original");
        String motion=Type.getInternalName(Motion.class), md="L"+motion+";";
        var cv=new ClassWriter(ClassWriter.COMPUTE_MAXS|ClassWriter.COMPUTE_FRAMES);
        cv.visit(V17,ACC_PUBLIC,self,null,"java/lang/Object",null);
        var c=cv.visitMethod(ACC_PUBLIC,"<init>","()V",null,null);
        c.visitCode();c.visitVarInsn(ALOAD,0);c.visitMethodInsn(INVOKESPECIAL,"java/lang/Object","<init>","()V",false);
        c.visitInsn(RETURN);c.visitMaxs(0,0);c.visitEnd();
        var mm=new MethodNode(ACC_PUBLIC,"run","("+md+md+")[F",null,null);
        AbstractInsnNode from=p.a().get(p.start()), through=p.a().get(p.finish());
        int own=1;
        var labels=new HashMap<LabelNode,LabelNode>();
        if(fast){
            var realMethod=attackMethod(edited);var a=ops(realMethod);
            own=slot(a.get(2),ASTORE);mm.instructions.add(seq(ld(1),new VarInsnNode(ASTORE,own)));
            int guard=one(a,i->invoke(i,INVOKESTATIC,SCRATCH,"acquire","(Ljava/lang/Class;)"+AttackAIFastpathPatch.ARRAY),"math fixture scratch");
            from=a.get(guard-1);
            var h=realMethod.tryCatchBlocks.get(0);
            int hIndex=a.indexOf(real(h.handler));
            through=((JumpInsnNode)a.get(hIndex-1)).label;
            for(var i:realMethod.instructions)if(i instanceof LabelNode l)labels.put(l,new LabelNode());
            mm.tryCatchBlocks.add(new TryCatchBlockNode(labels.get(h.start),labels.get(h.end),labels.get(h.handler),null));
        }else for(var i:p.m().instructions)if(i instanceof LabelNode l)labels.put(l,new LabelNode());
        for(var i=from;i!=null;i=i.getNext()){
            if(!fast&&i instanceof FieldInsnNode f&&f.owner.equals(TARGET)){
                mm.instructions.remove(mm.instructions.getLast());
                mm.instructions.add(ld(1));
            }else if(i.getOpcode()>=0||i instanceof LabelNode){
                var copy=i.clone(labels);
                if(copy instanceof FieldInsnNode f&&f.owner.equals(TARGET))f.owner=self;
                if(copy instanceof MethodInsnNode v&&v.owner.equals(SHIP))v.owner=motion;
                mm.instructions.add(copy);
            }
            if(i==through)break;
        }
        // Capture dot, relative speed, and angle from the same scalar stores.
        mm.instructions.add(seq(new InsnNode(ICONST_3),new IntInsnNode(NEWARRAY,T_FLOAT)));
        for(int i=0;i<3;i++)mm.instructions.add(seq(new InsnNode(DUP),new InsnNode(ICONST_0+i),
            new VarInsnNode(FLOAD,slot(p.a().get(p.finish()-(i==0?14:i==1?3:0)),FSTORE)),new InsnNode(FASTORE)));
        mm.instructions.add(new InsnNode(ARETURN));
        mm.accept(cv);cv.visitEnd();
        byte[] bytes=cv.toByteArray();
        return new ClassLoader(loader){Class<?> load(){return defineClass(self.replace('/','.'),bytes,0,bytes.length);}}.load();
    }
    static float[] run(Method m,Object o,Motion own,Motion target) {
        try{return (float[])m.invoke(o,own,target);}
        catch(InvocationTargetException e){if(e.getCause() instanceof RuntimeException r)throw r;throw new AssertionError(e.getCause());}
        catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    static void differential(ClassLoader loader,Plan p,ClassNode edited)throws Exception{
        var rc=fixture(loader,p,null);var fc=fixture(loader,p,edited);
        var ro=rc.getConstructor().newInstance();var fo=fc.getConstructor().newInstance();
        var rm=rc.getMethod("run",Motion.class,Motion.class);var fm=fc.getMethod("run",Motion.class,Motion.class);
        var rng=new Random(225);

        var motion=new Motion(0,0,3,4);
        for(int k=0;k<2000;k++){
            float x=k<6?new float[]{0,-0f,Float.NaN,Float.POSITIVE_INFINITY,Float.MIN_VALUE,-1f}[k]:rng.nextFloat()*200-100;
            var other=new Motion(x,rng.nextFloat(),x,rng.nextFloat());
            var expected=run(rm,ro,motion,other);
            WaveTests.ok(Arrays.equals(expected,run(fm,fo,motion,other)),"scratch scalar differential #"+k);
        }
        var scratch = AttackVectorScratch.acquire(Vector2f.class);
        var identities = scratch.clone();
        AttackVectorScratch.release(scratch);
        WaveTests.ok(Arrays.stream(identities).noneMatch(Objects::isNull)
            && new HashSet<>(Arrays.asList(identities)).size()==3,"distinct initialized scratch");
        var outer=new Motion(1,2,3,4);
        var inner=new Motion(-7,23,-4,123);
        var expected=run(rm,ro,motion,outer);
        outer.velocityHook=()->{
            WaveTests.ok(busy(),"outer owns scratch while in callback");
            WaveTests.ok(Arrays.equals(run(rm,ro,motion,inner),run(fm,fo,motion,inner)),"reentrant scratch fallback");
            WaveTests.ok(busy(),"inner left outer ownership alone");
        };
        WaveTests.ok(Arrays.equals(expected,run(fm,fo,motion,outer))&&!busy(),"reentry preserves outer scalars");
        var error=new IllegalArgumentException("injected getter failure");
        outer.velocityHook=()->{throw error;};
        try{run(fm,fo,motion,outer);throw new AssertionError("expected getter exception");}
        catch(IllegalArgumentException e){WaveTests.ok(e==error&&!busy(),"getter failure releases scratch");}
        outer.velocityHook=null;
        WaveTests.ok(Arrays.equals(expected,run(fm,fo,motion,outer)),"recovery after getter failure");
        var reused = AttackVectorScratch.acquire(Vector2f.class);
        WaveTests.ok(Arrays.equals(reused,identities),"reused scratch");
        AttackVectorScratch.release(reused);
        System.out.println("PASS AttackAIModule extracted real vector paths: 2000 pairs (edge + seeded), lazy reuse, reentry and exception cleanup");
    }

    private static boolean busy() {
        var scratch = AttackVectorScratch.acquire(Vector2f.class);
        AttackVectorScratch.release(scratch);
        return scratch == null;
    }
}








