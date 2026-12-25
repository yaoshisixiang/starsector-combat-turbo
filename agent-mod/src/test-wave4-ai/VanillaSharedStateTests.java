package io.combatturbo.agent;

import io.combatturbo.agent.ai.SharedStatePatches;
import io.combatturbo.agent.ai.SharedStateRuntime;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import java.util.*;
import java.util.concurrent.*;

/** Verifies raw actual RC8 bytes via PatchEngine before loading only the target classes. */
public final class VanillaSharedStateTests {
    private static String symbol(String rc8,String rc10){return VersionProfile.current().isRc10()?rc10:rc8;}
    private static final String FLAGS="com.fs.starfarer.api.combat.ShipwideAIFlags",SHIP="com.fs.starfarer.combat.entities.Ship";
    private static final String STAT="com.fs.starfarer.api.combat.MutableStat";
    private static final String BONUS="com.fs.starfarer.api.combat.StatBonus";
    private static final String ENGINE="com.fs.starfarer.combat.CombatEngine";
    private static final String TIMEOUT="com.fs.starfarer.api.util.TimeoutTrackerMap";
    private static final String BEHAVIOR="com.fs.starfarer.combat.ai."+symbol("N","L");
    private static final String DYNAMIC="com.fs.starfarer.util.DynamicStats";
    private static final String PROF="com.fs.profiler.Profiler";
    private static final String SCRATCH="com.fs.starfarer.combat.ai."+symbol("OO0O","N");
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}

    public static void run() throws Exception{
        var parent=ClassLoader.getSystemClassLoader();
        var patches=SharedStatePatches.patches();
        var config=new Properties();
        for(var patch:patches)config.setProperty("patch."+patch.id(),"true");
        var engine=new PatchEngine(new Config(config),patches);
        var transformed=new HashMap<String,byte[]>();
        for(String name:List.of(STAT,BONUS,PROF,SCRATCH,FLAGS,SHIP,ENGINE,TIMEOUT,DYNAMIC,BEHAVIOR,"com.fs.starfarer.combat.ai.attack.AttackAIModule","com.fs.starfarer.combat.entities.BaseEntity")){
            String internal=name.replace('.','/');
            try(var in=parent.getResourceAsStream(internal+".class")){
                check(in!=null,"missing actual game resource "+name);
                byte[] raw=in.readAllBytes();
                // Raw and marked retransformation contracts are exercised by the engine suite.
                byte[] b=engine.transform(parent,internal,null,null,raw);
                check(b!=null,"actual game transform missed "+name+": "+TurboRuntime.snapshot());
                check(engine.transform(parent,internal,null,null,b)==null,"idempotence failed "+name);
                if(name.equals(SHIP)){
                    var node=new ClassNode();new ClassReader(b).accept(node,ClassReader.SKIP_CODE);
                    check(node.fields.stream().anyMatch(f->f.name.equals("shipTarget")&&f.desc.equals("Lcom/fs/starfarer/combat/entities/Ship;")&&(f.access&ACC_VOLATILE)!=0),"shipTarget not volatile");
                } else if(!name.equals(ENGINE)) transformed.put(name,b);
            }
        }
        // Only substitute the native clock; execute real transformed Profiler Java.
        var cw=new ClassWriter(0);
        cw.visit(V17,ACC_PUBLIC,"org/lwjgl/Sys",null,"java/lang/Object",null);
        for(String method:List.of("getTime","getTimerResolution")){
            var mv=cw.visitMethod(ACC_PUBLIC|ACC_STATIC,method,"()J",null,null);
            mv.visitCode();mv.visitInsn(LCONST_1);mv.visitInsn(LRETURN);mv.visitMaxs(2,0);mv.visitEnd();
        }
        cw.visitEnd();
        transformed.put("org.lwjgl.Sys",cw.toByteArray());
        var loader=new ClassLoader(parent){
            @Override protected Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException {
                if(!transformed.containsKey(name)&&!name.startsWith(FLAGS+"$")&&!name.startsWith(STAT+"$")&&!name.startsWith(PROF+"$")&&!name.startsWith(TIMEOUT+"$"))
                    return super.loadClass(name,resolve);
                synchronized(getClassLoadingLock(name)){
                    var cls=findLoadedClass(name);
                    if(cls==null){
                        byte[] b=transformed.get(name);
                        if(b==null)try(var in=parent.getResourceAsStream(name.replace('.','/')+".class")){
                            if(in==null)throw new ClassNotFoundException(name); b=in.readAllBytes();
                        }catch(java.io.IOException e){throw new ClassNotFoundException(name,e);}
                        cls=defineClass(name,b,0,b.length);
                    }
                    if(resolve)resolveClass(cls);
                    return cls;
                }
            }
        };
        sharedCollections(transformed, parent);
        flagStress(loader);
        flagSnapshotToctouStress(loader);
        shipTargetSnapshotTest();
        stats(loader,parent);
        activeModifiers(loader);
        profiler(loader,transformed.get(PROF));
        oo0oWrapper(transformed.get(SCRATCH));
        boundsClone(parent);
        P0bGeometryTests.geometry(parent);
        P0bGeometryTests.fleet(parent);
    }


    private static void sharedCollections(Map<String,byte[]> classes,ClassLoader parent)throws Exception{
        // Separate the real utility classes from the existing isolated numerical stat tests.
        var loader=new ClassLoader(parent){
            @Override protected Class<?> loadClass(String name,boolean resolve)throws ClassNotFoundException{
                if(!name.equals(DYNAMIC)&&!name.equals(TIMEOUT)&&!name.startsWith(TIMEOUT+"$"))return super.loadClass(name,resolve);
                synchronized(getClassLoadingLock(name)){
                    var c=findLoadedClass(name);
                    if(c==null){
                        byte[] b=classes.get(name);
                        if(b==null)try(var in=parent.getResourceAsStream(name.replace('.','/')+".class")){
                            if(in==null)throw new ClassNotFoundException(name);b=in.readAllBytes();
                        }catch(java.io.IOException ex){throw new ClassNotFoundException(name,ex);}
                        c=defineClass(name,b,0,b.length);
                    }
                    if(resolve)resolveClass(c);
                    return c;
                }
            }
        };
        var t=loader.loadClass(TIMEOUT);
        var timeout=t.getConstructor().newInstance();
        var set=t.getMethod("set",Object.class,Object.class,float.class);
        var has=t.getMethod("contains",Object.class);
        var item=t.getMethod("getItem",Object.class);
        var advance=t.getMethod("advance",float.class);
        var commit=behaviorCommit(classes.get(BEHAVIOR),loader,timeout);
        var d=loader.loadClass(DYNAMIC);
        var dyn=d.getConstructor().newInstance();
        var stat=d.getMethod("getStat",String.class);
        var mod=d.getMethod("getMod",String.class);
        var value=d.getMethod("getValue",String.class);
        var flags=parent.loadClass(FLAGS);
        Map<String,Object> data=Collections.synchronizedMap(new HashMap<>());
        var keys=List.of("phase_cloak_flux_level_for_min_speed_mod","phase_cloak_speed","do_not_fire_through");
        var mods=new ConcurrentHashMap<String,Object>();
        var stats=new ConcurrentHashMap<String,Object>();
        var flagRefs=new ConcurrentHashMap<String,Object>();
        Map<String,Object> committed=new HashMap<>(){
            @Override public Object put(String key,Object value){
                check(Thread.holdsLock(timeout),"behavior commit escaped timeout monitor");
                return super.put(key,value);
            }
        };
        final int threads=6, iterations=1500;
        var firstTouch=new CyclicBarrier(threads);
        var executor=Executors.newFixedThreadPool(threads);
        try{
            var futures=new ArrayList<Future<?>>();
            for(int w=0;w<threads;w++){
                final int worker=w;
                futures.add(executor.submit(()->{
                    SharedStateRuntime.enterParallelCall();
                    try{
                        firstTouch.await(20,TimeUnit.SECONDS);
                        for(int i=0;i<iterations;i++){
                            String key=worker+":"+i;
                            data.put(key,Boolean.TRUE);
                            check(data.containsKey(key),"custom-data key lost");
                            set.invoke(timeout,key,Boolean.TRUE,2f);
                            check(Boolean.TRUE.equals(has.invoke(timeout,key))&&Boolean.TRUE.equals(item.invoke(timeout,key)),"timeout key lost");
                            if((i&63)==0){
                                var candidates=List.of(worker);
                                check(commit.invoke(null,timeout,key,committed,candidates,0f)==candidates,"stock cooldown commit changed");
                            }
                            String flagship="nonAI_SAIF_flagship_"+i;
                            var f=SharedStateRuntime.canonicalNonAiFlags(data,flagship,flags);
                            check(flagRefs.computeIfAbsent(flagship,k->f)==f,"split flagship flags");
                            String phase=i<keys.size()?keys.get(i):"phase_ship_"+i;
                            var b=mod.invoke(dyn,phase);
                            var s=stat.invoke(dyn,phase);
                            value.invoke(dyn,phase);
                            check(mods.computeIfAbsent(phase,k->b)==b&&stats.computeIfAbsent(phase,k->s)==s,"split dynamic stat");
                        }
                        return null;
                    }finally{SharedStateRuntime.exitParallelCall();}
                }));
            }
            for(var f:futures)f.get(60,TimeUnit.SECONDS);
        }finally{executor.shutdownNow();}
        check(committed.size()==threads*((iterations+63)/64),"behavior commit lost a marker");
        var throwing=new HashMap<String,Object>(){
            @Override public Object put(String key,Object value){throw new IllegalStateException("injected commit failure");}
        };
        try{commit.invoke(null,timeout,"injected",throwing,List.of("target"),0f);throw new AssertionError("missing commit failure");}
        catch(java.lang.reflect.InvocationTargetException ex){
            check(ex.getCause() instanceof IllegalStateException&&"injected commit failure".equals(ex.getCause().getMessage())
                &&!Thread.holdsLock(timeout),"commit must release monitor and preserve exception");
        }
        check(data.size()==(threads+1)*iterations&&flagRefs.size()==iterations,"shared map entries");
        for(var e:flagRefs.entrySet())check(data.get(e.getKey())==e.getValue(),"flag not published");
        data.put("nonAI_SAIF_legacy","unexpected vanilla value");
        check(flags.isInstance(SharedStateRuntime.canonicalNonAiFlags(data,"nonAI_SAIF_legacy",flags)),"legacy invalid flag value not replaced");
        check(((Map<?,?>)d.getMethod("getMods").invoke(dyn)).equals(mods)
            &&((Map<?,?>)d.getMethod("getStats").invoke(dyn)).equals(stats),"dynamic entries missing");
        advance.invoke(timeout,3f);
        for(int w=0;w<threads;w++)for(int i=0;i<iterations;i++)
            check(Boolean.FALSE.equals(has.invoke(timeout,w+":"+i)),"timeout failed to expire");
        System.out.println("PASS S2 P0-1/P0-2/P1-1: 6x1500 concurrent raw custom-data and real TimeoutTrackerMap; canonical flagship flags and real DynamicStats; owner-thread expiry; real stock behavior commit tail and exception release");
    }

    /**
     * Execute the actual transformed RC8/RC10 commit tail. The prefix ship
     * scan/engine singleton is replaced with input score/list/map/tracker;
     * every monitor, branch, RNG call, map update and timeout call is retained.
     */
    private static java.lang.reflect.Method behaviorCommit(byte[] bytes,ClassLoader parent,Object timeout)throws Exception{
        var n=new ClassNode();new ClassReader(bytes).accept(n,ClassReader.SKIP_FRAMES|ClassReader.SKIP_DEBUG);
        var m=n.methods.stream().filter(x->x.name.equals("o00000")&&x.desc.equals("()Ljava/util/List;")).findFirst().orElseThrow();
        var nodes=Arrays.asList(m.instructions.toArray());
        var enter=nodes.stream().filter(x->x.getOpcode()==MONITORENTER).findFirst().orElseThrow();
        var start=enter;
        for(int i=0;i<4;i++)start=start.getPrevious();
        String owner="fixture/BehaviorCommitSpecimen";
        String timeoutName=TIMEOUT.replace('.','/');
        var out=new ClassNode();
        out.visit(V17,ACC_PUBLIC,owner,null,"java/lang/Object",null);
        var body=new MethodNode(ACC_PUBLIC|ACC_STATIC,"run","(L"+timeoutName+";Ljava/lang/String;Ljava/util/Map;Ljava/util/List;F)Ljava/util/List;",null,null);
        out.methods.add(body);
        // Match the original local numbers used in the retained tail.
        body.instructions.add(new VarInsnNode(ALOAD,3));body.instructions.add(new VarInsnNode(ASTORE,5));
        body.instructions.add(new VarInsnNode(FLOAD,4));body.instructions.add(new VarInsnNode(FSTORE,8));
        var labels=new HashMap<LabelNode,LabelNode>();
        for(var q:nodes)if(q instanceof LabelNode l)labels.put(l,new LabelNode());
        for(var q=start;q!=null;q=q.getNext()){
            if(q instanceof MethodInsnNode c&&c.owner.equals(ENGINE.replace('.','/'))){
                if(c.name.equals("getInstance"))continue;
                if(c.name.equals("getCustomDataWithTimeout")){body.instructions.add(new VarInsnNode(ALOAD,0));continue;}
                if(c.name.equals("getCustomData")){body.instructions.add(new VarInsnNode(ALOAD,2));continue;}
                throw new AssertionError("unexpected engine call "+c.name);
            }
            if(q instanceof FieldInsnNode f&&f.getOpcode()==GETSTATIC&&f.owner.equals(n.name)&&f.desc.equals("Ljava/lang/String;"))
                body.instructions.add(new LdcInsnNode(f.name));
            else body.instructions.add(q.clone(labels));
        }
        for(var t:m.tryCatchBlocks)body.tryCatchBlocks.add(new TryCatchBlockNode(labels.get(t.start),labels.get(t.end),labels.get(t.handler),t.type));
        var writer=new ClassWriter(ClassWriter.COMPUTE_FRAMES|ClassWriter.COMPUTE_MAXS);out.accept(writer);
        var cl=new ClassLoader(parent){
            Class<?> define(){byte[] b=writer.toByteArray();return defineClass(owner.replace('/','.'),b,0,b.length);}
        };
        return cl.define().getMethod("run",timeout.getClass(),String.class,Map.class,List.class,float.class);
    }
    private static void boundsClone(ClassLoader loader) throws Exception{
        var type=loader.loadClass("com.fs.starfarer.combat.E."+symbol("o0OO","String"));
        var bounds=type.getConstructor().newInstance();
        type.getMethod("addSegment",float.class,float.class,float.class,float.class)
            .invoke(bounds,1f,2f,3f,4f);
        var original=(List<?>)type.getField("segments").get(bounds);
        check(original.size()==1&&SharedStateRuntime.boundsView(bounds)==bounds,"owner bounds identity");
        Object previous=null;
        for(int i=0;i<2;i++){
            SharedStateRuntime.enterParallelCall();
            try{
                var copy=SharedStateRuntime.boundsView(bounds);
                var segments=(List<?>)type.getField("segments").get(copy);
                check(type.isInstance(copy)&&copy!=bounds&&copy!=previous
                    &&SharedStateRuntime.boundsView(bounds)==copy&&segments.size()==1
                    &&segments.get(0)!=original.get(0),"worker bounds clone/cache");
                previous=copy;
            }finally{SharedStateRuntime.exitParallelCall();}
        }
        System.out.println("PASS real bounds clone: original owner identity, per-call cached deep copy, no cross-call reuse");
    }

    private static void flagStress(ClassLoader loader)throws Exception{
        Class<?> cls=loader.loadClass(FLAGS), key=loader.loadClass(FLAGS+"$AIFlags");
        var keys=key.getEnumConstants();var flags=cls.getConstructor().newInstance();
        var set=cls.getMethod("setFlag",key,float.class,Object.class);var unset=cls.getMethod("unsetFlag",key);
        var advance=cls.getMethod("advance",float.class);var has=cls.getMethod("hasFlag",key);var get=cls.getMethod("getCustom",key);
        for(var m:cls.getDeclaredMethods())check(java.lang.reflect.Modifier.isSynchronized(m.getModifiers()),"unguarded flags: "+m);
        int threads=8, rounds=2000;var pool=Executors.newFixedThreadPool(threads);
        var ready=new CyclicBarrier(threads);var futures=new ArrayList<Future<?>>();
        try{
            for(int i=0;i<threads;i++){int n=i;futures.add(pool.submit(()->{
                ready.await(5,TimeUnit.SECONDS);
                for(int k=0;k<rounds;k++){
                    Object own=keys[n],shared=keys[threads],value=new Object();unset.invoke(flags,own);
                    set.invoke(flags,own,Float.POSITIVE_INFINITY,value);set.invoke(flags,shared,.25f,n);
                    if((k&1)==0)unset.invoke(flags,shared);
                    advance.invoke(flags,.01f);check((boolean)has.invoke(flags,own)&&get.invoke(flags,own)==value,"lost private key");
                }return null;
            }));}
            for(var task:futures)task.get(30,TimeUnit.SECONDS);
            for(int i=0;i<threads;i++)check((boolean)has.invoke(flags,keys[i]),"lost final key");
        }finally{pool.shutdownNow();}
        System.out.println("PASS real transformed ShipwideAIFlags: 8 x 2000 shared/private read/write/advance; no lost keys; actual Ship.shipTarget volatile");
    }
    private static void flagSnapshotToctouStress(ClassLoader loader)throws Exception{
        Class<?> cls=loader.loadClass(FLAGS), key=loader.loadClass(FLAGS+"$AIFlags");
        var keys=key.getEnumConstants();
        Object carrierKey=Enum.valueOf((Class<? extends Enum>)key,"CARRIER_FIGHTER_TARGET");
        Object maneuverKey=Enum.valueOf((Class<? extends Enum>)key,"MANEUVER_TARGET");
        var carrierFlags=cls.getConstructor().newInstance();
        var set=cls.getMethod("setFlag",key,float.class,Object.class);
        var unset=cls.getMethod("unsetFlag",key);
        var advance=cls.getMethod("advance",float.class);
        var has=cls.getMethod("hasFlag",key);
        var get=cls.getMethod("getCustom",key);
        Object targetA=new Object(), targetB=new Object();
        int readers=5, waves=120, iters=200;
        var pool=Executors.newFixedThreadPool(readers+1);
        try{
            for(int w=0;w<waves;w++){
                boolean presentAtStart=(w&1)==0;
                unset.invoke(carrierFlags,carrierKey);unset.invoke(carrierFlags,maneuverKey);
                if(presentAtStart){
                    set.invoke(carrierFlags,carrierKey,0.5f,targetA);
                    set.invoke(carrierFlags,maneuverKey,0.5f,targetB);
                }
                SharedStateRuntime.beginWave();
                var start=new CyclicBarrier(readers+1);
                var tasks=new ArrayList<Future<?>>();
                tasks.add(pool.submit(()->{
                    start.await(5,TimeUnit.SECONDS);
                    SharedStateRuntime.setCurrentOwner(null,carrierFlags);
                    SharedStateRuntime.enterParallelCall();
                    try{
                        for(int k=0;k<iters;k++){
                            unset.invoke(carrierFlags,carrierKey);
                            check(!(boolean)has.invoke(carrierFlags,carrierKey),"owner did not see own unset");
                            set.invoke(carrierFlags,carrierKey,0.01f,targetB);
                            check((boolean)has.invoke(carrierFlags,carrierKey)&&get.invoke(carrierFlags,carrierKey)==targetB,"owner did not see own set");
                            advance.invoke(carrierFlags,0.02f);
                            unset.invoke(carrierFlags,maneuverKey);
                            set.invoke(carrierFlags,maneuverKey,0.5f,targetA);
                        }
                    }finally{SharedStateRuntime.exitParallelCall();SharedStateRuntime.clearCurrentOwner();}
                    return null;
                }));
                for(int r=0;r<readers;r++){
                    Object foreignFlags=cls.getConstructor().newInstance();
                    tasks.add(pool.submit(()->{
                        start.await(5,TimeUnit.SECONDS);
                        SharedStateRuntime.setCurrentOwner(null,foreignFlags);
                        SharedStateRuntime.enterParallelCall();
                        try{
                            for(int k=0;k<iters;k++){
                                // Exact FighterAI.getCarrierTarget double-read TOCTOU sequence:
                                boolean h1=(boolean)has.invoke(carrierFlags,carrierKey);
                                Object c1=get.invoke(carrierFlags,carrierKey);
                                check(h1==presentAtStart,"foreign CARRIER_FIGHTER_TARGET presence drifted in wave");
                                check(c1==(presentAtStart?targetA:null),"foreign CARRIER_FIGHTER_TARGET custom TOCTOU: h1="+h1+" c1="+c1);
                                boolean h2=(boolean)has.invoke(carrierFlags,maneuverKey);
                                Object c2=get.invoke(carrierFlags,maneuverKey);
                                check(h2==presentAtStart&&c2==(presentAtStart?targetB:null),"foreign MANEUVER_TARGET TOCTOU");
                            }
                        }finally{SharedStateRuntime.exitParallelCall();SharedStateRuntime.clearCurrentOwner();}
                        return null;
                    }));
                }
                for(var f:tasks)f.get(30,TimeUnit.SECONDS);
                SharedStateRuntime.endWave();
            }
        }finally{SharedStateRuntime.endWave();pool.shutdownNow();}
        System.out.println("PASS real ShipwideAIFlags per-wave snapshot isolation: 120 waves x 6 threads FighterAI.getCarrierTarget TOCTOU = 0 NPE");
    }
    private static void shipTargetSnapshotTest(){
        Object carrier=new Object(), fighter=new Object(), oldTarget=new Object(), newTarget=new Object();
        SharedStateRuntime.beginWave();
        try{
            SharedStateRuntime.setCurrentOwner(carrier,null);
            SharedStateRuntime.enterParallelCall();
            try{
                SharedStateRuntime.beforeShipTargetWrite(carrier,oldTarget);
                check(SharedStateRuntime.afterShipTargetRead(carrier,newTarget)==newTarget,"owner must see own live shipTarget");
                SharedStateRuntime.beforeShipTargetWrite(carrier,newTarget);
            }finally{SharedStateRuntime.exitParallelCall();SharedStateRuntime.clearCurrentOwner();}
            SharedStateRuntime.setCurrentOwner(fighter,null);
            SharedStateRuntime.enterParallelCall();
            try{
                check(SharedStateRuntime.afterShipTargetRead(carrier,newTarget)==oldTarget,"foreign reader must see pre-wave shipTarget");
                check(SharedStateRuntime.afterShipTargetRead(carrier,null)==oldTarget,"foreign reader must see pre-wave shipTarget even after null clear");
            }finally{SharedStateRuntime.exitParallelCall();SharedStateRuntime.clearCurrentOwner();}
        }finally{SharedStateRuntime.endWave();}
        System.out.println("PASS Ship.shipTarget lock-free per-wave snapshot isolation");
    }
    private static void activeModifiers(ClassLoader loader)throws Exception{
        Class<?> stat=loader.loadClass(STAT),bonus=loader.loadClass(BONUS);
        Object s=stat.getConstructor(float.class).newInstance(20f),b=bonus.getConstructor().newInstance();
        var put=stat.getMethod("modifyFlat",String.class,float.class);var del=stat.getMethod("unmodifyFlat",String.class);
        var putBonus=bonus.getMethod("modifyFlat",String.class,float.class);var delBonus=bonus.getMethod("unmodifyFlat",String.class);
        var readStat=stat.getMethod("getModifiedValue");var readBonus=bonus.getMethod("computeEffective",float.class);
        var pool=Executors.newFixedThreadPool(8);var ready=new CyclicBarrier(8);var futures=new ArrayList<Future<?>>();
        try{
            for(int i=0;i<8;i++){
                final String key="worker-"+i;futures.add(pool.submit(()->{
                    ready.await(5,TimeUnit.SECONDS);
                    for(int j=0;j<1000;j++){
                        del.invoke(s,key);delBonus.invoke(b,key);put.invoke(s,key,1f);putBonus.invoke(b,key,1f);
                        float value=(float)readStat.invoke(s),valueB=(float)readBonus.invoke(b,20f);
                        check(value>=20f&&value<=28f&&valueB>=20f&&valueB<=28f,"corrupt modifier recompute");
                    }
                    return null;
                }));
            }
            for(var future:futures)future.get(30,TimeUnit.SECONDS);
            check((float)readStat.invoke(s)==28f&&(float)readBonus.invoke(b,20f)==28f,"lost modifier entries");
        }finally{pool.shutdownNow();}
        System.out.println("PASS real MutableStat/StatBonus: 8 x 1000 concurrent modify/unmodify + recompute; final keys intact");
    }
    private static final ThreadLocal<CyclicBarrier> SCRATCH_BARRIER=new ThreadLocal<>();
    public static Object observeScratch(Object ship,Object target,float expected,boolean first)throws Exception{
        var overlap=SCRATCH_BARRIER.get();
        overlap.await(5,TimeUnit.SECONDS);
        check(SharedStateRuntime.getFirst()==expected&&SharedStateRuntime.getSecond()==expected+1,
            "actual transformed AI helper wrapper did not preserve per-actor scratch");
        overlap.await(5,TimeUnit.SECONDS);
        return ship;
    }

    private static void oo0oWrapper(byte[] transformed)throws Exception{
        String generated="io/combatturbo/agent/VanillaOo0oSpecimen";
        String fixtureArgs="(Ljava/lang/Object;Ljava/lang/Object;FZ";
        var c=new ClassNode();
        // Extract exactly the transformed RC8 scratch-writer wrapper. Replace the
        // delegated ship geometry computation by a barrier plus operand observer;
        // retain all original/transformed scratch writes, branches, and cleanup.
        new ClassReader(transformed).accept(c,ClassReader.SKIP_FRAMES|ClassReader.SKIP_DEBUG);
        var m=c.methods.stream().filter(x->x.name.equals(symbol("super","o00000"))&&x.desc.equals(
            "(Lcom/fs/starfarer/combat/entities/Ship;Lcom/fs/starfarer/combat/E/"+symbol("B","OoOO")+";FZFF)Lorg/lwjgl/util/vector/Vector2f;"))
            .findFirst().orElseThrow();
        var remapped=new LinkedHashSet<String>();
        int replaced=0;
        for(var i:m.instructions){
            if(i instanceof FieldInsnNode f&&f.owner.equals(c.name)&&f.desc.equals("F")){
                remapped.add(f.name);f.owner=generated;
            }
            if(i instanceof MethodInsnNode call&&call.owner.equals(c.name)&&call.name.equals(symbol("super","o00000"))){
                call.owner="io/combatturbo/agent/VanillaSharedStateTests";call.name="observeScratch";
                call.desc=fixtureArgs+")Ljava/lang/Object;";replaced++;
            }
        }
        check(remapped.size()==2&&replaced==1,"scratch writer changed shape");
        m.name="evaluate";m.desc=fixtureArgs+"FF)Ljava/lang/Object;";
        var cw=new ClassWriter(ClassWriter.COMPUTE_FRAMES|ClassWriter.COMPUTE_MAXS);
        cw.visit(V17,ACC_PUBLIC,generated,null,"java/lang/Object",null);
        for(String f:remapped)cw.visitField(ACC_PUBLIC|ACC_STATIC,f,"F",null,null).visitEnd();
        m.accept(cw);cw.visitEnd();
        var cls=java.lang.invoke.MethodHandles.lookup().defineHiddenClass(cw.toByteArray(),true).lookupClass();
        var invoke=cls.getMethod("evaluate",Object.class,Object.class,float.class,boolean.class,float.class,float.class);
        for(String f:remapped)cls.getField(f).setFloat(null,13f);
        var pool=Executors.newFixedThreadPool(8);
        var barrier=new CyclicBarrier(8);
        var tasks=new ArrayList<Future<?>>();
        try{
            for(int t=0;t<8;t++){
                final int id=t;
                tasks.add(pool.submit(()->{
                    SCRATCH_BARRIER.set(barrier);
                    try {
                        Object marker=new Object();
                        for(int r=0;r<250;r++){
                            float a=id*1024f+r;
                            SharedStateRuntime.enterParallelCall();
                            try {
                                check(invoke.invoke(null,marker,null,a,false,a,a+1)==marker,"wrapper return changed");
                                check(SharedStateRuntime.getFirst()==0&&SharedStateRuntime.getSecond()==0,"wrapper did not clear scratch");
                            }finally{SharedStateRuntime.exitParallelCall();}
                        }
                    }finally{SCRATCH_BARRIER.remove();}
                    return null;
                }));
            }
            for(var task:tasks)task.get(30,TimeUnit.SECONDS);
        }finally{pool.shutdownNow();}
        for(String f:remapped)check(cls.getField(f).getFloat(null)==13f,"legacy scratch changed under parallel wrapper");
        System.out.println("PASS actual transformed AI helper scratch writer specimen: 8 threads x 250, overlapping scopes and original static state untouched");
    }

    private static void profiler(ClassLoader loader,byte[] transformed)throws Exception{
        var cn=new ClassNode();new ClassReader(transformed).accept(cn,0);
        String start=null,end=null;
        for(var m:cn.methods)for(var insn:m.instructions)if(insn instanceof MethodInsnNode call&&call.owner.equals("java/util/List")){
            if(m.desc.equals("(Ljava/lang/String;)V")&&call.name.equals("add"))start=m.name;
            if(m.desc.equals("()V")&&call.name.equals("remove"))end=m.name;
        }
        check(start!=null&&end!=null,"Profiler method shape");
        var cls=loader.loadClass(PROF);
        var push=cls.getMethod(start,String.class);var pop=cls.getMethod(end);
        var stackField=cls.getDeclaredField(symbol("null","\u00f400000"));stackField.setAccessible(true);
        var stack=(List<?>)stackField.get(null);
        cls.getMethod(symbol("o00000","super"),boolean.class).invoke(null,true);
        push.invoke(null,"owner");
        check(stack.size()==1,"owner's profiler path no longer records");
        Object outer=stack.get(0);
        var pool=Executors.newFixedThreadPool(8);
        var barrier=new CyclicBarrier(8);
        var tasks=new ArrayList<Future<?>>();
        try{
            for(int t=0;t<8;t++){
                final int id=t;
                tasks.add(pool.submit(()->{
                    for(int r=0;r<250;r++){
                        SharedStateRuntime.enterParallelCall();
                        try{
                            check(SharedStateRuntime.getFirst()==0f&&SharedStateRuntime.getSecond()==0f
                                &&!SharedStateRuntime.getAttackFlag(),"previous call scratch leaked");
                            float a=id+r*.0625f, b=a+793f;
                            SharedStateRuntime.setFirst(a);SharedStateRuntime.setSecond(b);
                            SharedStateRuntime.setAttackFlag((id&1)==1);
                            barrier.await(5,TimeUnit.SECONDS);
                            push.invoke(null,"worker-"+id);
                            pop.invoke(null);
                            check(stack.size()==1&&stack.get(0)==outer,"worker touched owner Profiler stack");
                            check(SharedStateRuntime.getFirst()==a&&SharedStateRuntime.getSecond()==b
                                &&SharedStateRuntime.getAttackFlag()==((id&1)==1),"scratch crossed workers");
                        }finally{SharedStateRuntime.exitParallelCall();}
                        barrier.await(5,TimeUnit.SECONDS);
                    }
                    return null;
                }));
            }
            for(var task:tasks)task.get(30,TimeUnit.SECONDS);
        }finally{pool.shutdownNow();}
        pop.invoke(null);
        check(stack.isEmpty(),"owner profiler pop disappeared");
        System.out.println("PASS actual transformed game Profiler (clock stub) and scratch helper: 8 threads x 250 scoped calls");
    }

    private static void stats(ClassLoader loader,ClassLoader parent)throws Exception {
        Class<?> ms=loader.loadClass(STAT), sb=loader.loadClass(BONUS);
        var construct=ms.getConstructor(float.class);
        var bonusCtor=sb.getConstructor();
        var get=ms.getMethod("getModifiedValue");
        var compute=sb.getMethod("computeEffective",float.class);
        var s=construct.newInstance(87f);var b=bonusCtor.newInstance();
        var refS=parent.loadClass(STAT).getConstructor(float.class).newInstance(87f);
        var refB=parent.loadClass(BONUS).getConstructor().newInstance();
        final int rounds=500;
        var pool=Executors.newFixedThreadPool(8);
        var barrier=new CyclicBarrier(9);
        var msBits=new int[rounds];var sbBits=new int[rounds];
        var tasks=new ArrayList<Future<?>>();
        try{
            for(int t=0;t<8;t++)tasks.add(pool.submit(()->{
                for(int r=0;r<rounds;r++){
                    barrier.await(5,TimeUnit.SECONDS);
                    for(int j=0;j<16;j++){
                        check(Float.floatToRawIntBits((float)get.invoke(s))==msBits[r],"dirty MutableStat result at "+r);
                        check(Float.floatToRawIntBits((float)compute.invoke(b,87f))==sbBits[r],"dirty StatBonus result at "+r);
                    }
                    barrier.await(5,TimeUnit.SECONDS);
                }
                return null;
            }));
            for(int r=0;r<rounds;r++){
                for(Object item:List.of(s,b,refS,refB)){
                    Class<?> cls=item.getClass();
                    cls.getMethod("modifyFlat",String.class,float.class).invoke(item,"flat",r+.25f);
                    cls.getMethod("modifyPercent",String.class,float.class).invoke(item,"percent",r*.5f);
                    cls.getMethod("modifyMult",String.class,float.class).invoke(item,"mult",1+r*.0001f);
                }
                msBits[r]=Float.floatToRawIntBits((float)refS.getClass().getMethod("getModifiedValue").invoke(refS));
                sbBits[r]=Float.floatToRawIntBits((float)refB.getClass().getMethod("computeEffective",float.class).invoke(refB,87f));
                barrier.await(5,TimeUnit.SECONDS);barrier.await(5,TimeUnit.SECONDS);
            }
            for(var task:tasks)task.get(5,TimeUnit.SECONDS);
        }finally{pool.shutdownNow();}
        System.out.println("PASS actual transformed game MutableStat/StatBonus: 8 concurrent threads x 500 dirty generations x 16 reads, raw float bits equal to stock");
    }
}
