package io.combatturbo.agent.ai;

import io.combatturbo.agent.VersionProfile;
import io.combatturbo.agent.FighterMissileSquadCachePatch;
import io.combatturbo.agent.FighterAiReturningRaceGuardPatch;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.*;
import java.util.*;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import sun.misc.Unsafe;

/** Offline stock RC8/RC10 object shells: no constructors, GL, game launch or AI advancement. */
public final class RealWingPrepareFixture implements Opcodes {
    private static final String C=DualLaneGate.C, SHIP=DualLaneGate.SHIP;
    private static final ClassLoader LOADER=ClassLoader.getSystemClassLoader();
    private static final Unsafe UNSAFE;
    static {
        try{
            Field f=Unsafe.class.getDeclaredField("theUnsafe");
            f.setAccessible(true);UNSAFE=(Unsafe)f.get(null);
        }catch(ReflectiveOperationException e){throw new ExceptionInInitializerError(e);}
    }
    private static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    private static Class<?> type(String name)throws ClassNotFoundException{return Class.forName(name,false,LOADER);}
    private static Object shell(String name)throws ReflectiveOperationException{return UNSAFE.allocateInstance(type(name));}
    private static Field named(Class<?> owner,String name,Class<?> type)throws Exception{
        for(Field f:owner.getDeclaredFields())if(f.getName().equals(name)&&f.getType()==type){
            f.setAccessible(true);return f;
        }
        throw new NoSuchFieldException(owner.getName()+"."+name+":"+type.getName());
    }
    private static void set(Object o,String field,Object value)throws Exception{DualLaneGate.field(o,field).set(o,value);}
    private static MethodNode method(Class<?> owner,String name,String desc)throws Exception{
        ClassNode node=new ClassNode();
        try(var in=LOADER.getResourceAsStream(owner.getName().replace('.','/')+".class")){
            new ClassReader(in).accept(node,ClassReader.SKIP_FRAMES);
        }
        return node.methods.stream().filter(m->name.equals(m.name)&&desc.equals(m.desc)).findFirst().orElseThrow();
    }
    private static FieldInsnNode firstField(MethodNode method,int opcode,String desc){
        for(AbstractInsnNode n:method.instructions)
            if(n instanceof FieldInsnNode f&&f.getOpcode()==opcode&&f.desc.equals(desc))return f;
        throw new IllegalStateException(method.name+method.desc+" field "+desc);
    }
    @SuppressWarnings("unchecked")
    private static Object engineFixture(List<Object> alive)throws Exception{
        Class<?> settings=type("com.fs.starfarer.settings.StarfarerSettings");
        // Prime only the in-memory float-settings cache needed by the stock Ship static initializer.
        MethodNode shipInit=method(type(SHIP),"<clinit>","()V");
        MethodInsnNode floatGetter=null;
        for(AbstractInsnNode n:shipInit.instructions)
            if(n instanceof MethodInsnNode m&&m.owner.equals(settings.getName().replace('.','/'))&&m.desc.equals("(Ljava/lang/String;)F")){
                floatGetter=m;break;
            }
        check(floatGetter!=null,"stock Ship settings float getter");
        var cacheRef=firstField(method(settings,floatGetter.name,floatGetter.desc),GETSTATIC,"Ljava/util/Map;");
        var cache=(Map<String,Float>)named(settings,cacheRef.name,Map.class).get(null);
        cache.put("fluxPerCapacitor",1f);cache.put("dissipationPerVent",1f);
        Class<?> engine=type(C+"CombatEngine");
        Object e=UNSAFE.allocateInstance(engine);
        FieldInsnNode singleton=firstField(method(engine,"getInstance","()L"+engine.getName().replace('.','/')+";"),
            GETSTATIC,"L"+engine.getName().replace('.','/')+";");
        named(engine,singleton.name,engine).set(null,e);
        // The stock isShipAlive body checks three lists; use the same isolated known-live fixture list.
        int lists=0;
        for(AbstractInsnNode n:method(engine,"isShipAlive","(Lcom/fs/starfarer/api/combat/ShipAPI;)Z").instructions)
            if(n instanceof FieldInsnNode f&&f.getOpcode()==GETFIELD&&f.desc.equals("Ljava/util/List;")){
                named(engine,f.name,List.class).set(e,alive);lists++;
            }
        check(lists==3,"stock engine liveness list shape");
        var profile=VersionProfile.detect(LOADER);
        named(type(SharedStatePatches.helper(profile).replace('/','.')),SharedStatePatches.hulkCache(profile),List.class)
            .set(null,new ArrayList<>());
        return e;
    }
    private static Object stockShip(List<Object> alive)throws Exception{
        Object s=shell(SHIP);
        named(type(C+"entities.BaseEntity"),"hitpoints",float.class).setFloat(s,100f);alive.add(s);
        return s;
    }
    private static void actor(Object ship,Object wing,boolean basic)throws Exception{
        Object ai=shell(basic?DualLaneGate.BASIC:DualLaneGate.FIGHTER);
        set(ship,"ai",ai);set(ship,"wing",wing);set(ai,"ship",ship);
        if(!basic)set(ai,"wing",wing);
        else set(ai,"eval",shell(C+"ai."+DualLaneGate.profile(ship,"ooOO","Object")));
        set(ai,"attackAI",shell(C+"ai.attack.AttackAIModule"));
        set(ai,"threatEvalAI",shell(C+"ai.D"));
        Object stats=shell(C+"entities.ship."+DualLaneGate.profile(ship,"o0OO","E"));
        Object stat=shell("com.fs.starfarer.api.combat.MutableStat");
        set(stat,"modified",1f);set(stats,"\u00f5o0000",stat);set(ship,"stats",stats);
        set(ship,"groups",new ArrayList<>());
    }
    private static Object wing(Object leader,Object... members)throws Exception{
        Object w=shell(C+"ai.M");
        set(w,DualLaneGate.profile(w,"\u00d800000","void"),leader);
        set(w,DualLaneGate.profile(w,"new.super","\u00f4O0000"),new ArrayList<>(List.of(members)));
        set(w,"\u00d3O0000",new ArrayList<>());
        return w;
    }
    private static Object[] pair(List<Object> alive)throws Exception{
        Object leader=stockShip(alive), mate=stockShip(alive);
        Object wing=wing(leader,leader,mate);
        actor(leader,wing,false);actor(mate,wing,false);
        return new Object[]{leader,mate,wing};
    }
    private static Class<?> subclass(String tag,String parent,boolean shadowWing)throws Exception{
        ClassWriter out=new ClassWriter(0);
        out.visit(V17,ACC_PUBLIC|ACC_SUPER,"io/combatturbo/agent/ai/"+tag,null,parent.replace('.','/'),null);
        // A shadow field must not hide the real inherited Ship.wing.
        if(shadowWing)out.visitField(ACC_PUBLIC,"wing","Ljava/lang/Object;",null,null).visitEnd();
        else {
            // A bay subclass must be rejected before this getter can throw.
            for(String desc:new String[]{"()L"+SHIP.replace('.','/')+";","()Lcom/fs/starfarer/api/combat/ShipAPI;"}){
                var m=out.visitMethod(ACC_PUBLIC,"getShip",desc,null,null);
                m.visitCode();m.visitInsn(ACONST_NULL);m.visitInsn(ATHROW);m.visitMaxs(1,1);m.visitEnd();
            }
        }
        out.visitEnd();
        return MethodHandles.lookup().defineClass(out.toByteArray());
    }
    private static void prepare(Object engine,ArrayList<Object> actors,Object leader,Object mate,int lane1,int lane2,Object... control)throws Exception{
        String savedIso=System.getProperty("combatturbo.wave4.perShipIsolation");
        System.setProperty("combatturbo.wave4.perShipIsolation","false");
        Wave4IsolationRuntime.refreshConfiguration();
        Class<?> live=type(ParallelAiRuntime.class.getName()+"$Live");
        var ctor=live.getDeclaredConstructor();ctor.setAccessible(true);
        Object state=ctor.newInstance();
        Method prepare=live.getDeclaredMethod("prepare",Object.class,Object.class,Object.class,Object.class,Object.class);
        Method clear=live.getDeclaredMethod("clear");
        prepare.setAccessible(true);clear.setAccessible(true);
        try{
            check((Boolean)prepare.invoke(state,engine,new Object(),actors,null,null),"Live.prepare did not stage; lanes="+((Map<?,?>)DualLaneGate.get(state,"lanes")).size());
            Map<?,?> lanes=(Map<?,?>)DualLaneGate.get(state,"lanes");
            if(control.length==2){
                check(Objects.equals(lanes.get(control[0]),WaveContext.WAVE1)&&Objects.equals(lanes.get(control[1]),WaveContext.WAVE2),
                    "independent wing lost WAVE1/WAVE2 in same prepare");
            }
            check(Objects.equals(lanes.get(leader),lane1==0?null:lane1),"unexpected leader lane "+lanes.get(leader));
            check(Objects.equals(lanes.get(mate),lane2==0?null:lane2),"unexpected wingman lane "+lanes.get(mate));
        }finally{
            clear.invoke(state);
            if(savedIso==null)System.clearProperty("combatturbo.wave4.perShipIsolation");
            else System.setProperty("combatturbo.wave4.perShipIsolation",savedIso);
            Wave4IsolationRuntime.refreshConfiguration();
        }
    }
    public static void checkScript(Object systemScript,boolean permit)throws Exception{
        ArrayList<Object> living=new ArrayList<>();Object engine=engineFixture(living);
        ArrayList<Object> actors=new ArrayList<>();for(int i=0;i<4;i++){Object[] pair=pair(living);actors.add(pair[0]);actors.add(pair[1]);}
        Object basic=stockShip(living);actor(basic,null,true);actors.add(basic);
        Object sys=shell(C+"systems.E");
        named(type(C+"systems.F"),"\u00f800000",type("com.fs.starfarer.api.plugins.ShipSystemStatsScript")).set(sys,systemScript);
        set(basic,"system",sys);prepare(engine,actors,basic,actors.get(0),permit?WaveContext.WAVE1:WaveContext.NONE,WaveContext.WAVE1);
    }
    public static void main(String[] args)throws Exception{
        var profile=VersionProfile.detect(LOADER);
        check(profile.name().equals(args[0]),"profile "+profile);
        ArrayList<Object> living=new ArrayList<>();
        Object engine=engineFixture(living);
        Object live=stockShip(living),dead=shell(SHIP),w=wing(live,live);
        if(args.length==2){
            check(profile==VersionProfile.RC8&&List.of("typed","other").contains(args[1]),"FR overlay args");
            boolean typed=args[1].equals("typed");
            var slots=StockFields.INDEX.get(w.getClass());
            check((slots!=StockFields.OTHER)==typed,"wrong FR overlay branch "+args[1]);
            var field=DualLaneGate.field(w,"new.super");
            check(field.getName().equals("new_super")&&field.getType()==List.class&&field.getDeclaringClass()==w.getClass(),"wrong renamed field");
            if(typed)check(slots.get("new.super")==field,"Wing slot0");
            check(DualLaneGate.wingMembers(w)==field.get(w)&&DualLaneGate.inMembers(w,live)
                &&!DualLaneGate.inMembers(w,dead)&&DualLaneGate.cleanWingShape(w),"FR wing membership/shape");
            try{DualLaneGate.field(w,"\u00f4O0000");throw new AssertionError("unrelated profile alias admitted");}
            catch(NoSuchFieldException expected){/* Fail closed; not an admission lookup. */}
        }
        for(Object source:new Object[]{null,live,dead})for(boolean returning:new boolean[]{false,true})
            for(Object leader:new Object[]{live,dead}){
                set(w,DualLaneGate.profile(w,"o00000","super"),source);
                set(w,DualLaneGate.profile(w,"\u00d800000","void"),leader);
                set(w,"\u00d3O0000",returning?new ArrayList<>(List.of(live)):new ArrayList<>());
                boolean expected=source==null&&!returning&&leader==live;
                check(DualLaneGate.carrierOrStandaloneOk(w,DualLaneGate.leader(w))==expected,
                    "no-bay matrix: source="+(source==null?"null":source==live?"live":"dead")+" returning="+returning+" leaderLive="+(leader==live));
            }
        check((Boolean)type(SHIP).getMethod("isAlive").invoke(live),"real live Ship control");
        check(!(Boolean)type(SHIP).getMethod("isAlive").invoke(dead),"real dead Ship control");
        String bayType=C+"entities.ship."+DualLaneGate.profile(w,"A.C","oOOO.C");
        String bayField=DualLaneGate.profile(w,"class","\u00d500000");
        Object bay=shell(bayType);
        FieldInsnNode bayCarrier=firstField(method(type(bayType),"getShip","()L"+SHIP.replace('.','/')+";"),
            GETFIELD,"L"+SHIP.replace('.','/')+";");
        set(w,bayField,bay);
        set(bay,bayCarrier.name,live);
        check(DualLaneGate.carrierOrStandaloneOk(w,dead),"live exact bay carrier takes precedence");
        set(bay,bayCarrier.name,dead);
        check(!DualLaneGate.carrierOrStandaloneOk(w,live),"dead exact bay carrier rejected");
        set(w,bayField,UNSAFE.allocateInstance(subclass("OfflineWingBay",bayType,false)));
        check(!DualLaneGate.cleanCarrier(w),"derived bay rejected even with raw source present");
        check(!DualLaneGate.carrierOrStandaloneOk(w,live),"derived bay rejected at carrier gate");

        Object[] subject=pair(living);
        var controls=new ArrayList<Object>();
        for(int i=0;i<4;i++){
            Object[] pair=pair(living);controls.add(pair[0]);controls.add(pair[1]);
        }
        var clean=new ArrayList<>(controls);
        clean.add(subject[0]);clean.add(subject[1]);
        if(ParallelAiRuntime.MEASURE){
            Object noAi=stockShip(living);set(noAi,"isDrone",true); // unrelated to the independent fighter wing
            var withNull=new ArrayList<>(clean);withNull.add(noAi);
            Class<?> h=type(ParallelAiRuntime.class.getName()+"$Hits");
            Field r=h.getDeclaredField("reasons");r.setAccessible(true);
            Map<?,?> metrics=(Map<?,?>)r.get(null);check(!metrics.containsKey("no_ai")&&!metrics.containsKey("mod_ai"),"clean counters");
            prepare(engine,withNull,subject[0],subject[1],WaveContext.WAVE1,WaveContext.WAVE2);
            Object count=metrics.get("no_ai");Field tf=count.getClass().getDeclaredField("total");tf.setAccessible(true);
            check(((java.util.concurrent.atomic.LongAdder)tf.get(count)).sum()==1&&!metrics.containsKey("mod_ai"),"no_ai exclusive");
            System.out.println("PASS Phase2A Live.prepare exact null-AI actor counted once as no_ai, no mod_ai");
        }
        long initialEpoch=MissileCandidateRegistry.epoch();
        prepare(engine,clean,subject[0],subject[1],WaveContext.WAVE1,WaveContext.WAVE2);
        check(MissileCandidateRegistry.epoch()==initialEpoch,"uncommitted missile cache may not beginBatch");
        if(args.length==2)System.out.println("PASS Phase2D wing RC8 "+args[1]+": actual M.new_super:List, original key, wingMembers/inMembers, cleanWingShape, Live.prepare WAVE1/WAVE2");
        var missile=new FighterMissileSquadCachePatch();
        ClassLoader child=new ClassLoader(LOADER){};
        missile.onCommit(child,DualLaneGate.FIGHTER.replace('.','/'));
        prepare(engine,clean,subject[0],subject[1],WaveContext.WAVE1,WaveContext.WAVE2);
        check(MissileCandidateRegistry.epoch()==initialEpoch,"child commit may not begin engine batch");
        missile.onCommit(LOADER,DualLaneGate.FIGHTER.replace('.','/'));
        prepare(engine,clean,subject[0],subject[1],WaveContext.WAVE1,WaveContext.WAVE2);
        check(MissileCandidateRegistry.epoch()==initialEpoch+1,"engine loader commit opens exactly one batch");
        String carrier=DualLaneGate.FIGHTER.replace('.','/');
        missile.onReject(LOADER,carrier);
        prepare(engine,clean,subject[0],subject[1],WaveContext.WAVE1,WaveContext.WAVE2);
        check(MissileCandidateRegistry.epoch()==initialEpoch+1&&FighterMissileSquadCachePatch.isApplied(child),
            "revoke blocks engine beginBatch without clearing child");
        missile.onCommit(LOADER,carrier);
        prepare(engine,clean,subject[0],subject[1],WaveContext.WAVE1,WaveContext.WAVE2);
        check(MissileCandidateRegistry.epoch()==initialEpoch+2,"missile recommit resumes beginBatch");

        var guard=new FighterAiReturningRaceGuardPatch();
        set(bay,bayCarrier.name,live);set(subject[2],bayField,bay);
        set(subject[2],"\u00d3O0000",new ArrayList<>(List.of(subject[1])));
        guard.onCommit(LOADER,carrier);
        prepare(engine,clean,subject[0],subject[1],WaveContext.WAVE1,WaveContext.NONE);
        guard.onReject(LOADER,carrier);
        prepare(engine,clean,subject[0],subject[1],WaveContext.NONE,WaveContext.NONE,controls.get(0),controls.get(1));
        guard.onCommit(LOADER,carrier);
        prepare(engine,clean,subject[0],subject[1],WaveContext.WAVE1,WaveContext.NONE);
        set(subject[2],"\u00d3O0000",new ArrayList<>());set(subject[2],bayField,null);

        Object off=stockShip(living);
        actor(off,subject[2],false);
        Object offAI=DualLaneGate.get(off,"ai");
        set(subject[2],DualLaneGate.profile(subject[2],"new.super","\u00f4O0000"),
            new ArrayList<>(List.of(subject[0],subject[1],off)));
        set(off,"ai",null);
        prepare(engine,clean,subject[0],subject[1],WaveContext.WAVE1,WaveContext.WAVE2,controls.get(0),controls.get(1));
        set(off,"ai",offAI);
        prepare(engine,clean,subject[0],subject[1],WaveContext.WAVE1,WaveContext.WAVE2,controls.get(0),controls.get(1));
        set(offAI,"wing",DualLaneGate.get(controls.get(0),"wing"));
        prepare(engine,clean,subject[0],subject[1],WaveContext.NONE,WaveContext.NONE,controls.get(0),controls.get(1));
        set(offAI,"wing",subject[2]);set(offAI,"ship",subject[0]);
        prepare(engine,clean,subject[0],subject[1],WaveContext.NONE,WaveContext.NONE,controls.get(0),controls.get(1));
        set(subject[2],DualLaneGate.profile(subject[2],"new.super","\u00f4O0000"),new ArrayList<>(List.of(subject[0],subject[1])));
        Object subclass=UNSAFE.allocateInstance(subclass("OfflineWingShip",SHIP,true));
        named(type(SHIP),"wing",type(C+"ai.M")).set(subclass,subject[2]);
        check(DualLaneGate.tryWing(subclass)==subject[2],"stock inherited wing not found behind shadow");
        Object basic=stockShip(living);actor(basic,subject[2],true);
        for(Object bad:new Object[]{subclass,basic})for(boolean first:new boolean[]{false,true}){
            // Omit bad actor from raw members to prove global badWings poisoning works independently.
            var ordered=new ArrayList<>(clean);
            ordered.add(first?0:ordered.size(),bad);
            prepare(engine,ordered,subject[0],subject[1],WaveContext.NONE,WaveContext.NONE);
        }
        for(Object bad:new Object[]{subclass,basic}){
            set(subject[2],DualLaneGate.profile(subject[2],"new.super","\u00f4O0000"),
                new ArrayList<>(List.of(subject[0],subject[1],bad)));
            prepare(engine,clean,subject[0],subject[1],WaveContext.NONE,WaveContext.NONE);
        }
        System.out.println("PASS "+profile+" real wings and Live.prepare: 12 standalone rows, 4 bay checks, clean WAVE1/WAVE2, 4 mixed-actor order rows, 2 off-list bad-member rows, 4 off-list stock AI identity rows with same-prepare clean control, 3 returning commit/revoke/recommit rows, and 5 missile loader/epoch rows");
    }
}
