package io.combatturbo.agent.ai;
import java.util.*;
import java.util.function.Consumer;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import org.codehaus.janino.JavaSourceClassLoader;
import org.codehaus.janino.util.resource.MapResourceFinder;

final class Phase2APlanTests {
    static final String BASE="data/shipsystems/scripts/BurnDriveStats";
    static void variant(byte[] raw,boolean expected,Consumer<ClassNode> edit){
        var c=new ClassNode();new ClassReader(raw).accept(c,0);edit.accept(c);
        var cw=new ClassWriter(0);c.accept(cw);
        if(PureSystemScriptObserver.accepts(cw.toByteArray(),c.name)!=expected)throw new AssertionError("unexpected ASM proof "+expected);
    }
    static MethodNode apply(ClassNode c){return c.methods.stream().filter(m->m.name.equals("apply")).findFirst().orElseThrow();}
    static InsnList global(){var x=new InsnList();x.add(new MethodInsnNode(INVOKESTATIC,"com/fs/starfarer/api/Global",
        "getCombatEngine","()Lcom/fs/starfarer/api/combat/CombatEngineAPI;",false));x.add(new InsnNode(POP));return x;}
    static java.lang.ref.WeakReference<?>[] transientProof(String source,Class<?> rejected,boolean expected)throws Exception{
        String srcName=BASE+".java";
        var loader=new JavaSourceClassLoader(Phase2APlanTests.class.getClassLoader(),new MapResourceFinder(Map.of(srcName,
            source.getBytes(java.nio.charset.StandardCharsets.UTF_8))),"UTF-8");
        Class<?> cls=Class.forName(BASE.replace('/','.'),false,loader);
        var workers=java.util.concurrent.Executors.newFixedThreadPool(6);
        try{
            var jobs=new ArrayList<java.util.concurrent.Callable<Boolean>>();
            for(int w=0;w<6;w++)jobs.add(()->{for(int i=0;i<4000;i++)
                if(PureSystemScriptObserver.isProvenPure(cls)!=expected||PureSystemScriptObserver.isProvenPure(rejected))return false;return true;});
            for(var result:workers.invokeAll(jobs))if(!result.get())throw new AssertionError("concurrent cross-loader proof");
        }finally{workers.shutdown();if(!workers.awaitTermination(10,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("workers");}
        return new java.lang.ref.WeakReference<?>[]{new java.lang.ref.WeakReference<>(loader), new java.lang.ref.WeakReference<>(cls)};
    }
    static void run(Map<String,byte[]> cache)throws Exception{
        Phase2EStatusTests.realJaninoConcat(cache);
        byte[] raw=Objects.requireNonNull(cache.get(BASE+".class"));
        String api="com/fs/starfarer/api/combat/";
        for(int test=0;test<7;test++){
            int v=test;variant(raw,v==0,c->{
                var x=new InsnList();x.add(new VarInsnNode(ALOAD,1));
                x.add(new MethodInsnNode(INVOKEINTERFACE,api+"MutableShipStatsAPI","getEntity","()L"+api+"CombatEntityAPI;",true));
                if(v==1){x.add(new VarInsnNode(ASTORE,5));x.add(new VarInsnNode(ALOAD,5));}
                if(v==2)x.add(new MethodInsnNode(INVOKEINTERFACE,api+"CombatEntityAPI","getOwner","()I",true));
                if(v==3)x.add(new InsnNode(ARETURN));
                if(v==5)x.add(new InsnNode(DUP));
                x.add(new LabelNode());x.add(new TypeInsnNode(INSTANCEOF,v==4?api+"CombatEntityAPI":api+"ShipAPI"));
                x.add(new InsnNode(POP));if(v==6){x.add(new InsnNode(ACONST_NULL));
                    x.add(new MethodInsnNode(INVOKEINTERFACE,api+"ShipAPI","getId","()Ljava/lang/String;",true));x.add(new InsnNode(POP));}
                apply(c).instructions.insert(x);
            });
        }
        System.out.println("PASS Phase2C exact inline getEntity/instanceof ShipAPI only; ASTORE/call/ARETURN/wrong type/DUP/reachable ShipAPI rejected");
        variant(raw,true,c->{});
        variant(raw,false,c->apply(c).instructions.insert(global()));
        variant(raw,true,c->{var x=new InsnList();var exit=new LabelNode();x.add(new InsnNode(ICONST_0));
            x.add(new JumpInsnNode(IFEQ,exit));x.add(global());x.add(exit);apply(c).instructions.insert(x);});
        variant(raw,false,c->{var x=new InsnList();var join=new LabelNode();var exit=new LabelNode();x.add(new InsnNode(ICONST_1));
            x.add(new JumpInsnNode(GOTO,join));x.add(new InsnNode(ICONST_0));x.add(join);x.add(new JumpInsnNode(IFEQ,exit));
            x.add(global());x.add(exit);apply(c).instructions.insert(x);});
        variant(raw,false,c->c.fields.add(new FieldNode(ACC_PUBLIC|ACC_STATIC,"mutable","F",null,null)));
        variant(raw,false,c->c.methods.add(new MethodNode(ACC_PUBLIC,"isUsable","()Z",null,null)));
        variant(raw,false,c->c.methods.add(new MethodNode(ACC_STATIC,"<clinit>","()V",null,null)));
        variant(raw,false,c->c.methods.add(new MethodNode(ACC_PUBLIC,"helper","()V",null,null)));
        variant(raw,false,c->c.interfaces.add("com/fs/starfarer/api/impl/combat/MineStrikeStatsAIInfoProvider"));
        variant(raw,false,c->apply(c).access|=ACC_SYNCHRONIZED);
        String fake="package data.shipsystems.scripts; import com.fs.starfarer.api.combat.*; "+
            "public class BurnDriveStats extends com.fs.starfarer.api.impl.combat.BaseShipSystemScript {"+
            "public void apply(MutableShipStatsAPI s,String id,State st,float f){s.getEntity();}"+
            "public void unapply(MutableShipStatsAPI s,String id){} }";
        var src=new MapResourceFinder(Map.of(BASE+".java",fake.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        var impostor=new JavaSourceClassLoader(Phase2APlanTests.class.getClassLoader(),src,"UTF-8");
        Class<?> clone=Class.forName(BASE.replace('/','.'),false,impostor);
        if(PureSystemScriptObserver.isProvenPure(clone))throw new AssertionError("same-name replacement inherited proof");
        if(io.combatturbo.agent.Phase2APremain.scripts>0){
            var refs=transientProof(fake.replace("s.getEntity();","s.getMaxSpeed().modifyFlat(id,f);"),clone,PureSystemScriptObserver.ENABLED);
            for(int i=0;i<100&&(!refs[0].refersTo(null)||!refs[1].refersTo(null));i++){System.gc();Thread.sleep(10);}
            if(!refs[0].refersTo(null)||!refs[1].refersTo(null))throw new AssertionError("proof retained Janino loader/class");
            System.out.println("PASS Phase2A 6 threads x 4000 mixed definition-identity checks; transient Janino loader and Class collected");
        }
        System.out.println("PASS Phase2A strict bytecode: reachable effects vs constant-only dead edge/alternate entry, writable static, UI override, helper/clinit, provider, monitor and same-name Janino replacement SAFE");
    }
}
