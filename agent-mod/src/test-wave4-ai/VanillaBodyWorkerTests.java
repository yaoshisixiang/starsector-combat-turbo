package io.combatturbo.agent.ai;

import java.lang.reflect.Method;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.jar.*;
import org.objectweb.asm.*;
import org.objectweb.asm.commons.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;

/** Runs original reachable entry bytecode with explicit test doubles, not the full combat tick. */
public final class VanillaBodyWorkerTests {
    private static final String CORE="com/fs/starfarer/combat/";
    private static final String SHIP=CORE+"entities/Ship", WING=CORE+"ai/M";
    private static final String SPECS="com/fs/starfarer/loading/specs/";
    private static final String TEST=VanillaBodyWorkerTests.class.getName().replace('.','/');
    public static class Ship {
        public Object ai;
        public Wing wing;
        public int aiReads, hulkReads, wingReads;
        public Object getAI(){aiReads++;return ai;}
        public boolean isHulk(){hulkReads++;return true;}
        public Wing getWing(){wingReads++;return wing;}
        public String getName(){return "test ship";}
        public Variant getSpec(){return new Variant();}
    }
    public abstract static class Wrapper {public abstract Object getAI();}
    public static class Variant {public String getFullDesignationForShip(){return "test variant";}}
    public static class Wing {
        public int specReads;
        public WingSpec getSpec(){specReads++;return null;}
    }
    public static class WingSpec {}
    private record Fixture(Class<?> type,Method advance,boolean fighter) {}
    private static void check(boolean b,String message){if(!b)throw new AssertionError(message);}
    private static Fixture extract(JarFile jar,boolean fighter)throws Exception{
        String original=CORE+"ai/"+(fighter?"FighterAI":"BasicShipAI");
        String prefix=TEST+(fighter?"$ExtractedFighter":"$ExtractedShip");
        ClassNode node=new ClassNode();
        try(var in=jar.getInputStream(jar.getJarEntry(original+".class"))){
            new ClassReader(in).accept(node,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
        }
        MethodNode src=node.methods.stream().filter(m->m.name.equals("advance")&&m.desc.equals("(F)V")).findFirst().orElseThrow();
        // Stop at the natural hulk return (BasicShipAI) or missing-wing-spec return
        // (FighterAI). The outgoing control edge is retained but deliberately trapped.
        int returnCount=0; AbstractInsnNode stop=null;
        for(var ins:src.instructions)if(ins.getOpcode()==RETURN&&++returnCount==(fighter?2:1)){stop=ins;break;}
        check(stop!=null,"missing original return");
        Map<LabelNode,LabelNode> labels=new IdentityHashMap<>();
        for(var ins:src.instructions)if(ins instanceof LabelNode l)labels.put(l,new LabelNode());
        var code=new MethodNode(ACC_PUBLIC,"advance","(F)V",null,null);
        for(var ins=src.instructions.getFirst();ins!=null;ins=ins.getNext()){
            code.instructions.add(ins.clone(labels));
            if(ins==stop)break;
        }
        int external=0;
        for(var ins:code.instructions)if(ins instanceof JumpInsnNode j&&!code.instructions.contains(j.label)){
            check(++external==1,"unexpected entry-prefix CFG external edge");
            code.instructions.add(j.label);
            code.instructions.add(new TypeInsnNode(NEW,"java/lang/AssertionError"));
            code.instructions.add(new InsnNode(DUP));
            code.instructions.add(new LdcInsnNode("executed beyond original prefix"));
            code.instructions.add(new MethodInsnNode(INVOKESPECIAL,"java/lang/AssertionError","<init>","(Ljava/lang/Object;)V",false));
            code.instructions.add(new InsnNode(ATHROW));
            break;
        }
        // Every original branch target must now be present; no approximated branches.
        for(var i:code.instructions)if(i instanceof JumpInsnNode j)check(code.instructions.contains(j.label),"unresolved original edge");
        check(external==1,"no audited outgoing edge");
        var remap=new Remapper(){
            @Override public String map(String s){
                if(s.equals(original))return prefix;
                if(s.equals(SHIP))return TEST+"$Ship";
                if(s.equals(SHIP+"$ShipAIWrapper"))return TEST+"$Wrapper";
                if(s.equals(WING))return TEST+"$Wing";
                if(s.equals(SPECS+"FighterWingSpec"))return TEST+"$WingSpec";
                if(s.equals(SPECS+"HullVariantSpec"))return TEST+"$Variant";
                if(s.equals(CORE+"ai/AI")||s.equals("com/fs/starfarer/api/combat/ShipAIPlugin"))return "java/lang/Object";
                return s;
            }
        };
        var bytes=new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        var out=new ClassRemapper(bytes,remap);
        out.visit(V17,ACC_PUBLIC|ACC_SUPER,original,null,"java/lang/Object",null);
        for(var field:node.fields)if(field.name.equals("ship")||(fighter&&field.name.equals("wing")))
            out.visitField(ACC_PUBLIC,field.name,field.desc,null,null).visitEnd();
        var ctor=out.visitMethod(ACC_PUBLIC,"<init>","()V",null,null);
        ctor.visitCode();ctor.visitVarInsn(ALOAD,0);
        ctor.visitMethodInsn(INVOKESPECIAL,"java/lang/Object","<init>","()V",false);
        ctor.visitInsn(RETURN);ctor.visitMaxs(0,0);ctor.visitEnd();
        code.accept(out);out.visitEnd();
        byte[] image=bytes.toByteArray();
        Class<?> type=new ClassLoader(){Class<?> define(){return defineClass(null,image,0,image.length);}}.define();
        return new Fixture(type,type.getMethod("advance",float.class),fighter);
    }
    private static String exercise(Fixture f)throws ReflectiveOperationException {
        Object ai=f.type.getConstructor().newInstance();
        var ship=new Ship();ship.ai=ai;ship.wing=new Wing();
        f.type.getField("ship").set(ai,ship);
        var wrong=new Wing();
        if(f.fighter)f.type.getField("wing").set(ai,wrong);
        f.advance.invoke(ai,.125f);
        if(f.fighter){
            check(f.type.getField("wing").get(ai)==ship.wing&&wrong.specReads==0,"stock wing field assignment");
            return ship.wingReads+":"+ship.wing.specReads;
        }
        ship.ai=null;
        try{f.advance.invoke(ai,.125f);throw new AssertionError("stock assignment exception not taken");}
        catch(InvocationTargetException e){
            check(e.getCause().getClass()==RuntimeException.class&&e.getCause().getMessage()
                .equals("Ship [test ship] - [test variant] is being controlled by an AI that is assigned to something else"),"stock assignment failure detail");
        }
        return ship.aiReads+":"+ship.hulkReads;
    }
    public static void main(String[] args)throws Exception{
        Path core=Path.of(args[0]);
        try(var jar=new JarFile(core.resolve("starfarer_obf.jar").toFile());var pool=new CombatWorkerPool(6)){
            var fixtures=List.of(extract(jar,false),extract(jar,true));
            for(var f:fixtures){
                String serial=exercise(f);
                check(serial.equals(f.fighter?"1:1":"3:1"),"unexpected original prefix result "+serial);
                var threads=new ConcurrentSkipListSet<String>();
                var workerHasRun=new CountDownLatch(1);var cases=new AtomicInteger();
                check(pool.run(120,i->{
                    try{
                        if(!CombatWorkerPool.isWorkerThread())check(workerHasRun.await(5,TimeUnit.SECONDS),"no real worker executed");
                        check(serial.equals(exercise(f)),"worker/caller prefix differs from serial");
                        cases.incrementAndGet();
                        if(CombatWorkerPool.isWorkerThread()){
                            threads.add(Thread.currentThread().getName());workerHasRun.countDown();
                        }
                    }catch(Exception e){throw new AssertionError(e);}
                }),"worker execution failed");
                check(cases.get()==120&&!threads.isEmpty()&&threads.stream().allMatch(t->t.startsWith("combat-turbo-ai-")),"worker participation");
                System.out.printf("PASS original %s.advance entry bytecode: serial=%s, 120 equal executions, workers=%s; extracted prefix with mocked collaborators, no full AI tick%n",
                    f.fighter?"FighterAI":"BasicShipAI",serial,threads);
            }
        }
    }
}

