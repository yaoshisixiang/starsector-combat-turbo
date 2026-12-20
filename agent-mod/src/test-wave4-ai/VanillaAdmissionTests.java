package io.combatturbo.agent.ai;

import java.util.concurrent.*;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import static io.combatturbo.agent.ai.ParallelAiRuntime.*;

/** RC8 bytecode witnesses plus deterministic differential model of cross-actor ordering.
 * The model does not construct or advance a game Ship. */
final class VanillaAdmissionTests {
    private static final String AI="com/fs/starfarer/combat/ai/";
    private static final String SHIP="com/fs/starfarer/combat/entities/Ship";
    private static final String SHIP_DESC="L"+SHIP+";";
    private static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    private static MethodNode read(String owner,String method,String desc)throws Exception{
        try(var in=ClassLoader.getSystemResourceAsStream(owner+".class")){
            if(in==null)throw new AssertionError("missing "+owner);
            ClassNode c=new ClassNode();new ClassReader(in).accept(c,ClassReader.SKIP_DEBUG|ClassReader.SKIP_FRAMES);
            return c.methods.stream().filter(m->m.name.equals(method)&&m.desc.equals(desc)).findFirst().orElseThrow();
        }
    }
    private static int call(MethodNode m,int start,String owner,String name,String desc) {
        for(int i=start;i<m.instructions.size();i++){
            if(m.instructions.get(i) instanceof MethodInsnNode x&&x.owner.equals(owner)&&x.name.equals(name)&&x.desc.equals(desc))
                return i;
        }
        throw new AssertionError("missing call "+m.name+" -> "+owner+"#"+name+desc);
    }
    private static boolean targetAccess(MethodNode m,int opcode){
        for(var i:m.instructions)if(i instanceof FieldInsnNode f&&f.getOpcode()==opcode
                &&f.owner.equals(SHIP)&&f.name.equals("shipTarget")&&f.desc.equals(SHIP_DESC))return true;
        return false;
    }
    static void run()throws Throwable{
        var root=read(AI+"BasicShipAI","advance","(F)V");
        String setter="(Lcom/fs/starfarer/api/combat/ShipAPI;)V";
        int assign=call(root,0,SHIP,"setShipTarget",setter);
        int chooseEscort=call(root,assign+1,AI+RuntimeFixtureTests.symbol("OO0O","N"),RuntimeFixtureTests.symbol("Oo0000","return.super"),"("+SHIP_DESC+")"+SHIP_DESC);
        int targetRead=call(root,chooseEscort+1,SHIP,"getShipTarget","()"+SHIP_DESC);
        // Require the classic escort selection to feed an immediate foreign-ship read.
        check(assign<chooseEscort&&targetRead-chooseEscort<14,"escort target data path moved");
        check(targetAccess(read(SHIP,"setShipTarget",setter),PUTFIELD)
           && targetAccess(read(SHIP,"getShipTarget","()"+SHIP_DESC),GETFIELD),"not the same shipTarget field");

        // Model only the witnessed published target selection/read pair. Force one legal
        // order of an unguarded same-bucket dispatch rather than rely on probabilistic races.
        int[] target={1}, escortSaw={-1};
        Runnable assignTarget=()->target[0]=2, readTarget=()->escortSaw[0]=target[0];
        assignTarget.run();readTarget.run();
        check(escortSaw[0]==2,"serial target visibility oracle");
        target[0]=1;
        var readerRan=new CountDownLatch(1);
        try(var batch=new Batch(2)){
            batch.allowWorkersForTests(); // v0.9.5 fail-closed: direct Batch fixtures must opt in to worker dispatch
            batch.begin();
            for(int i=0;i<8;i++)batch.add(WAVE1,i,1f);
            check(batch.finish((item,dt)->{
                int i=(Integer)item;
                if(i==0){
                    check(readerRan.await(5,TimeUnit.SECONDS),"ordered hazard fixture did not dispatch independently");
                    assignTarget.run();
                }else if(i==1){readTarget.run();readerRan.countDown();}
            }),"hazard fixture scheduler failed");
        }
        check(escortSaw[0]==1&&target[0]==2,"indiscriminate batch did not reproduce stale target read");
        check(!Wave4Ai.certified(null)&&!Wave4Ai.certified(new Object()),"unknown frame was admitted");
        System.out.println("PASS game admission hazard: BasicShipAI escort reads another Ship.shipTarget; serial=2, unstaged same-bucket order=1");
    }
}
