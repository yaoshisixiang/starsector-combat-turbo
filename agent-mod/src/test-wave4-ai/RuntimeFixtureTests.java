package io.combatturbo.agent.ai;

import io.combatturbo.agent.TurboRuntime;
import java.nio.file.*;
import java.util.*;
import org.objectweb.asm.*;
import static org.objectweb.asm.Opcodes.*;
import io.combatturbo.agent.VersionProfile;

/** Raw-field runtime integration fixture in a separate system-loader JVM.
 * Classes model certified shape only, not real game objects or AI behaviour. */
public final class RuntimeFixtureTests {
    static final boolean RC10=VersionProfile.current().isRc10();
    static String symbol(String rc8,String rc10){return RC10?rc10:rc8;}
    private static final String HELPER=symbol("ai.OO0O","ai.N"), CACHE=symbol("new","\u00d200000"),
        LM=symbol("O","while"), LM_REPO=symbol("super","o00000"), STATS=symbol("entities.ship.o0OO","entities.ship.E"),
        BAY=symbol("entities.ship.A.C","entities.ship.oOOO.C"), CARRIER=symbol("o00000","super"),
        WING_BAY=symbol("class","\u00d500000"), LEADER=symbol("\u00d800000","void"),
        MEMBERS=symbol("new.super","\u00f4O0000"),
        BAY_CARRIER=symbol("O\u00f4\u00f4o00","\u00f60\u00f5o00");
    private static final String PREFIX="com.fs.starfarer.combat.";
    private static final String SHIP=PREFIX+"entities.Ship", BASIC=PREFIX+"ai.BasicShipAI", FIGHTER=PREFIX+"ai.FighterAI";
    private static final String VEC="org.lwjgl.util.vector.Vector2f", GRID=PREFIX+"E.G", WG=PREFIX+"systems.WeaponGroup";
    private static final String ATT=PREFIX+"ai.attack.AttackAIModule", D=PREFIX+"ai.D", EVAL=PREFIX+symbol("ai.ooOO","ai.Object");
    private static final String AUTO=PREFIX+symbol("ai.private","ai.O00O"), OBJECT="Ljava/lang/Object;";
    private static final String[] SETTINGS={"Timid","Cautious","Steady","Aggressive","Reckless"};

    private static void check(boolean condition,String message){if(!condition)throw new AssertionError(message);}
    private record Field(String name,String desc){}
    private static Field ref(String name){return new Field(name,OBJECT);}
    private static void emitImpl(Path classes,String name,String base,String[] ifaces,Field... fields) throws Exception{
        String internal=name.replace('.','/'), parent=base.replace('.','/');
        ClassWriter cw=new ClassWriter(0);
        String[] intIfaces=null;
        if(ifaces!=null&&ifaces.length>0){intIfaces=new String[ifaces.length];for(int i=0;i<ifaces.length;i++)intIfaces[i]=ifaces[i].replace('.','/');}
        cw.visit(V17,ACC_PUBLIC|ACC_SUPER,internal,null,parent,intIfaces);
        for(var f:fields)cw.visitField(ACC_PUBLIC,f.name,f.desc,null,null).visitEnd();
        var mv=cw.visitMethod(ACC_PUBLIC,"<init>","()V",null,null);
        mv.visitCode();mv.visitVarInsn(ALOAD,0);mv.visitMethodInsn(INVOKESPECIAL,parent,"<init>","()V",false);
        mv.visitInsn(RETURN);mv.visitMaxs(1,1);mv.visitEnd();
        cw.visitEnd();
        Path output=classes.resolve(internal+".class");
        Files.createDirectories(output.getParent());Files.write(output,cw.toByteArray());
    }
    private static void emit(Path classes,String name,String base,Field... fields) throws Exception{
        String internal=name.replace('.','/'), parent=base.replace('.','/');
        ClassWriter cw=new ClassWriter(0);
        boolean ai=name.equals(BASIC)||name.equals(FIGHTER);
        cw.visit(V17,ACC_PUBLIC|ACC_SUPER,internal,null,parent,ai?new String[]{(PREFIX+"ai.AI").replace('.','/')}:null);
        for(var f:fields)cw.visitField(ACC_PUBLIC,f.name,f.desc,null,null).visitEnd();
        var mv=cw.visitMethod(ACC_PUBLIC,"<init>","()V",null,null);
        mv.visitCode();mv.visitVarInsn(ALOAD,0);mv.visitMethodInsn(INVOKESPECIAL,parent,"<init>","()V",false);
        mv.visitInsn(RETURN);mv.visitMaxs(1,1);mv.visitEnd();
        if(ai){var m=cw.visitMethod(ACC_PUBLIC,"advance","(F)V",null,null);m.visitCode();m.visitVarInsn(ALOAD,0);m.visitVarInsn(FLOAD,1);
            m.visitMethodInsn(INVOKESTATIC,"io/combatturbo/agent/ai/RuntimeFixtureTests","observe","(Ljava/lang/Object;F)V",false);
            m.visitInsn(RETURN);m.visitMaxs(2,2);m.visitEnd();}
        if(name.equals(SHIP)){
            for(String n:List.of("isFighter","isHulk","isTargetable"))stub(cw,n,"()Z",ICONST_0,IRETURN);
            stub(cw,"isAlive","()Z",ICONST_1,IRETURN);
            var flags=cw.visitMethod(ACC_PUBLIC,"getAIFlags","()Ljava/lang/Object;",null,null);
            flags.visitCode();
            flags.visitMethodInsn(INVOKESTATIC,"io/combatturbo/agent/ai/RuntimeFixtureTests","observeOwnerFlagWarm","()Ljava/lang/Object;",false);
            flags.visitInsn(ARETURN);flags.visitMaxs(1,1);flags.visitEnd();
            stub(cw,"getStationSlot","()Ljava/lang/Object;",ACONST_NULL,ARETURN);
        }
        if(name.equals(PREFIX+"CombatEngine")){
            var m=cw.visitMethod(ACC_PUBLIC,"getObjects","()Lfixture/Repository;",null,null);
            m.visitCode();m.visitTypeInsn(NEW,"fixture/Repository");m.visitInsn(DUP);
            m.visitMethodInsn(INVOKESPECIAL,"fixture/Repository","<init>","()V",false);
            m.visitInsn(ARETURN);m.visitMaxs(2,1);m.visitEnd();
        }
        if(name.equals("fixture.Repository")){
            var m=cw.visitMethod(ACC_PUBLIC,"getList","(Ljava/lang/Class;)Ljava/util/List;",null,null);
            m.visitCode();m.visitMethodInsn(INVOKESTATIC,"java/util/List","of","()Ljava/util/List;",true);
            m.visitInsn(ARETURN);m.visitMaxs(1,2);m.visitEnd();
        }
        if(name.equals(PREFIX+BAY)){
            var gs=cw.visitMethod(ACC_PUBLIC,"getShip","()Ljava/lang/Object;",null,null);
            gs.visitCode();gs.visitVarInsn(ALOAD,0);gs.visitFieldInsn(GETFIELD,internal,BAY_CARRIER,"L"+SHIP.replace('.','/')+";");
            gs.visitInsn(ARETURN);gs.visitMaxs(1,1);gs.visitEnd();
        }
        if(name.equals(PREFIX+HELPER))cw.visitField(ACC_PUBLIC|ACC_STATIC,CACHE,"Ljava/util/List;",null,null).visitEnd();
        cw.visitEnd();
        Path output=classes.resolve(internal+".class");
        Files.createDirectories(output.getParent());Files.write(output,cw.toByteArray());
    }
    private static void stub(ClassWriter w,String n,String d,int push,int ret){var m=w.visitMethod(ACC_PUBLIC,n,d,null,null);
        m.visitCode();m.visitInsn(push);m.visitInsn(ret);m.visitMaxs(1,2);m.visitEnd();}
    private static void iface(Path w,String name,boolean advance)throws Exception{
        String internal=name.replace('.','/');ClassWriter c=new ClassWriter(0);c.visit(V17,ACC_PUBLIC|ACC_ABSTRACT|ACC_INTERFACE,internal,null,"java/lang/Object",null);
        if(advance)c.visitMethod(ACC_PUBLIC|ACC_ABSTRACT,"advance","(F)V",null,null).visitEnd();c.visitEnd();
        Path dest=w.resolve(internal+".class");Files.createDirectories(dest.getParent());Files.write(dest,c.toByteArray());
    }
    private static final String OBJ="java.lang.Object";
    public static void run(Path testDir) throws Exception{
        run(testDir,false);
    }
    private static void run(Path testDir,boolean arena) throws Exception{
        Path testRoot=testDir.toAbsolutePath().normalize();
        Path work=Files.createTempDirectory(testRoot,".work-runtime-");
        try{
            emit(work,VEC,OBJ,new Field("x","F"),new Field("y","F"));
            emit(work,SHIP,OBJ,ref("ai"),ref("loc"),ref("vel"),ref("listenerManager"),ref("station"),
                ref("phaseCloak"),ref("bounds"),ref("groups"),ref("system"),ref("wing"),ref("stationSlot"),ref("childModules"),ref("stats"),
                new Field("isShipWithModules","Z"),new Field("isDrone","Z"),new Field("owner","I"),new Field("isHulk","Z"),new Field("isStation","Z"),new Field("phased","Z"));
            for(String a:List.of(BASIC,FIGHTER))emit(work,a,OBJ,ref("ship"),ref("systemAI"),ref("attackAI"),
                ref("threatEvalAI"),ref("eval"),ref("personality"),ref("wing"),ref("shieldAI"));
            for(String t:List.of(ATT,D,EVAL,AUTO))emit(work,t,OBJ);
            for(String t:List.of("Missile","BallisticProjectile"))emit(work,PREFIX+"entities."+t,OBJ,ref("loc"),ref("vel"));
            emit(work,WG,OBJ,ref("ais"));
            emit(work,"fixture.CustomShip",SHIP);emit(work,"fixture.CustomAi",BASIC);
            iface(work,PREFIX+"ai.AI",true);
            String api="com.fs.starfarer.api.";
            emit(work,PREFIX+"CombatEngine",OBJ,new Field("\u00f5\u00d40000","Z"));
            emit(work,PREFIX+symbol("ai.N","ai.L"),OBJ);
            emit(work,"com.fs.starfarer.api.util.TimeoutTrackerMap",OBJ);
            emit(work,"com.fs.starfarer.util.DynamicStats",OBJ);
            emit(work,PREFIX+HELPER,OBJ);emit(work,"fixture.Repository",OBJ);
            emit(work,PREFIX+STATS,OBJ,ref("\u00f5o0000"));
            emit(work,api+"combat.MutableStat",OBJ,new Field("modified","F"),new Field("needsRecompute","Z"));
            emit(work,api+"combat.ShipwideAIFlags",OBJ);
            String script=api+"plugins.ShipSystemStatsScript";emit(work,script,OBJ);
            emit(work,PREFIX+"systems.F",OBJ,new Field("\u00f800000","L"+script.replace('.','/')+";"));
            emit(work,api+"impl.combat.StockSystemStats",script);emit(work,"fixture.ModStats",script);
            for(String n:List.of(symbol("b","c"),symbol("X","o0Oo"),"G"))emit(work,PREFIX+"ai.system."+n,OBJ);
            emit(work,PREFIX+"ai.M",OBJ,ref(CARRIER),ref(WING_BAY),ref(LEADER),ref(MEMBERS),ref("\u00d3O0000"));
            emit(work,PREFIX+BAY,OBJ,new Field(BAY_CARRIER,"L"+SHIP.replace('.','/')+";"));
            String lpkg=api+"combat.listeners.";
            for(String li:List.of("WeaponRangeModifier","WeaponBaseRangeModifier","WeaponOPCostModifier","FighterOPCostModifier","DamageListener"))
                iface(work,lpkg+li,false);
            emit(work,PREFIX+LM,OBJ,ref(LM_REPO));
            emit(work,"com.fs.util.container.repo.ObjectRepository",OBJ,new Field("forFastContains","Ljava/util/HashSet;"));
            emitImpl(work,api+"impl.hullmods.BallisticRangefinder$RangefinderRangeModifier",OBJ,new String[]{lpkg+"WeaponBaseRangeModifier"});
            emitImpl(work,"fixture.ModDamageTracker",OBJ,new String[]{lpkg+"DamageListener"});
            emitImpl(work,"fixture.ModRangeListener",OBJ,new String[]{lpkg+"WeaponRangeModifier"});
            LoopFixture.write(work);
            var exe=Path.of(System.getProperty("java.home"),"bin","java");
            var javaBinary=Files.isRegularFile(exe)?exe:exe.resolveSibling("java.exe");
            String cp=work+java.io.File.pathSeparator+System.getProperty("java.class.path");
            for(boolean telemetry:new boolean[]{false,true}){
            var child=new ProcessBuilder(javaBinary.toString(),"-XX:+UnlockDiagnosticVMOptions","-XX:-BytecodeVerificationRemote",
                "-Dcombatturbo.ai.telemetry="+telemetry,"-Dcombatturbo.ai.workers=2","-cp",cp,
                RuntimeFixtureTests.class.getName(),"--fixture-child",Boolean.toString(arena)).inheritIO().start();
            try{
                check(child.waitFor(60,java.util.concurrent.TimeUnit.SECONDS),"runtime fixture subprocess timed out");
                check(child.exitValue()==0,"runtime fixture subprocess exit "+child.exitValue());
            }finally{if(child.isAlive()){child.destroyForcibly();child.waitFor();}}
            }
        } finally {
            try(var stream=Files.walk(work)){
                for(Path p:stream.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
    }
    private static Object create(String name) throws Exception{return Class.forName(name).getConstructor().newInstance();}
    private static Object get(Object o,String field) throws Exception{return o.getClass().getField(field).get(o);}
    private static void set(Object o,String field,Object value) throws Exception{o.getClass().getField(field).set(o,value);}
    private static Object vec(float x,float y) throws Exception{
        Object v=create(VEC);set(v,"x",x);set(v,"y",y);return v;
    }
    private static float coord(Object v,String axis) throws Exception{return v.getClass().getField(axis).getFloat(v);}
    private static Object ship(String shipType,String aiType,int index) throws Exception{
        Object s=create(shipType), a=create(aiType), group=create(WG);
        set(s,"ai",a);set(s,"loc",vec(index*11.25f,index*0.3125f));set(s,"vel",vec(1f,2f));
        set(group,"ais",new ArrayList<>(List.of(create(AUTO))));set(s,"groups",new ArrayList<>(List.of(group)));
        set(a,"ship",s);set(a,"attackAI",create(ATT));set(a,"threatEvalAI",create(D));
        Object sys=create(PREFIX+"systems.F");set(sys,"\u00f800000",create("com.fs.starfarer.api.impl.combat.StockSystemStats"));set(s,"system",sys);
        Object stats=create(PREFIX+STATS),time=create("com.fs.starfarer.api.combat.MutableStat");
        set(time,"modified",1f);set(stats,"\u00f5o0000",time);set(s,"stats",stats);
        set(a,"systemAI",create(PREFIX+"ai.system.G"));
        if(aiType.equals(FIGHTER)){Object w=create(PREFIX+"ai.M");set(s,"wing",w);set(a,"wing",w);set(w,LEADER,s);
            set(w,MEMBERS,new ArrayList<>(List.of(s)));set(w,"\u00d3O0000",new ArrayList<>());
            Object liveBay=create(PREFIX+BAY);set(liveBay,BAY_CARRIER,s);set(w,WING_BAY,liveBay);}
        set(a,"eval",create(EVAL));set(a,"personality",SETTINGS[index%SETTINGS.length]);return s;
    }
    @SuppressWarnings({"unchecked","rawtypes"})
    private static void child(boolean arena) throws Exception{
        ArrayList<Object> entities=new ArrayList<>();
        for(int i=0;i<10;i++)entities.add(ship(SHIP,BASIC,i));
        entities.add(ship(SHIP,FIGHTER,10));
        Object left=entities.get(0),target=entities.get(1);
        Object player=ship(SHIP,BASIC,11), shuttle=ship(SHIP,BASIC,12);
        ArrayList<Object> rejected=new ArrayList<>(List.of(player,shuttle,
            ship("fixture.CustomShip",BASIC,14),ship(SHIP,"fixture.CustomAi",15)));
        for(String f:List.of("listenerManager","station","phaseCloak","isStation","isHulk","phased")){
            Object s=ship(SHIP,BASIC,16+rejected.size());
            set(s,f,Set.of("isStation","isHulk","phased").contains(f)?true:new Object());rejected.add(s);
        }
        Object system=ship(SHIP,BASIC,26), autofire=ship(SHIP,BASIC,27);
        set(get(system,"ai"),"systemAI",new Object());rejected.add(system);
        Object group=((List<?>)get(autofire,"groups")).get(0);
        set(group,"ais",new ArrayList<>(List.of(new Object())));rejected.add(autofire);

        for(int i=0;i<11;i++){
            var ship=entities.get(i);
            check(DualLaneGate.actor(ship,get(ship,"ai"),player,shuttle),"eligible stock shape rejected");
            check(SETTINGS[i%SETTINGS.length].equals(get(get(ship,"ai"),"personality")),"fixture personality labels altered");
        }
        for(var ship:rejected)
            check(!DualLaneGate.actor(ship,get(ship,"ai"),player,shuttle),"unsafe actor admitted: "+ship.getClass());
        check(!DualLaneGate.actor(left,get(target,"ai"),player,shuttle),"wrong AI instance admitted");
        set(left,"listenerManager",new Object());
        check(!DualLaneGate.actor(left,get(left,"ai"),player,shuttle),"listener added after initial observation admitted");
        // Safe non-AI listener (e.g. DamageListener / ShipMasterySystem ShipDamageTracker) + stock stateless range listener must be admitted.
        Object lm=create(PREFIX+LM), repo=create("com.fs.util.container.repo.ObjectRepository");
        HashSet<Object> lset=new HashSet<>(List.of(create("fixture.ModDamageTracker"),create("com.fs.starfarer.api.impl.hullmods.BallisticRangefinder$RangefinderRangeModifier")));
        set(repo,"forFastContains",lset);set(lm,LM_REPO,repo);
        set(left,"listenerManager",lm);
        check(DualLaneGate.actor(left,get(left,"ai"),player,shuttle),"safe DamageListener + stock range listener rejected");
        lset.add(create("fixture.ModRangeListener"));
        check(!DualLaneGate.actor(left,get(left,"ai"),player,shuttle),"mod WeaponRangeModifier admitted");
        lset.removeIf(x->x.getClass().getName().equals("fixture.ModRangeListener"));
        check(DualLaneGate.actor(left,get(left,"ai"),player,shuttle),"safe listener still rejected after removing mod range listener");
        set(left,"listenerManager",null);
        check(DualLaneGate.actor(left,get(left,"ai"),player,shuttle),"eligible actor remained rejected");
        Object cruiser=entities.get(0),fighter=entities.get(10),wing=get(fighter,"wing");
        Object badCarrier=ship(SHIP,"fixture.CustomAi",45), bay=create(PREFIX+BAY);
        set(bay,BAY_CARRIER,badCarrier);set(wing,WING_BAY,bay);
        check(!DualLaneGate.actor(fighter,get(fighter,"ai"),null,null),"custom bay carrier was admitted");
        set(wing,CARRIER,cruiser);check(DualLaneGate.actor(fighter,get(fighter,"ai"),null,null),"direct stock carrier precedence lost");
        set(wing,CARRIER,badCarrier);check(!DualLaneGate.actor(fighter,get(fighter,"ai"),null,null),"direct mod carrier admitted");
        set(wing,CARRIER,cruiser);
        for(String field:List.of("childModules","isShipWithModules","stationSlot")){
            set(cruiser,field,field.equals("childModules")?new ArrayList<>(List.of(fighter)):field.equals("isShipWithModules")?true:new Object());
            check(!DualLaneGate.actor(cruiser,get(cruiser,"ai"),null,null),"module shape accepted: "+field);
            set(cruiser,field,field.equals("isShipWithModules")?false:null);
        }
        Object controller=get(cruiser,"ai");
        for(String n:List.of(symbol("b","c"),symbol("X","o0Oo"))){
            set(controller,"systemAI",create(PREFIX+"ai.system."+n));check(!DualLaneGate.actor(cruiser,controller,null,null),"unsafe stock system "+n);}
        set(controller,"systemAI",create(PREFIX+"ai.system.G"));
        Object sys=get(cruiser,"system");set(sys,"\u00f800000",create("fixture.ModStats"));check(!DualLaneGate.actor(cruiser,controller,null,null),"mod stats script admitted");
        set(sys,"\u00f800000",create("com.fs.starfarer.api.impl.combat.StockSystemStats"));
        check(DualLaneGate.actor(cruiser,controller,null,null),"normal cruiser with both stock scripts rejected");
        Object engine=create(PREFIX+"CombatEngine");
        certificate(engine);
        var cache=Class.forName(PREFIX+HELPER).getField(CACHE);
        var coldEngine=create(PREFIX+"CombatEngine");
        check(cache.get(null)==null&&SharedStatePatches.prewarm(coldEngine,new Object[0],0)
            &&cache.get(null) instanceof ArrayList<?> list&&list.isEmpty(),"profile-specific cold cache");
        Object warmed=cache.get(null);
        check(SharedStatePatches.prewarm(coldEngine,new Object[0],0)&&cache.get(null)==warmed,"cache identity");
        for(int i=0;i<30;i++)entities.add(ship(SHIP,FIGHTER,30+i));
        // Attach a third-party DamageListener (modeling ShipMasterySystem ShipDamageTracker) to every stock ship/fighter; workers must stay active.
        for(Object e:entities){
            Object eLm=create(PREFIX+LM), eRepo=create("com.fs.util.container.repo.ObjectRepository");
            set(eRepo,"forFastContains",new HashSet<>(List.of(create("fixture.ModDamageTracker"))));
            set(eLm,LM_REPO,eRepo);set(e,"listenerManager",eLm);
        }
        // Deliberately add one mod AI + its wing. Other exact stock actors still run on workers.
        set(badCarrier,"owner",1);entities.add(badCarrier);
        Object badFighter=ship(SHIP,FIGHTER,80);set(get(badFighter,"wing"),CARRIER,badCarrier);entities.add(badFighter);
        Object flagship=ship(SHIP,BASIC,0);set(flagship,"ai",null);set(flagship,"owner",0);entities.add(flagship);
        var flagshipFlags=new DualLaneGate.ForeignFlags();flagshipFlags.observe(flagship);
        check(flagshipFlags.permits(cruiser,controller),"ai-null flagship blocked Basic lane");
        owner=Thread.currentThread();
        ownerFlagWarms=0;
        String savedIso=System.getProperty("combatturbo.wave4.perShipIsolation");
        System.setProperty("combatturbo.wave4.perShipIsolation","false");
        Wave4IsolationRuntime.refreshConfiguration();
        try{
        for(int i=0;i<4;i++){
            calls.clear();engine.getClass().getMethod("fixtureLoop",float.class,List.class).invoke(engine,.25f,entities);
            check(calls.size()==entities.size()-1,"not every AI fixture advanced");
            check(calls.get(get(badCarrier,"ai"))==owner&&calls.get(get(badFighter,"ai"))==owner,"mod carrier/wing off owner");
        }
        check(ownerFlagWarms==4,"non-drone flagship flags not warmed on owner");
        if(ParallelAiRuntime.MEASURE)check(ParallelAiRuntime.basicWorkerHits()>0&&ParallelAiRuntime.fighterWorkerHits()>0,"no successful fixture calls on both worker types");
        else check(ParallelAiRuntime.basicWorkerHits()==0&&ParallelAiRuntime.fighterWorkerHits()==0,"disabled hit counters");
        check(calls.entrySet().stream().anyMatch(en->en.getValue()!=owner&&DualLaneGate.exact(en.getKey(),BASIC))
            &&calls.entrySet().stream().anyMatch(en->en.getValue()!=owner&&DualLaneGate.exact(en.getKey(),FIGHTER)),"no actual workers");
        set(cruiser,"bounds",new Object());check(!DualLaneGate.actor(cruiser,controller,null,null),"uncloneable ship admitted");set(cruiser,"bounds",null);
        var foreign=new DualLaneGate.ForeignFlags();set(badCarrier,"isDrone",true);foreign.observe(badCarrier);
        check(!foreign.permits(cruiser,controller),"cross-drone reader admitted");
        // Cross-ship foreign WeaponRangeModifier on any ship must block Fast Lane for all actors (both BasicShipAI and FighterAI).
        Object modRangeLm=create(PREFIX+LM), modRangeRepo=create("com.fs.util.container.repo.ObjectRepository");
        set(modRangeRepo,"forFastContains",new HashSet<>(List.of(create("fixture.ModRangeListener"))));
        set(modRangeLm,LM_REPO,modRangeRepo);
        set(badCarrier,"isDrone",false);set(badCarrier,"listenerManager",modRangeLm);
        var foreignRange=new DualLaneGate.ForeignFlags();foreignRange.observe(badCarrier);
        check(!foreignRange.permits(cruiser,controller),"cross-ship mod WeaponRangeModifier admitted cruiser");
        check(!foreignRange.permits(fighter,get(fighter,"ai")),"cross-ship mod WeaponRangeModifier admitted fighter");
        // Safe non-range listener on every ship (e.g. ShipDamageTracker) must keep Fast Lane open.
        set(modRangeRepo,"forFastContains",new HashSet<>(List.of(create("fixture.ModDamageTracker"))));
        var safeOnly=new DualLaneGate.ForeignFlags();safeOnly.observe(cruiser);safeOnly.observe(fighter);
        check(safeOnly.permits(cruiser,controller)&&safeOnly.permits(fighter,get(fighter,"ai")),"safe DamageListener blocked cross-ship permits");
        endAndTelemetry(engine,entities,badCarrier,badFighter,flagship);
        }finally{
            if(savedIso==null)System.clearProperty("combatturbo.wave4.perShipIsolation");
            else System.setProperty("combatturbo.wave4.perShipIsolation",savedIso);
            Wave4IsolationRuntime.refreshConfiguration();
        }
        System.out.println("PASS mixed fleet fixture: actual transformed "+VersionProfile.current()+" iterator + production begin/queue/finish, exact stock cruiser + fighter worker hits "
            +ParallelAiRuntime.basicWorkerHits()+"/"+ParallelAiRuntime.fighterWorkerHits()+", mod carrier + wing owner-only, listener gate verified");
    }
    private static java.lang.reflect.Field hidden(Class<?> c,String n)throws Exception{
        var f=c.getDeclaredField(n);f.setAccessible(true);return f;
    }
    private static void endAndTelemetry(Object engine,ArrayList<Object> entities,Object mod,Object badFighter,Object noAi)throws Exception{
        ThreadLocal<?> live=(ThreadLocal<?>)hidden(ParallelAiRuntime.class,"LIVE").get(null);
        ThreadLocal<?> state=(ThreadLocal<?>)hidden(SharedStateRuntime.class,"STATE").get(null);
        ThreadLocal<?> query=(ThreadLocal<?>)hidden(io.combatturbo.agent.FastGridState.class,"QUERY").get(null);
        ThreadLocal<?> free=(ThreadLocal<?>)hidden(io.combatturbo.agent.FastGridState.class,"FREE").get(null);
        check(live.get()!=null,"expected live fixture");
        for(int pass=0;pass<3;pass++){
            if(pass!=0){ // true depth-zero actions, including nested abort/finish
                ParallelAiRuntime.begin(engine,new Object(),entities,null,null);
                var l=live.get();var lanes=(Map<?,?>)hidden(l.getClass(),"lanes").get(l);
                check(lanes.size()==entities.size()-3&&!lanes.containsKey(mod)&&!lanes.containsKey(badFighter)&&!lanes.containsKey(noAi),"mode-dependent admission");
                ParallelAiRuntime.begin(engine,new Object(),entities,null,null);
                ParallelAiRuntime.onCombatEnd();
                check(live.get()==l&&hidden(l.getClass(),"depth").getInt(l)==2,"premature close");
                ParallelAiRuntime.abort();check(live.get()==l&&hidden(l.getClass(),"depth").getInt(l)==1,"nested abort closed");
                if(pass==1)ParallelAiRuntime.abort();else try{ParallelAiRuntime.finish();}catch(Throwable ex){throw new AssertionError(ex);}
            }else{
                Object l=live.get(),batch=hidden(l.getClass(),"batch").get(l);
                Object pool=hidden(batch.getClass(),"pool").get(batch);
                Thread[] workers=(Thread[])hidden(pool.getClass(),"team").get(pool);
                Object st=state.get(),q=query.get(),fr=free.get();
                ParallelAiRuntime.onCombatEnd();
                check(Arrays.stream(workers).noneMatch(Thread::isAlive),"workers not joined");
                check(state.get()!=st&&query.get()!=q&&free.get()!=fr,"owner caches retained");
            }
            check(live.get()==null&&!io.combatturbo.agent.FastGridState.readOnlyAiPhase(),"end/abort retained live or phase");
        }
        Object st=state.get(),q=query.get(),fr=free.get();ParallelAiRuntime.onCombatEnd();
        check(state.get()!=st&&query.get()!=q&&free.get()!=fr,"no-live teardown retained caches");
        var poolClass=new org.objectweb.asm.tree.ClassNode();
        try(var stream=CombatWorkerPool.class.getResourceAsStream("CombatWorkerPool.class")){new ClassReader(stream).accept(poolClass,0);}
        var w=poolClass.methods.stream().filter(m->m.name.equals("worker")).findFirst().orElseThrow();
        for(String target:List.of("io/combatturbo/agent/FastGridState","io/combatturbo/agent/ai/SharedStateRuntime"))
            check(Arrays.stream(w.instructions.toArray()).anyMatch(i->i instanceof org.objectweb.asm.tree.MethodInsnNode m&&m.owner.equals(target)&&m.name.equals("releaseThreadCaches")),"worker finally missing "+target);
        if(ParallelAiRuntime.MEASURE){
            Class<?> hits=Class.forName(ParallelAiRuntime.class.getName()+"$Hits");var summary=hits.getDeclaredMethod("summary");summary.setAccessible(true);
            String snapshot=(String)summary.invoke(null);
            // Four engine loops and two explicit prepare passes each encounter one mod-AI and one ai-null ship.
            check(snapshot.matches(".*\\bmod_ai=6\\b.*")&&snapshot.matches(".*\\bno_ai=6\\b.*")&&snapshot.contains("fighter_actor=6")&&snapshot.contains("fixture.CustomAi"),"wrong reason counts: "+snapshot);
            var list=new ArrayList<>(entities.subList(0,3));
            ParallelAiRuntime.begin(engine,new Object(),list,null,null);ParallelAiRuntime.abort();
            check(((String)summary.invoke(null)).contains("batch_below_min_fast=3"),"wrong batch fallback units");
            var one=ship(SHIP,BASIC,73);set(one,"bounds",new Object());list.clear();list.add(one);
            ParallelAiRuntime.begin(engine,new Object(),list,null,null);ParallelAiRuntime.abort();
            check(((String)summary.invoke(null)).contains("basic_bounds=1"),"bounds reason lost");
            ParallelAiRuntime.begin(engine,new Object(),entities,null,null);
            check(ParallelAiRuntime.queue(entities.get(0),get(entities.get(1),"ai"),.25f),"queue fixture");
            ParallelAiRuntime.abort();check(((String)summary.invoke(null)).contains("ai_changed_force_serial=1"),"queue reason lost");
            // Force >16 distinct names to race on the same sample category without mutating production counters.
            Class<?> count=Class.forName(hits.getName()+"$Count");var ctor=count.getDeclaredConstructor();ctor.setAccessible(true);
            Object c=ctor.newInstance();var sample=count.getDeclaredMethod("sample",Object.class);sample.setAccessible(true);
            var team=java.util.concurrent.Executors.newFixedThreadPool(6);
            try{
                var jobs=new ArrayList<java.util.concurrent.Callable<Void>>();
                for(int i=0;i<64;i++){Class<?> type=java.lang.reflect.Array.newInstance(Object.class,new int[i+1]).getClass();
                    jobs.add(()->{sample.invoke(c,type);sample.invoke(c,type);return null;});}
                for(var f:team.invokeAll(jobs))f.get();
            }finally{team.shutdownNow();}
            check(((Set<?>)hidden(count,"samples").get(c)).size()==16,"unbounded or duplicate samples");
            ParallelAiRuntime.onCombatEnd();
        }
        System.out.println("PASS P0c end hooks, pool join, owner caches, no-live + nested abort/finish, mode="+ParallelAiRuntime.MEASURE+" same 41 FAST lanes");
    }
    private static Thread owner;
    private static int ownerFlagWarms;
    public static Object observeOwnerFlagWarm(){
        check(Thread.currentThread()==owner,"flagship flags warmed by worker");
        ownerFlagWarms++;
        return null;
    }
    private static final java.util.concurrent.ConcurrentMap<Object,Thread> calls=new java.util.concurrent.ConcurrentHashMap<>();
    public static void observe(Object ai,float dt){
        check(dt==.25f&&calls.put(ai,Thread.currentThread())==null,"fixture duplicate/time delta");
        java.util.concurrent.locks.LockSupport.parkNanos(200000L);
    }
    private static void certificate(Object engine)throws Exception{
        var report=TurboRuntime.class.getDeclaredMethod("report",String.class,TurboRuntime.State.class,String.class,String.class,long.class);
        report.setAccessible(true);
        var ids=new ArrayList<>(Wave4Ai.patches().stream().filter(p->p.id().startsWith("wave4-ai-")
            &&!p.id().equals("wave4-ai-deferred-system-ai")).map(io.combatturbo.agent.CombatPatch::id).toList());
        ids.addAll(List.of("collision-grid","fleet-manager-deployed-index","repo-getlist-cache","listener-range-fastpath"));
        check(ids.size()==17,"fixture cert prereq count");
        for(String id:ids)report.invoke(null,id,TurboRuntime.State.APPLIED,"fixture","fixture",0L);
        check(Wave4Ai.certified(engine),"positive prerequisite fixture rejected");
        for(String id:ids){
            for(var missing:List.of(TurboRuntime.State.DISABLED,TurboRuntime.State.SKIPPED_STRUCTURAL)){
                report.invoke(null,id,TurboRuntime.State.WAITING,"fixture","fixture",0L);report.invoke(null,id,missing,"fixture","fixture",0L);
                check(!Wave4Ai.certified(engine),"certified with "+id+" "+missing);
            }
            report.invoke(null,id,TurboRuntime.State.APPLIED,"fixture","fixture",0L);
        }
    }
    public static void main(String[] args) throws Exception{
        if(args.length!=2 || !"--fixture-child".equals(args[0])) throw new IllegalArgumentException("fixture child only");
        child(Boolean.parseBoolean(args[1]));
    }
}
