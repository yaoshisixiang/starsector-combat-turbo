package io.combatturbo.agent.ai;

import io.combatturbo.agent.TurboRuntime;
import io.combatturbo.agent.FighterAiReturningRaceGuardPatch;
import io.combatturbo.agent.FighterMissileSquadCachePatch;
import io.combatturbo.agent.FighterTargetLookup;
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
        private int size,na,nb,nc;
        private boolean active,running,tripped,closed,forceSerial;
        private boolean productionAdmitted,testWorkerAdmission;
        public Batch(int workers) {
            if(workers<1||workers>32)throw new IllegalArgumentException("workers");
            this.workers=workers;
        }
        /** Test-only admission for direct Batch fixtures; production creation stays gated by Wave4Ai.certified. */
        void allowWorkersForTests(){testWorkerAdmission=true;}
        /** Called only by ParallelAiRuntime.begin after Wave4Ai.certified(engine) returned true. */
        void admitCertifiedWorkers(){productionAdmitted=true;}
        void revokeWorkerAdmission(){productionAdmitted=false;}
        private void checkOwner(){
            if(owner!=Thread.currentThread()||running||closed)throw new IllegalStateException("AI batch scope");
        }
        public void begin(){checkOwner();clear();active=true;}
        public void add(int lane,Object actor,float dt){add(lane,actor,dt,null,null);}
        public void add(int lane,Object actor,float dt,Object ownShip,Object ownFlag){
            checkOwner();
            if(!active||lane<SAFE||lane>WAVE2||actor==null)throw new IllegalArgumentException("AI batch item");
            if(size==actors.length){
                int n=Math.multiplyExact(size,2);
                actors=Arrays.copyOf(actors,n);ownShips=Arrays.copyOf(ownShips,n);ownFlags=Arrays.copyOf(ownFlags,n);
                amounts=Arrays.copyOf(amounts,n);
                a=Arrays.copyOf(a,n);b=Arrays.copyOf(b,n);c=Arrays.copyOf(c,n);
            }
            actors[size]=actor;ownShips[size]=ownShip;ownFlags[size]=ownFlag;amounts[size]=dt;
            switch(lane){case WAVE1 -> a[na++]=size;case WAVE2 -> b[nb++]=size;default -> c[nc++]=size;}
            size++;
        }
        private void work(int ordinal){
            if(fault.get()!=null)return;
            int i=wave[ordinal];
            WaveContext.enter(waveLane);
            SharedStateRuntime.setCurrentOwner(ownShips[i],ownFlags[i]);
            try { callback.advance(actors[i],amounts[i]); }
            catch(Throwable ex) { fault.compareAndSet(null,ex); }
            finally { SharedStateRuntime.clearCurrentOwner(); WaveContext.clear(); actors[i]=null; ownShips[i]=null; ownFlags[i]=null; }
        }
        public boolean finish(Advance invoke) throws Throwable { return finish(invoke,null,null); }
        boolean finish(Advance invoke,Runnable publish,Runnable unpublish) throws Throwable {
            checkOwner();
            if(!active||invoke==null)throw new IllegalStateException("AI batch not staged");
            running=true;callback=invoke;
            try {
                if(tripped||forceSerial||na+nb<MIN_FAST||!(testWorkerAdmission||productionAdmitted)){
                    try {
                        for(int i=0;i<size;i++)invoke.advance(actors[i],amounts[i]);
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
                        for(int i=0;i<size;i++)invoke.advance(actors[i],amounts[i]);
                        return false;
                    } finally {
                        clearAux();
                    }
                }
                try {
                    if(publish!=null)publish.run();
                    SharedStateRuntime.beginWave();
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
                        SharedStateRuntime.endWave();
                        if(unpublish!=null)unpublish.run();
                    } finally {
                        clearAux();
                    }
                }
                Throwable ex=fault.getAndSet(null);
                if(ex!=null){trip(ex);pool.close();pool=null;}
                // A failure is recorded, not replayed. Undispatched entries,
                // including a withheld wave B, continue once on the owner.
                if(ex!=null){for(int i=0;i<size;i++)if(actors[i]!=null)invoke.advance(actors[i],amounts[i]);}
                else for(int k=0;k<nc;k++){int i=c[k];invoke.advance(actors[i],amounts[i]);}
                return ex==null;
            } finally {
                callback=null;wave=null;waveLane=0;running=false;productionAdmitted=false;clear();
            }
        }
        private void trip(Throwable ex){tripped=true;logFailure(ex);}
        public boolean tripped(){return tripped;}
        public void clear(){
            checkOwner();
            Arrays.fill(actors,0,size,null);Arrays.fill(ownShips,0,size,null);Arrays.fill(ownFlags,0,size,null);
            size=na=nb=nc=0;fault.set(null);active=false;forceSerial=false;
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
    private static final boolean MEASURE=Boolean.getBoolean("combatturbo.ai.telemetry");
    private static final class Hits {
        static final java.util.concurrent.atomic.LongAdder BASIC=new java.util.concurrent.atomic.LongAdder();
        static final java.util.concurrent.atomic.LongAdder FIGHTER=new java.util.concurrent.atomic.LongAdder();
        static final java.util.concurrent.atomic.LongAdder FRAMES=new java.util.concurrent.atomic.LongAdder();
        static final java.util.concurrent.atomic.LongAdder SAFE_ITEMS=new java.util.concurrent.atomic.LongAdder();
        static final java.util.concurrent.atomic.LongAdder FAST_ITEMS=new java.util.concurrent.atomic.LongAdder();
        static {
            if(MEASURE){
                Runtime.getRuntime().addShutdownHook(new Thread(() -> TurboRuntime.log(Level.INFO,
                    "AI parallel telemetry: frames="+FRAMES.sum()+" fast="+FAST_ITEMS.sum()+" safe="+SAFE_ITEMS.sum()
                    +" basicWorkerHits="+BASIC.sum()+" fighterWorkerHits="+FIGHTER.sum()
                    +" fighterTargetLookup={"+FighterTargetLookup.statsLine()+"}"
                    +" missileCandidateCache={"+MissileCandidateRuntime.statsLine()+"}"), "combat-turbo-ai-telemetry"));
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
        final java.util.IdentityHashMap<Object,Integer> lanes=new java.util.IdentityHashMap<>();
        final java.util.IdentityHashMap<Object,Boolean> badWings=new java.util.IdentityHashMap<>(), seen=new java.util.IdentityHashMap<>();
        final java.util.IdentityHashMap<Object,WingVerdict> wingVerdicts=new java.util.IdentityHashMap<>();
        final DualLaneGate.ForeignFlags foreign=new DualLaneGate.ForeignFlags();
        Object[] entities=new Object[64];
        java.lang.invoke.MethodHandle handle;
        ClassLoader threatLoader;
        final Runnable publish=this::publish;
        void publish(){
            if(threatLoader!=null){
                ThreatShipSnapshot.nextEpoch();
                ThreatShipSnapshot.publish(threatLoader);
            }
            io.combatturbo.agent.FastGridState.publishReadOnlyAiPhase();
        }
        int depth,count;
        boolean staged;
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
            staged=false;foreign.clear();fastAI.clear();lanes.clear();badWings.clear();wingVerdicts.clear();seen.clear();
            Arrays.fill(entities,0,count,null);count=0;handle=null;threatLoader=null;batch.clear();
            batch.revokeWorkerAdmission();
            clearAux();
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
            if(grid==null||DualLaneGate.paused(engine)||!(input instanceof java.util.List<?> list)||!DualLaneGate.knownList(list))return false;
            ClassLoader engineLoader=engine.getClass().getClassLoader();
            boolean returningGuardApplied=FighterAiReturningRaceGuardPatch.isApplied(engineLoader);
            int n=list.size();
            if(entities.length<n)entities=new Object[n];
            count=n;
            for(int i=0;i<count;i++){
                Object e=entities[i]=list.get(i);
                if(e==null||seen.put(e,Boolean.TRUE)!=null)return false;
                if(!DualLaneGate.exact(e,DualLaneGate.SHIP)&&DualLaneGate.subclassShip(e)){
                    Object wing=DualLaneGate.tryWing(e);
                    if(wing!=null)badWings.put(wing,Boolean.TRUE);
                }
                try{foreign.observe(e);}catch(ReflectiveOperationException|RuntimeException|LinkageError unknownShape){foreign.unknown=true;}
            }
            for(int i=0;i<count;i++){
                Object e=entities[i];
                if(!DualLaneGate.exact(e,DualLaneGate.SHIP)){
                    // The subclass itself is Safe. Its possible cross-readers are handled independently.
                    continue;
                }
                Object wing=null;
                try{
                    wing=DualLaneGate.get(e,"wing");
                    Object ai=DualLaneGate.get(e,"ai");
                    if((wing==null||DualLaneGate.exact(ai,DualLaneGate.FIGHTER))&&DualLaneGate.vanillaTime(e)&&DualLaneGate.actor(e,ai,player,shuttle)&&foreign.permits(e,ai)){
                        fastAI.put(e,ai);continue;
                    }
                }catch(ReflectiveOperationException|RuntimeException|LinkageError unknownShape){
                    // A single unknown nested script/bay/layout cannot trip this battle's pool.
                }
                if(wing!=null)badWings.put(wing,Boolean.TRUE);
            }
            for(int i=0;i<count;i++){
                Object e=entities[i], ai=fastAI.get(e);
                if(ai==null)continue;
                Object wing=DualLaneGate.get(e,"wing");
                if(DualLaneGate.exact(ai,DualLaneGate.BASIC)){
                    if(wing==null)lanes.put(e,WAVE1);
                    continue;
                }
                if(wing==null||badWings.containsKey(wing))continue;
                WingVerdict v=wingVerdict(wing);
                int lane=WaveContext.NONE;
                try{
                    boolean returning=DualLaneGate.isReturning(wing,e);
                    if(returningGuardApplied||v.returningEmpty){
                        lane=DualLaneGate.fighterLane(v.carrierOk,v.shapeOk,v.leaderMatches,v.rawLeaderReturning,
                            e==v.rawLeader,DualLaneGate.inMembers(wing,e),returning);
                    }
                }catch(RuntimeException|LinkageError unknownWing){
                    lane=WaveContext.NONE;
                }
                if(lane!=WaveContext.NONE)lanes.put(e,lane);
            }
            if(lanes.size()<MIN_FAST||!SharedStatePatches.prewarm(engine,entities,count))return false;
            for(int i=0;i<count;i++)DualLaneGate.prewarmNonAiFlags(entities[i]);
            handle=ADVANCE.get(engine.getClass());
            batch.begin();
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
            if(s!=null)s.batch.close();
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
        if(s==null||s.depth!=1||!s.staged)return false;
        Integer lane=s.lanes.get(entity);
        if(lane!=null&&s.fastAI.get(entity)!=ai){s.batch.forceSerial=true;lane=null;}
        s.batch.add(lane==null?SAFE:lane,ai,dt,lane==null?null:entity,lane==null?null:ownFlagsOf(ai));
        return true;
    }
    public static void finish()throws Throwable {
        Live s=LIVE.get();
        if(s==null||s.depth==0)return;
        if(s.depth>1){s.depth--;return;}
        if(s.staged){
            if(MEASURE){Hits.FRAMES.increment();Hits.FAST_ITEMS.add(s.batch.na+s.batch.nb);Hits.SAFE_ITEMS.add(s.batch.nc);}
            s.batch.finish(s.invoke,
                s.publish,
                io.combatturbo.agent.FastGridState::endReadOnlyAiPhase);
        }
        s.clear();s.depth=0;
    }
    public static void abort(){
        Live s=LIVE.get();
        if(s!=null&&s.depth>0&&--s.depth==0)s.clear();
    }
}
