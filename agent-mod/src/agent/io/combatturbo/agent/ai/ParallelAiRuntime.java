package io.combatturbo.agent.ai;

import io.combatturbo.agent.TurboRuntime;
import io.combatturbo.agent.FighterAiReturningRaceGuardPatch;
import io.combatturbo.agent.FighterMissileSquadCachePatch;
import io.combatturbo.agent.FighterTargetLookup;
import io.combatturbo.agent.ListenerRangeFastpathPatch;
import io.combatturbo.agent.VersionProfile;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntConsumer;
import java.util.logging.Level;

/** Owner-thread staging and a strict A -> B -> C rendezvous. */
public final class ParallelAiRuntime {
    private ParallelAiRuntime() {}
    public static final int SAFE=0,WAVE1=1,WAVE2=2,MIN_FAST=8;
    @FunctionalInterface public interface Advance { void advance(Object actor,float dt) throws Throwable; }
    public static final class Batch implements AutoCloseable {
        private static final Object DISPATCHED=new Object(); // private marker in the spent ownFlags slot
        private final Thread owner=Thread.currentThread();
        private final int workers;
        private CombatWorkerPool pool;
        private final AtomicReference<Throwable> fault=new AtomicReference<>();
        private Object[] actors=new Object[64], ownShips=new Object[64], ownFlags=new Object[64];
        private float[] amounts=new float[64];
        private int[] a=new int[64], b=new int[64], c=new int[64];
        private final IntConsumer work=this::work;
        private Advance callback;
        private int[] wave;
        private int waveLane;
        private int size,na,heavy,nb,nc;
        private boolean active,running,tripped,closed,forceSerial;
        private Wave4IsolationRuntime.Frame isolation;
        private ShipWeaponSummaryRuntime.Snapshot summary;
        private java.util.function.BiPredicate<Object,Object> summaryPure;
        private boolean serialSummarySafe;
        private boolean productionAdmitted,testWorkerAdmission;
        public Batch(int workers) {
            if(workers<1||workers>32)throw new IllegalArgumentException("workers");
            this.workers=workers;
        }
        /** Test-only admission for direct Batch fixtures; production creation stays gated by Wave4Ai.certified. */
        void allowWorkersForTests(){testWorkerAdmission=true;}
        void setIsolationFrame(Wave4IsolationRuntime.Frame frame){checkOwner();isolation=frame;}
        void setSummary(ShipWeaponSummaryRuntime.Snapshot snapshot,java.util.function.BiPredicate<Object,Object> pure){
            checkOwner();summary=snapshot;summaryPure=pure;
        }
        /** R2-03: the serial window may activate #3A only when every reachable receiver is proven safe. */
        void setSerialSummarySafe(boolean value){checkOwner();serialSummarySafe=value;}
        /** Called only by ParallelAiRuntime.begin after Wave4Ai.certified(engine) returned true. */
        void admitCertifiedWorkers(){productionAdmitted=true;}
        void revokeWorkerAdmission(){productionAdmitted=false;}
        private void checkOwner(){
            if(owner!=Thread.currentThread()||running||closed)throw new IllegalStateException("AI batch scope");
        }
        public void begin(){checkOwner();clear();active=true;}
        public void add(int lane,Object actor,float dt){add(lane,actor,dt,null,null);}
        public void add(int lane,Object actor,float dt,Object ownShip,Object ownFlag){
            addWeighted(lane,actor,dt,ownShip,ownFlag,lane==WAVE1&&DualLaneGate.exact(actor,DualLaneGate.FIGHTER));
        }
        void addWeighted(int lane,Object actor,float dt,Object ownShip,Object ownFlag,boolean light){
            checkOwner();
            if(!active||lane<SAFE||lane>WAVE2||actor==null)throw new IllegalArgumentException("AI batch item");
            if(size==actors.length){
                int n=Math.multiplyExact(size,2);
                actors=Arrays.copyOf(actors,n);ownShips=Arrays.copyOf(ownShips,n);ownFlags=Arrays.copyOf(ownFlags,n);
                amounts=Arrays.copyOf(amounts,n);
                int old=a.length,lightCount=na-heavy;
                a=Arrays.copyOf(a,n);System.arraycopy(a,old-lightCount,a,n-lightCount,lightCount);b=Arrays.copyOf(b,n);c=Arrays.copyOf(c,n);
            }
            actors[size]=actor;ownShips[size]=ownShip;ownFlags[size]=ownFlag;amounts[size]=dt;
            switch(lane){case WAVE1 -> {if(light)a[a.length-1-(na-heavy)]=size;else a[heavy++]=size;na++;}case WAVE2 -> b[nb++]=size;default -> c[nc++]=size;}
            size++;
        }
        // Two stable buckets in one pre-sized int array. Serial fallback still uses actors[].
        int firstWaveIndex(int ordinal){return ordinal<heavy?a[ordinal]:a[a.length-1-(ordinal-heavy)];}
        private void work(int ordinal){
            if(fault.get()!=null)return;
            int i=waveLane==WAVE1?firstWaveIndex(ordinal):wave[ordinal];
            Wave4IsolationRuntime.bindWorker(isolation,i);
            WaveContext.enter(waveLane);
            SharedStateRuntime.setCurrentOwner(ownShips[i],ownFlags[i]);
            try { callback.advance(actors[i],amounts[i]); }
            catch(Wave4IsolationRuntime.FrozenRangeMissException miss) { Wave4IsolationRuntime.quarantineShip(ownShips[i]); Wave4IsolationRuntime.quarantineShip(miss.ship()); } catch(Throwable ex) { fault.compareAndSet(null,ex); }
            finally { SharedStateRuntime.clearCurrentOwner(); WaveContext.clear(); Wave4IsolationRuntime.unbindWorker(); Wave4IsolationRuntime.actorCompleted(isolation,i); ownShips[i]=null; ownFlags[i]=DISPATCHED; }
        }
        public boolean finish(Advance invoke) throws Throwable { return finish(invoke,null,null); }
        boolean finish(Advance invoke,Runnable publish,Runnable unpublish) throws Throwable {
            checkOwner();
            if(!active||invoke==null)throw new IllegalStateException("AI batch not staged");
            running=true;callback=invoke;
            Throwable primary=null;
            try {
                if(tripped||forceSerial||na+nb<MIN_FAST||!(testWorkerAdmission||productionAdmitted)){
                    try {
                        runSerial(invoke);
                        return !tripped;
                    } finally {
                        clearAux();
                    }
                }
                try {
                    if(pool==null)pool=new CombatWorkerPool(workers);
                } catch(RuntimeException|LinkageError unavailable) {
                    try {
                        trip(unavailable);
                        runSerial(invoke);
                        return false;
                    } finally {
                        clearAux();
                    }
                }
                boolean published=false,waveStarted=false;
                try {
                    if(isolation!=null)Wave4IsolationRuntime.beginBatch(isolation,size,ownShips);
                    if(publish!=null){publish.run();published=true;}
                    SharedStateRuntime.beginWave();waveStarted=true;
                    waveLane=WAVE1;
                    wave=a;if(!pool.run(na,work))throw new IllegalStateException("AI wave 1 pool unavailable");
                    if(fault.get()==null){
                        SharedStateRuntime.beginWave();
                        waveLane=WAVE2;
                        wave=b;if(!pool.run(nb,work))throw new IllegalStateException("AI wave 2 pool unavailable");
                    }
                } catch(RuntimeException|LinkageError unavailable) {
                    fault.compareAndSet(null,unavailable);
                } finally {
                    try {
                        try{if(waveStarted)SharedStateRuntime.endWave();}
                        finally{
                            if(published&&unpublish!=null)try{unpublish.run();}
                            catch(RuntimeException cleanup){
                                if(!fault.compareAndSet(null,cleanup)){
                                    Throwable first=fault.get();
                                    if(first!=null&&first!=cleanup)first.addSuppressed(cleanup);
                                }
                            }
                            else if(published&&unpublish==null)cleanupParallelViews();
                            else if(!published&&isolation!=null)Wave4IsolationRuntime.endWave();
                        }
                    } finally {
                        clearAux();
                    }
                }
                Throwable ex=fault.getAndSet(null);
                if(ex!=null){trip(ex);pool.close();pool=null;}
                // SAFE and deferred work run after the wave views (summary, frozen ranges, flags) were invalidated.
                if(ex!=null){
                    if(isolation!=null){
                        // Phase machine: PENDING reruns full AI; AI_DISPATCHED_NO_SYS replays only the deferred system script.
                        for(int i=0;i<size;i++){
                            byte phase=isolation.phase(i);
                            if(phase==Wave4IsolationRuntime.Frame.PENDING)invoke.advance(actors[i],amounts[i]);
                            else if(phase==Wave4IsolationRuntime.Frame.AI_DISPATCHED_NO_SYS)Wave4IsolationRuntime.executeDeferred(isolation,i);
                        }
                    }else{
                        for(int i=0;i<size;i++)if(ownFlags[i]!=DISPATCHED)invoke.advance(actors[i],amounts[i]);
                    }
                }
                else {
                    for(int k=0;k<nc;k++){int i=c[k];invoke.advance(actors[i],amounts[i]);}
                    if(isolation!=null)Wave4IsolationRuntime.runDeferredInOrder(isolation,size);
                }
                return ex==null;
            } catch(Throwable t) {
                primary=t;throw t;
            } finally {
                callback=null;wave=null;waveLane=0;running=false;productionAdmitted=false;
                Throwable cleanup=null;
                try{ clear(); }catch(Throwable c){ cleanup=c; }
                try{ Wave4IsolationRuntime.clearAll(); }catch(Throwable c){ cleanup=merge(cleanup,c); }
                try{ ShipWeaponSummaryRuntime.clearActive(); }catch(Throwable c){ cleanup=merge(cleanup,c); }
                if(cleanup!=null){
                    if(primary!=null)primary.addSuppressed(cleanup);
                    else throw cleanup;
                }
            }
        }
        private static void cleanupParallelViews(){
            try{ ShipWeaponSummaryRuntime.clearActive(); }
            finally{ Wave4IsolationRuntime.endWave(); }
        }
        private static Throwable merge(Throwable first,Throwable next){
            if(first==null)return next;
            if(first!=next)first.addSuppressed(next);
            return first;
        }
        // Serial window: activate #3A here only; clear before any non-pure AI/system-script ship
        // and unconditionally in finally at the end of the serial AI loop.
        private void runSerial(Advance invoke) throws Throwable {
            boolean summaryOn=false;
            try{
                // R2-03: the serial window never activates the frozen range view, so a #3A
                // summary is only usable when prepare() proved that every reachable receiver is
                // an exact stock Ship with no non-stock range listener (serialSummarySafe).
                if(summary!=null&&serialSummarySafe){ ShipWeaponSummaryRuntime.activate(summary);summaryOn=true; }
                for(int i=0;i<size;i++){
                    if(summaryOn){
                        boolean pure=false;
                        try{ pure=summaryPure!=null&&summaryPure.test(actors[i],ownShips[i]); }
                        catch(RuntimeException|LinkageError bad){ pure=false; }
                        if(!pure){ ShipWeaponSummaryRuntime.clearActive();summaryOn=false; }
                    }
                    invoke.advance(actors[i],amounts[i]);
                }
            } finally { ShipWeaponSummaryRuntime.clearActive(); }
        }
        private void trip(Throwable ex){tripped=true;logFailure(ex);}
        public boolean tripped(){return tripped;}
        public void clear(){
            checkOwner();
            Arrays.fill(actors,0,size,null);Arrays.fill(ownShips,0,size,null);Arrays.fill(ownFlags,0,size,null);
            size=na=heavy=nb=nc=0;fault.set(null);active=false;forceSerial=false;
            summary=null;summaryPure=null;serialSummarySafe=false;
            Wave4IsolationRuntime.clearFrame(isolation);isolation=null;
        }
        @Override public void close(){
            checkOwner();clear();closed=true;if(pool!=null)pool.close();
        }
    }
    private static void clearAux(){
        ThreatShipSnapshot.unpublish();
        MissileCandidateRegistry.unpublish();
        FighterTargetLookup.clearLastCache();
    }
    static void logFailure(Throwable ex){
        int n=TRIPPED_COUNT.incrementAndGet();
        System.setProperty("io.combatturbo.ai.trippedCount",Integer.toString(n));
        String detail=ex.getClass().getSimpleName()+(ex.getMessage()==null?"":": "+ex.getMessage());
        System.setProperty("io.combatturbo.ai.lastTrip",detail);
        StringWriter stack=new StringWriter();ex.printStackTrace(new PrintWriter(stack));
        TurboRuntime.log(Level.WARNING,"AI parallel execution disabled for battle: "+stack);
    }
    private static volatile boolean livePaused=false;
    private static final java.util.concurrent.atomic.AtomicInteger TRIPPED_COUNT=new java.util.concurrent.atomic.AtomicInteger();
    public static boolean isLivePaused(){return livePaused;}
    public static void setLivePaused(boolean paused){
        livePaused=paused;
        System.setProperty("io.combatturbo.ai.paused",Boolean.toString(paused));
        TurboRuntime.log(Level.INFO,"AI parallel live pause set to "+paused);
    }
    public static int trippedCount(){return TRIPPED_COUNT.get();}
    // Opt-in process diagnostics. Count successful real dispatches only, never Batch fixtures,
    // never the helping owner, and never a call that threw before returning.
    static final boolean SHADOW=Boolean.getBoolean("combatturbo.ai.shadow");
    static final boolean MEASURE=Boolean.getBoolean("combatturbo.ai.telemetry");
    private static final class Hits {
        static final java.util.concurrent.atomic.LongAdder BASIC=new java.util.concurrent.atomic.LongAdder();
        static final java.util.concurrent.atomic.LongAdder FIGHTER=new java.util.concurrent.atomic.LongAdder();
        static final java.util.concurrent.atomic.LongAdder FRAMES=new java.util.concurrent.atomic.LongAdder();
        static final java.util.concurrent.atomic.LongAdder SAFE_ITEMS=new java.util.concurrent.atomic.LongAdder();
        static final java.util.concurrent.atomic.LongAdder FAST_ITEMS=new java.util.concurrent.atomic.LongAdder();
        static final class Count {
            final java.util.concurrent.atomic.LongAdder total=new java.util.concurrent.atomic.LongAdder();
            final java.util.Set<String> samples=java.util.concurrent.ConcurrentHashMap.newKeySet();
            void sample(Object o){
                if(o==null)return;
                String name=(o instanceof Class<?> k?k:o.getClass()).getName();
                if(samples.contains(name)||samples.size()>=16)return;
                synchronized(samples){if(samples.size()<16)samples.add(name);}
            }
        }
        static final java.util.concurrent.ConcurrentHashMap<String,Count> reasons=new java.util.concurrent.ConcurrentHashMap<>();
        static void reason(String key,Object sample,long n){
            if(n<=0)return;
            Count c=reasons.computeIfAbsent(key,k->new Count());c.total.add(n);c.sample(sample);
        }
        static String summary(){
            var counts=new java.util.TreeMap<String,Long>();
            var samples=new java.util.TreeMap<String,java.util.Set<String>>();
            reasons.forEach((k,c)->{long n=c.total.sum();if(n>0){counts.put(k,n);if(!c.samples.isEmpty())samples.put(k,new java.util.TreeSet<>(c.samples));}});
            return " safeReasons="+counts+" safeSamples="+samples;
        }
        static {
            if(MEASURE){
                Runtime.getRuntime().addShutdownHook(new Thread(() -> TurboRuntime.log(Level.INFO,
                    "AI parallel telemetry: frames="+FRAMES.sum()+" fast="+FAST_ITEMS.sum()+" safe="+SAFE_ITEMS.sum()
                    +" basicWorkerHits="+BASIC.sum()+" fighterWorkerHits="+FIGHTER.sum()
                    +" fighterTargetLookup={"+FighterTargetLookup.statsLine()+"}"
                    +" missileCandidateCache={"+MissileCandidateRuntime.statsLine()+"}"
                    +" wave4Isolation={"+Wave4IsolationRuntime.statsLine()+"}"
                    +" weaponSummary={"+ShipWeaponSummaryRuntime.statsLine()+"}"
                    +" breakout4Render={"+io.combatturbo.agent.render.Breakout4Render.statsLine()+"}"+summary()), "combat-turbo-ai-telemetry"));
            }
        }
    }
    public static long basicWorkerHits(){return MEASURE?Hits.BASIC.sum():0;}
    public static long fighterWorkerHits(){return MEASURE?Hits.FIGHTER.sum():0;}
    private static final ThreadLocal<Live> LIVE=new ThreadLocal<>();
    private static final ClassValue<java.lang.invoke.MethodHandle> ADVANCE=new ClassValue<>() {
        @Override protected java.lang.invoke.MethodHandle computeValue(Class<?> engine){
            try {
                Class<?> ai=Class.forName(DualLaneGate.C+"ai.AI",false,engine.getClassLoader());
                return java.lang.invoke.MethodHandles.publicLookup().findVirtual(ai,"advance",
                    java.lang.invoke.MethodType.methodType(void.class,float.class))
                    .asType(java.lang.invoke.MethodType.methodType(void.class,Object.class,float.class));
            } catch(ReflectiveOperationException ex){throw new IllegalStateException(ex);}
        }
    };
    private static final ClassValue<java.lang.invoke.MethodHandle> GET_FLAGS=new ClassValue<>() {
        @Override protected java.lang.invoke.MethodHandle computeValue(Class<?> aiType){
            try {
                Class<?> plugin=Class.forName("com.fs.starfarer.api.combat.ShipAIPlugin",false,aiType.getClassLoader());
                if(!plugin.isAssignableFrom(aiType))return null;
                Class<?> flags=Class.forName("com.fs.starfarer.api.combat.ShipwideAIFlags",false,aiType.getClassLoader());
                return java.lang.invoke.MethodHandles.publicLookup().findVirtual(plugin,"getAIFlags",
                    java.lang.invoke.MethodType.methodType(flags))
                    .asType(java.lang.invoke.MethodType.methodType(Object.class,Object.class));
            } catch(ReflectiveOperationException ex){return null;}
        }
    };
    private static Object ownFlagsOf(Object ai){
        if(ai==null)return null;
        java.lang.invoke.MethodHandle mh=GET_FLAGS.get(ai.getClass());
        if(mh==null)return null;
        try{return mh.invokeExact(ai);}catch(Throwable ignored){return null;}
    }
    private static final ClassValue<java.lang.invoke.MethodHandle> SHIPS_LIST=new ClassValue<>() {
        @Override protected java.lang.invoke.MethodHandle computeValue(Class<?> engineType) {
            try {
                java.lang.reflect.Method m=engineType.getMethod("getShips");
                if(!java.util.List.class.isAssignableFrom(m.getReturnType()))return null;
                return java.lang.invoke.MethodHandles.publicLookup().unreflect(m)
                    .asType(java.lang.invoke.MethodType.methodType(Object.class,Object.class));
            } catch (ReflectiveOperationException|RuntimeException|LinkageError ex) { return null; }
        }
    };
    private static final ClassValue<java.lang.invoke.MethodHandle> SHIP_AIFLAGS=new ClassValue<>() {
        @Override protected java.lang.invoke.MethodHandle computeValue(Class<?> shipType) {
            try {
                java.lang.reflect.Method m=shipType.getMethod("getAIFlags");
                return java.lang.invoke.MethodHandles.publicLookup().unreflect(m)
                    .asType(java.lang.invoke.MethodType.methodType(Object.class,Object.class));
            } catch (ReflectiveOperationException|RuntimeException|LinkageError ex) { return null; }
        }
    };
    private static final ClassValue<java.lang.invoke.MethodHandle> IS_FIGHTER=new ClassValue<>() {
        @Override protected java.lang.invoke.MethodHandle computeValue(Class<?> shipType) {
            try {
                java.lang.reflect.Method m=shipType.getMethod("isFighter");
                if(m.getReturnType()!=boolean.class)return null;
                return java.lang.invoke.MethodHandles.publicLookup().unreflect(m)
                    .asType(java.lang.invoke.MethodType.methodType(boolean.class,Object.class));
            } catch (ReflectiveOperationException|RuntimeException|LinkageError ex) { return null; }
        }
    };
    private static final class FlagSnapshot {
        final Class<?> flagsClass;
        final java.lang.reflect.Constructor<?> ctor;
        final java.lang.reflect.Field mapField;
        final java.lang.reflect.Constructor<?> dataCtor;
        final java.lang.reflect.Field elapsed,durationOverride,custom;
        FlagSnapshot(Class<?> flagsClass)throws ReflectiveOperationException {
            this.flagsClass=flagsClass;
            this.ctor=flagsClass.getConstructor();
            this.mapField=flagsClass.getDeclaredField("flags");this.mapField.setAccessible(true);
            Class<?> data=Class.forName(flagsClass.getName()+"$FlagData",false,flagsClass.getClassLoader());
            java.lang.reflect.Field flagField=data.getDeclaredField("flag");
            java.lang.reflect.Constructor<?> found=null;
            for(java.lang.reflect.Constructor<?> c:data.getDeclaredConstructors()){
                Class<?>[] p=c.getParameterTypes();
                if(p.length==2&&p[0]==flagsClass&&p[1]==flagField.getType()){found=c;break;}
            }
            if(found==null)throw new NoSuchMethodException(flagsClass.getName()+"$FlagData");
            found.setAccessible(true);this.dataCtor=found;
            this.elapsed=data.getDeclaredField("elapsed");this.elapsed.setAccessible(true);
            this.durationOverride=data.getDeclaredField("durationOverride");this.durationOverride.setAccessible(true);
            this.custom=data.getDeclaredField("custom");this.custom.setAccessible(true);
        }
        Object copy(Object src)throws ReflectiveOperationException {
            if(src.getClass()!=flagsClass)throw new IllegalStateException("unexpected ShipwideAIFlags class");
            Object out=ctor.newInstance();
            Object srcRaw=mapField.get(src),dstRaw=mapField.get(out);
            if(!(srcRaw instanceof java.util.Map<?,?>)||!(dstRaw instanceof java.util.Map<?,?>))
                throw new IllegalStateException("ShipwideAIFlags.flags shape");
            java.util.Map<?,?> srcMap=(java.util.Map<?,?>)srcRaw;
            @SuppressWarnings("unchecked") java.util.Map<Object,Object> dstMap=(java.util.Map<Object,Object>)dstRaw;
            for(java.util.Map.Entry<?,?> entry:srcMap.entrySet()){
                Object key=entry.getKey(),value=entry.getValue();
                if(key==null||value==null)throw new IllegalStateException("ShipwideAIFlags entry shape");
                Object copied=dataCtor.newInstance(out,key);
                elapsed.setFloat(copied,elapsed.getFloat(value));
                durationOverride.setFloat(copied,durationOverride.getFloat(value));
                custom.set(copied,custom.get(value));
                dstMap.put(key,copied);
            }
            return out;
        }
    }
    private static final ClassValue<Object> FLAG_COPY=new ClassValue<>() {
        @Override protected Object computeValue(Class<?> flagsClass) {
            try { return new FlagSnapshot(flagsClass); }
            catch (Throwable ex) { return ex; }
        }
    };
    private static Object snapshotAiFlags(Object raw,ClassLoader loader)throws ReflectiveOperationException {
        if(raw==null)return Wave4IsolationRuntime.NULL_FLAGS_SENTINEL;
        Class<?> flagsClass;
        try { flagsClass=Class.forName("com.fs.starfarer.api.combat.ShipwideAIFlags",false,loader); }
        catch (LinkageError|ClassNotFoundException ex) { throw new IllegalStateException("ShipwideAIFlags unavailable",ex); }
        if(raw.getClass()!=flagsClass)throw new IllegalStateException("unexpected ShipwideAIFlags class");
        Object cached=FLAG_COPY.get(flagsClass);
        if(cached instanceof FlagSnapshot snap)return snap.copy(raw);
        if(cached instanceof RuntimeException re)throw re;
        if(cached instanceof Error err)throw err;
        if(cached instanceof Exception ex)throw new IllegalStateException("ShipwideAIFlags shape unavailable",ex);
        throw new IllegalStateException("ShipwideAIFlags snapshot unavailable");
    }
    static final class WingVerdict {
        final Object rawLeader;
        final boolean shapeOk,carrierOk,leaderMatches,rawLeaderReturning,returningEmpty;
        WingVerdict(Object rawLeader,boolean shapeOk,boolean carrierOk,boolean leaderMatches,boolean rawLeaderReturning,boolean returningEmpty){
            this.rawLeader=rawLeader;this.shapeOk=shapeOk;this.carrierOk=carrierOk;this.leaderMatches=leaderMatches;
            this.rawLeaderReturning=rawLeaderReturning;this.returningEmpty=returningEmpty;
        }
    }
    private static final WingVerdict BAD_WING=new WingVerdict(null,false,false,false,false,false);
    private static final class Live {
        java.lang.ref.WeakReference<Object> battle;
        final Batch batch=new Batch(CombatWorkerPool.configuredWorkers());
        final java.util.IdentityHashMap<Object,Object> fastAI=new java.util.IdentityHashMap<>();
        final java.util.IdentityHashMap<Object,Object> pureActors=new java.util.IdentityHashMap<>();
        final java.util.IdentityHashMap<Object,Integer> lanes=new java.util.IdentityHashMap<>();
        final java.util.IdentityHashMap<Object,Boolean> badWings=new java.util.IdentityHashMap<>(), seen=new java.util.IdentityHashMap<>();
        final java.util.IdentityHashMap<Object,WingVerdict> wingVerdicts=new java.util.IdentityHashMap<>();
        final DualLaneGate.Why why=MEASURE?new DualLaneGate.Why():null;
        final DualLaneGate.ForeignFlags foreign=new DualLaneGate.ForeignFlags();
        Object[] entities=new Object[64],shipWings=new Object[64],shipAis=new Object[64];
        Object playerShip,shuttleShip;
        java.lang.invoke.MethodHandle handle;
        ClassLoader threatLoader;
        Object phaseToken;
        ShipWeaponSummaryRuntime.Snapshot summary;
        boolean serialSummarySafe;
        final Runnable unpublish=this::unpublish;
        final Runnable publish=this::publish;
        void publish(){
            if(threatLoader!=null){
                ThreatShipSnapshot.nextEpoch();
                ThreatShipSnapshot.publish(threatLoader);
            }
            phaseToken=io.combatturbo.agent.FastGridState.publishReadOnlyAiPhaseToken();
            if(summary!=null&&(isolation!=null||serialSummarySafe))ShipWeaponSummaryRuntime.activate(summary);
        }
        void unpublish(){
            try{
                try{ShipWeaponSummaryRuntime.clearActive();}
                finally{Wave4IsolationRuntime.endWave();}
            }finally{
                try{if(phaseToken!=null)io.combatturbo.agent.FastGridState.endReadOnlyAiPhase(phaseToken);}
                catch(IllegalStateException stale){ /* already closed or superseded; never close a foreign phase */ }
                finally{phaseToken=null;}
            }
        }
        ShadowDiag.Frame shadow;
        int depth,count;
        boolean staged,pendingClose;
        Wave4IsolationRuntime.Frame isolation;
        final Advance invoke=this::advance;
        void advance(Object ai,float dt)throws Throwable{
            if(!CombatWorkerPool.inParallelTask()){handle.invokeExact(ai,dt);return;}
            SharedStateRuntime.enterParallelCall();
            try{
                handle.invokeExact(ai,dt);
                if(MEASURE&&CombatWorkerPool.isWorkerThread()){
                    if(DualLaneGate.exact(ai,DualLaneGate.BASIC))Hits.BASIC.increment();
                    else if(DualLaneGate.exact(ai,DualLaneGate.FIGHTER))Hits.FIGHTER.increment();
                }
            }
            finally{SharedStateRuntime.exitParallelCall();}
        }
        void clear(){
            if(phaseToken!=null)try{io.combatturbo.agent.FastGridState.endReadOnlyAiPhase(phaseToken);}
            catch(IllegalStateException stale){ /* already closed or superseded; never close a foreign phase */ }
            finally{phaseToken=null;}
            staged=false;if(MEASURE)why.clear();foreign.clear();fastAI.clear();lanes.clear();badWings.clear();wingVerdicts.clear();seen.clear();
            pureActors.clear();
            Arrays.fill(entities,0,count,null);Arrays.fill(shipWings,0,count,null);Arrays.fill(shipAis,0,count,null);count=0;handle=null;threatLoader=null;playerShip=null;shuttleShip=null;summary=null;batch.clear();
            serialSummarySafe=false;
            batch.revokeWorkerAdmission();
            isolation=null;
            ShipWeaponSummaryRuntime.clearActive();
            Wave4IsolationRuntime.clearAll();
            clearAux();
        }
        boolean pureForSummary(Object actor,Object ship){
            return actor!=null&&ship!=null&&pureActors.get(ship)==actor;
        }
        /**
         * R2-04 admission: the 17 wave-4 prerequisite patches (including
         * wave4-ai-guard-ship-target, the id carrying the transformed Ship.getAIFlags entry) must
         * be APPLIED before prepare() may run any speculative main-thread prewarm, foreign
         * getAIFlags()/isFighter() probe, range helper or summary build.
         */
        static boolean wave4PrerequisitesApplied(){
            for(String id:TurboRuntime.WAVE4_REQUIRED_IDS){
                TurboRuntime.Entry e=TurboRuntime.entry(id);
                if(e==null||e.state()!=TurboRuntime.State.APPLIED)return false;
            }
            TurboRuntime.Entry shipTarget=TurboRuntime.entry("wave4-ai-guard-ship-target");
            return shipTarget!=null&&shipTarget.state()==TurboRuntime.State.APPLIED;
        }
        /**
         * R2-03 serial closure: a serial window never activates the frozen range view, so #3A may
         * be active there only when every reachable receiver is an exact stock Ship and no
         * receiver carries a non-stock range listener (or an unreadable listener shape). Such a
         * receiver lets a stock actor's cross-ship read enter an external callback while the
         * summary would still describe the pre-callback epoch.
         */
        static boolean serialSummaryReadersSafe(java.util.List<?> receivers){
            if(receivers==null)return false;
            for(Object ship:receivers){
                if(ship==null)continue;
                if(!DualLaneGate.exact(ship,DualLaneGate.SHIP))return false;
                try{
                    Object lm=DualLaneGate.get(ship,"listenerManager");
                    if(lm==null)continue; // no listener manager: no listener callback is reachable
                    DualLaneGate.ListenerScan scan=DualLaneGate.scanListeners(ship,lm);
                    if((scan.kinds&(DualLaneGate.LISTEN_RANGE|DualLaneGate.LISTEN_UNSAFE))!=0)return false;
                }catch(ReflectiveOperationException|RuntimeException|LinkageError unreadable){
                    return false;
                }
            }
            return true;
        }
        WingVerdict wingVerdict(Object wing){
            WingVerdict cached=wingVerdicts.get(wing);
            if(cached!=null)return cached;
            WingVerdict verdict;
            try{
                Object rawLeader=DualLaneGate.leader(wing);
                Object leaderAI=rawLeader==null?null:fastAI.get(rawLeader);
                boolean shapeOk=DualLaneGate.cleanWingShape(wing);
                if(shapeOk){
                    for(Object member:DualLaneGate.wingMembers(wing)){
                        boolean stagedMember=seen.containsKey(member);
                        Object ai=stagedMember?fastAI.get(member):DualLaneGate.get(member,"ai");
                        boolean memberOk=stagedMember
                            ? DualLaneGate.exact(ai,DualLaneGate.FIGHTER)&&DualLaneGate.wing(ai,member)==wing
                            : DualLaneGate.get(member,"wing")==wing&&(ai==null||
                                (DualLaneGate.exact(ai,DualLaneGate.FIGHTER)&&DualLaneGate.get(ai,"ship")==member
                                    &&DualLaneGate.wing(ai,member)==wing));
                        if(!memberOk){shapeOk=false;break;}
                    }
                }
                boolean carrierOk=DualLaneGate.carrierOrStandaloneOk(wing,rawLeader);
                boolean leaderMatches=rawLeader!=null&&DualLaneGate.exact(leaderAI,DualLaneGate.FIGHTER)
                    &&DualLaneGate.wing(leaderAI,rawLeader)==wing;
                boolean rawLeaderReturning=DualLaneGate.isReturning(wing,rawLeader);
                boolean returningEmpty=DualLaneGate.returningEmpty(wing);
                verdict=new WingVerdict(rawLeader,shapeOk,carrierOk,leaderMatches,rawLeaderReturning,returningEmpty);
            }catch(ReflectiveOperationException|RuntimeException|LinkageError unknownWing){
                verdict=BAD_WING;
            }
            wingVerdicts.put(wing,verdict);
            return verdict;
        }
        boolean prepare(Object engine,Object grid,Object input,Object player,Object shuttle)throws ReflectiveOperationException {
            Wave4IsolationRuntime.refreshConfiguration();
            boolean isolate=Wave4IsolationRuntime.enabled();
            boolean summaryEnabled=ShipWeaponSummaryRuntime.isEnabled();
            if(isolate)Wave4IsolationRuntime.beginStaging();
            if(grid==null||DualLaneGate.paused(engine)||!(input instanceof java.util.List<?> list)||!DualLaneGate.knownList(list))return false;
            ClassLoader engineLoader=engine.getClass().getClassLoader();
            // R2-04: every admission prerequisite is decided before any main-thread speculative
            // getter/helper callback. Missing prerequisites fall back to the original serial loop.
            if(isolate&&!wave4PrerequisitesApplied()){
                Wave4IsolationRuntime.abortStaging();
                if(MEASURE)Hits.reason("wave4_required_prerequisite_missing",null,1);
                return false;
            }
            if(isolate&&Wave4IsolationRuntime.systemAiDeferralActive()){
                VersionProfile vp=VersionProfile.current();
                if(vp==VersionProfile.UNKNOWN||!Wave4IsolationRuntime.ensureSystemAiConfigured(engineLoader,vp)){
                    if(MEASURE)Hits.reason("wave4_systemai_configure_failed",null,1);
                    Wave4IsolationRuntime.abortStaging();
                    return false;
                }
            }
            boolean returningGuardApplied=FighterAiReturningRaceGuardPatch.isApplied(engineLoader);
            int n=list.size();
            if(entities.length<n){entities=new Object[n];shipWings=new Object[n];shipAis=new Object[n];}
            count=n;playerShip=player;shuttleShip=shuttle;
            java.util.ArrayList<Object> receivers=null;
            java.util.IdentityHashMap<Object,Boolean> receiverSeen=null;
            // R2-04: classify every reachable receiver before lane sizing or speculative reads.
            // Isolate mode requires a readable exact-Ship list; the pure #3A mode may skip the
            // summary (and its receiver list) when the engine does not expose one.
            if(isolate||summaryEnabled){
                try{
                    java.lang.invoke.MethodHandle mh=SHIPS_LIST.get(engine.getClass());
                    Object rawShips=mh==null?null:(Object)mh.invokeExact(engine);
                    if(!(rawShips instanceof java.util.List<?> all)){
                        if(isolate&&n>0)throw new IllegalStateException("wave4 live ship list unavailable");
                    }else if(all.isEmpty()&&isolate&&n>0){
                        throw new IllegalStateException("wave4 live ship list unavailable");
                    }else{
                        receivers=new java.util.ArrayList<>(all.size());
                        receiverSeen=new java.util.IdentityHashMap<>();
                        for(Object ship:all){
                            if(ship==null)continue;
                            if(isolate&&!DualLaneGate.exact(ship,DualLaneGate.SHIP)){
                                Wave4IsolationRuntime.abortStaging();
                                if(MEASURE)Hits.reason("wave4_nonVanillaShipSubclass",ship,1);
                                return false;
                            }
                            if(receiverSeen.put(ship,Boolean.TRUE)==null)receivers.add(ship);
                        }
                    }
                }catch(Throwable failure){
                    if(isolate){
                        Wave4IsolationRuntime.abortStaging();
                        if(MEASURE)Hits.reason("wave4_ship_list_unavailable",failure,1);
                        return false;
                    }
                    receivers=null;receiverSeen=null;
                }
            }
            for(int i=0;i<count;i++){
                Object e=entities[i]=list.get(i);
                if(e==null||seen.put(e,Boolean.TRUE)!=null)return false;
                if(isolate&&!DualLaneGate.exact(e,DualLaneGate.SHIP)&&DualLaneGate.subclassShip(e)){
                    Wave4IsolationRuntime.abortStaging();
                    if(MEASURE)Hits.reason("wave4_nonVanillaShipSubclass",e,1);
                    return false;
                }
                if(!DualLaneGate.exact(e,DualLaneGate.SHIP)&&DualLaneGate.subclassShip(e)){
                    Object wing=DualLaneGate.tryWing(e);
                    if(wing!=null)badWings.put(wing,Boolean.TRUE);
                    if(receiverSeen!=null&&receiverSeen.put(e,Boolean.TRUE)==null)receivers.add(e);
                }
                if(DualLaneGate.exact(e,DualLaneGate.SHIP)){
                    // Capture only reviewed raw stock fields. Never dispatch based on a stale AI: queue rechecks identity.
                    shipWings[i]=DualLaneGate.get(e,"wing");shipAis[i]=DualLaneGate.get(e,"ai");
                    if(receiverSeen!=null&&receiverSeen.put(e,Boolean.TRUE)==null)receivers.add(e);
                }
                try{foreign.observe(e,shipAis[i]);}catch(ReflectiveOperationException|RuntimeException|LinkageError unknownShape){foreign.unknown(e);}
            }
            if(receivers!=null){
                java.util.IdentityHashMap<Object,Boolean> observed=new java.util.IdentityHashMap<>();
                for(int i=0;i<count;i++)if(entities[i]!=null)observed.put(entities[i],Boolean.TRUE);
                for(Object ship:receivers){
                    if(observed.put(ship,Boolean.TRUE)==null){
                        try{foreign.observe(ship,DualLaneGate.get(ship,"ai"));}
                        catch(ReflectiveOperationException|RuntimeException|LinkageError unknownShape){foreign.unknown(ship);}
                    }
                }
            }
            if(isolate&&Wave4IsolationRuntime.hasUnsafeReceiver()){
                Wave4IsolationRuntime.abortStaging();
                if(MEASURE)Hits.reason("wave4_unsafeReceiver",null,receivers==null?0:receivers.size());
                return false;
            }
            // R2-04: the per-loader six CombatListenerUtil helpers are an admission prerequisite
            // for a non-empty freeze; decide it before prewarm/flags/freeze callbacks.
            java.util.ArrayList<Object> freeze=null;
            if(isolate){
                freeze=new java.util.ArrayList<>();
                if(receivers!=null)for(Object ship:receivers)if(Wave4IsolationRuntime.willFreezeRange(ship))freeze.add(ship);
                if(!freeze.isEmpty()&&!ListenerRangeFastpathPatch.isApplied(engineLoader)){
                    Wave4IsolationRuntime.abortStaging();
                    if(MEASURE)Hits.reason("wave4_listener_fastpath_unavailable",null,freeze.size());
                    return false;
                }
            }
            for(int i=0;i<count;i++){
                Object e=entities[i];
                if(!DualLaneGate.exact(e,DualLaneGate.SHIP)){
                    if(MEASURE)Hits.reason(DualLaneGate.subclassShip(e)?"notShip_subclass":"notShip_other",e,1);
                    continue;
                }
                if(isolate&&Wave4IsolationRuntime.isShipQuarantined(e)){if(MEASURE)Hits.reason("wave4_quarantined_ship",e,1);if(shipWings[i]!=null)badWings.put(shipWings[i],Boolean.TRUE);continue;} Object wing=null,ai=null;boolean fighter=false;
                try{
                    wing=shipWings[i];ai=shipAis[i];
                    // Preserve the original short circuit when telemetry is off: do not
                    // classify or look up a field just to explain a rejection.
                    if(!MEASURE){
                        if((wing==null||DualLaneGate.exact(ai,DualLaneGate.FIGHTER))&&DualLaneGate.vanillaTime(e)){
                            boolean saved=DualLaneGate.actorSaved(e,ai,player,shuttle,null,ai,wing);
                            if(saved&&DualLaneGate.vanillaSystemAI(ai==null?null:DualLaneGate.get(ai,"systemAI"),e))
                                pureActors.put(e,ai);
                            if(saved&&foreign.permits(e,ai)){
                                fastAI.put(e,ai);continue;
                            }
                        }
                    }else{
                    fighter=DualLaneGate.exact(ai,DualLaneGate.FIGHTER);
                    if(ai==null){Hits.reason("no_ai",null,1);}
                    else if(!fighter&&!DualLaneGate.exact(ai,DualLaneGate.BASIC)){
                        if(MEASURE)Hits.reason("mod_ai",ai,1);
                    }else if(wing!=null&&!fighter){
                        if(MEASURE)Hits.reason("basic_wing",wing,1);
                    }else if(!DualLaneGate.vanillaTime(e)){
                        if(MEASURE)Hits.reason(fighter?"fighter_vanillaTime":"basic_vanillaTime",null,1);
                    }else if(!DualLaneGate.actorSaved(e,ai,player,shuttle,why,ai,wing)){
                        if(MEASURE){Hits.reason(fighter?"fighter_actor":why.reason,why.sample,1);why.clear();}
                    }else{
                        if(DualLaneGate.vanillaSystemAI(DualLaneGate.get(ai,"systemAI"),e))pureActors.put(e,ai);
                        if(!foreign.permits(e,ai,why)){
                            if(MEASURE){Hits.reason(fighter?"fighter_foreign":why.reason,why.sample,1);why.clear();}
                        }else{fastAI.put(e,ai);continue;}
                    }
                    }
                }catch(ReflectiveOperationException|RuntimeException|LinkageError unknownShape){
                    if(MEASURE){Hits.reason(fighter?"fighter_exception":"basic_exception",unknownShape,1);why.clear();}
                }
                if(wing!=null)badWings.put(wing,Boolean.TRUE);
            }
            // R2-04: size the parallel queue before any speculative main-thread call. Basic
            // lanes are final here; fighter lanes are provisional until the foreign isFighter
            // probe below, which itself runs only after this admission check.
            for(int i=0;i<count;i++){
                Object e=entities[i], ai=fastAI.get(e);
                if(ai==null)continue;
                Object wing=shipWings[i];
                if(DualLaneGate.exact(ai,DualLaneGate.BASIC)){
                    if(wing==null)lanes.put(e,WAVE1);
                    continue;
                }
                if(wing==null||badWings.containsKey(wing)){if(MEASURE)Hits.reason("fighter_badWing",wing,1);continue;}
                WingVerdict v=wingVerdict(wing);
                int lane=WaveContext.NONE;
                try{
                    boolean returning=DualLaneGate.isReturning(wing,e);
                    if(returningGuardApplied||v.returningEmpty){
                        boolean member=DualLaneGate.inMembers(wing,e);
                        lane=DualLaneGate.fighterLane(v.carrierOk,v.shapeOk,v.leaderMatches,v.rawLeaderReturning,e==v.rawLeader,member,returning);
                        if(MEASURE&&lane==WaveContext.NONE)Hits.reason(v==BAD_WING?"fighter_exception":!v.shapeOk?"fighter_wingShape":
                            !v.carrierOk?"fighter_carrier":!v.leaderMatches?"fighter_leader":v.rawLeaderReturning||returning?"fighter_returning":"fighter_notInMembers",wing,1);
                    }else if(MEASURE)Hits.reason(v==BAD_WING?"fighter_exception":"fighter_returning",wing,1);
                }catch(RuntimeException|LinkageError unknownWing){
                    if(MEASURE)Hits.reason("fighter_exception",unknownWing,1);
                    lane=WaveContext.NONE;
                }
                if(lane!=WaveContext.NONE)lanes.put(e,lane);
            }
            // Diagnostics only (no game getters): keep the shadow frame even when the batch
            // falls below MIN_FAST, so Doc08 shadow comparisons still observe the reject shape.
            if(SHADOW)shadow=ShadowDiag.begin(engine,entities,shipAis,shipWings,count,player,shuttle,returningGuardApplied,foreign,lanes);
            if(lanes.size()<MIN_FAST){
                if(MEASURE)Hits.reason("batch_below_min_fast",null,lanes.size());
                if(isolate)Wave4IsolationRuntime.abortStaging();
                return false;
            }
            if(isolate){
                // Pre-check foreign fighters using stock Ship.isFighter() before any prewarm or
                // foreign getAIFlags() snapshot, so dropping FighterAI below MIN_FAST does zero
                // speculative prewarm/flags work.
                boolean foreignFighter=false;
                for(Object ship:receivers){
                    Object ai;
                    try{ai=DualLaneGate.get(ship,"ai");}
                    catch(ReflectiveOperationException|RuntimeException|LinkageError failure){
                        Wave4IsolationRuntime.abortStaging();
                        if(MEASURE)Hits.reason("wave4_flags_snapshot_failed",failure,1);
                        return false;
                    }
                    if(ai==null||DualLaneGate.stockFlagsAI(ai))continue;
                    try{
                        java.lang.invoke.MethodHandle fh=IS_FIGHTER.get(ship.getClass());
                        if(fh==null||(boolean)fh.invokeExact(ship)){foreignFighter=true;break;}
                    }catch(Throwable failure){
                        Wave4IsolationRuntime.abortStaging();
                        if(MEASURE)Hits.reason("wave4_flags_snapshot_failed",failure,1);
                        return false;
                    }
                }
                if(foreignFighter){
                    // A foreign-AI fighter receiver keeps every FighterAI actor in SAFE.
                    java.util.ArrayList<Object> drop=null;
                    for(Object e:lanes.keySet())if(DualLaneGate.exact(fastAI.get(e),DualLaneGate.FIGHTER)){
                        if(drop==null)drop=new java.util.ArrayList<>();
                        drop.add(e);
                    }
                    if(drop!=null)for(Object e:drop)lanes.remove(e);
                    if(lanes.size()<MIN_FAST){
                        if(MEASURE)Hits.reason("batch_below_min_fast",null,lanes.size());
                        Wave4IsolationRuntime.abortStaging();
                        return false;
                    }
                }
            }
            try{
                if(!SharedStatePatches.prewarm(engine,entities,count)){
                    if(MEASURE)Hits.reason("prewarm_failed",null,lanes.size());
                    if(isolate)Wave4IsolationRuntime.abortStaging();
                    return false;
                }
                for(int i=0;i<count;i++)DualLaneGate.prewarmSaved(engine,entities[i],shipAis[i]);
            }catch(ReflectiveOperationException|RuntimeException|LinkageError ex){
                if(MEASURE)Hits.reason("prewarm_failed",ex,lanes.size());
                if(isolate)Wave4IsolationRuntime.abortStaging();
                throw ex;
            }
            if(SHADOW&&shadow!=null)shadow.prewarm=1;
            if(isolate){
                java.util.IdentityHashMap<Object,Object> flagViews=new java.util.IdentityHashMap<>();
                java.util.IdentityHashMap<Object,Boolean> foreignShips=new java.util.IdentityHashMap<>();
                for(Object ship:receivers){
                    Object ai;
                    try{ai=DualLaneGate.get(ship,"ai");}
                    catch(ReflectiveOperationException|RuntimeException|LinkageError failure){
                        Wave4IsolationRuntime.abortStaging();
                        if(MEASURE)Hits.reason("wave4_flags_snapshot_failed",failure,1);
                        return false;
                    }
                    if(ai==null||DualLaneGate.stockFlagsAI(ai))continue;
                    foreignShips.put(ship,Boolean.TRUE);
                    Object snapshot;
                    try{
                        java.lang.invoke.MethodHandle mh=SHIP_AIFLAGS.get(ship.getClass());
                        if(mh==null)throw new IllegalStateException("Ship.getAIFlags unavailable");
                        Object rawFlags=(Object)mh.invokeExact(ship);
                        snapshot=snapshotAiFlags(rawFlags,engineLoader);
                    }catch(Throwable failure){
                        Wave4IsolationRuntime.abortStaging();
                        if(MEASURE)Hits.reason("wave4_flags_snapshot_failed",failure,1);
                        return false;
                    }
                    flagViews.put(ship,snapshot);
                }
                Wave4IsolationRuntime.publishForeignFlags(flagViews);
                Wave4IsolationRuntime.publishForeignAiShips(foreignShips);
            }
            if(isolate){
                boolean frozen;
                try{frozen=freeze.isEmpty()||Wave4IsolationRuntime.freezeRangesStock(freeze,engine);}
                catch(RuntimeException|LinkageError failure){
                    Wave4IsolationRuntime.abortStaging();
                    if(MEASURE)Hits.reason("wave4_range_freeze_exception",failure,freeze.size());
                    return false;
                }
                if(!frozen){
                    Wave4IsolationRuntime.abortStaging();
                    if(MEASURE)Hits.reason("wave4_range_freeze_fallback",null,freeze.size());
                    return false;
                }
                isolation=Wave4IsolationRuntime.createFrameFromStaging();
                Wave4IsolationRuntime.publishFrame(isolation);
            }
            // R2-03 / R3-02: build #3A only after every pre-wave callback (prewarm, foreign flags,
            // range helper freeze) has completed, so the summary and the frozen range view observe
            // the same post-freeze epoch. When isolation is OFF, require every receiver in the
            // full Ship union (getShips U input, including Ship subclasses) to be serial-safe
            // before building or activating #3A for either serial or non-isolated parallel waves.
            boolean serialSafe=receivers!=null&&serialSummaryReadersSafe(receivers);
            ShipWeaponSummaryRuntime.Snapshot builtSummary=null;
            if(summaryEnabled&&receivers!=null&&(isolate||serialSafe)){
                try{builtSummary=ShipWeaponSummaryRuntime.build(receivers);}
                catch(Throwable failure){builtSummary=null;if(MEASURE)Hits.reason("wave4_summary_build_failed",failure,receivers.size());}
            }
            summary=builtSummary;
            serialSummarySafe=summary!=null&&serialSafe;
            handle=ADVANCE.get(engine.getClass());
            batch.begin();
            batch.setIsolationFrame(isolate?isolation:null);
            batch.setSummary(summary,summary==null?null:this::pureForSummary);
            batch.setSerialSummarySafe(serialSummarySafe);
            threatLoader=ThreatShipSnapshot.isEnabled(engineLoader)?engineLoader:null;
            if(FighterMissileSquadCachePatch.isApplied(engineLoader))MissileCandidateRegistry.beginBatch();
            return true;
        }
    }
    public static void begin(Object engine,Object grid,Object input,Object player,Object shuttle) {
        Live s=LIVE.get();
        if(s!=null&&s.depth>0){s.depth++;return;}
        boolean certified=false;
        if(engine!=null){
            try{certified=Wave4Ai.certified(engine);}
            catch(Throwable failure){certified=false;}
        }
        if(!certified){
            if(s!=null)s.batch.revokeWorkerAdmission();
            return;
        }
        if(s==null||s.battle.get()!=engine){
            onCombatEnd(); // no workers from the old battle can read a snapshot
            s=new Live();s.battle=new java.lang.ref.WeakReference<>(engine);LIVE.set(s);
        }
        s.depth=1;
        s.batch.admitCertifiedWorkers();
        if(s.batch.tripped())return;
        if(livePaused)return;
        try {s.staged=s.prepare(engine,grid,input,player,shuttle);}
        catch(ReflectiveOperationException|RuntimeException|LinkageError ex){s.batch.trip(ex);}
        if(!s.staged)s.clear();
    }
    public static boolean queue(Object entity,Object ai,float dt){
        Live s=LIVE.get();
        if(SHADOW&&s!=null&&s.depth==1&&s.shadow!=null)s.shadow.queue(entity,ai);
        if(s==null||s.depth!=1||!s.staged)return false;
        Integer lane=s.lanes.get(entity);
        if(lane!=null&&s.fastAI.get(entity)!=ai){if(MEASURE)Hits.reason("ai_changed_force_serial",ai,1);s.batch.forceSerial=true;lane=null;}
        Object ownShip=lane!=null?entity:(s.summary!=null?entity:null);
        s.batch.add(lane==null?SAFE:lane,ai,dt,ownShip,lane==null?null:ownFlagsOf(ai));
        return true;
    }
    public static void finish()throws Throwable {
        Live s=LIVE.get();
        if(s==null||s.depth==0)return;
        if(s.depth>1){s.depth--;return;}
        Throwable primary=null;
        try{
            if(s.staged){
                if(MEASURE){Hits.FRAMES.increment();Hits.FAST_ITEMS.add(s.batch.na+s.batch.nb);Hits.SAFE_ITEMS.add(s.batch.nc);}
                s.batch.finish(s.invoke,s.publish,s.unpublish);
            }
        }catch(Throwable t){primary=t;throw t;}
        finally{
            Throwable cleanup=null;
            try{if(SHADOW){ShadowDiag.end(s.shadow,false);s.shadow=null;}}
            catch(Throwable t){cleanup=t;}
            s.depth=0;
            try{if(s.pendingClose)onCombatEnd();else s.clear();}
            catch(Throwable t){
                if(cleanup==null)cleanup=t;
                else if(cleanup!=t)cleanup.addSuppressed(t);
            }
            if(cleanup!=null){
                if(primary!=null)primary.addSuppressed(cleanup);
                else throw cleanup;
            }
        }
    }
    public static void abort(){
        Live s=LIVE.get();
        if(s!=null&&s.depth>0&&--s.depth==0){if(SHADOW){ShadowDiag.end(s.shadow,true);s.shadow=null;}if(s.pendingClose)onCombatEnd();else s.clear();}
    }
    /** Called by the combat owner on each normal engine teardown exit. */
    public static void onCombatEnd(){
        Live s=LIVE.get();
        if(s!=null&&s.depth>0){s.pendingClose=true;return;}
        if(s!=null){s.clear();s.batch.close();}
        LIVE.remove();
        io.combatturbo.agent.FastGridState.releaseThreadCaches();
        SharedStateRuntime.releaseThreadCaches();
        SharedStateRuntime.resetBattle();
        Wave4IsolationRuntime.onCombatEnd();
    io.combatturbo.agent.render.Breakout4Render.onCombatEnd();
        ShipWeaponSummaryRuntime.clearActive();
    }
}
