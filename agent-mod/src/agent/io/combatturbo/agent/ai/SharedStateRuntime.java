package io.combatturbo.agent.ai;

import java.lang.reflect.Field;
import java.lang.invoke.*;
import java.lang.reflect.Modifier;
import java.util.List;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Thread-confined state and per-wave snapshot isolation for admitted vanilla AI calls. */
public final class SharedStateRuntime {
    private static final ClassValue<java.lang.reflect.Constructor<?>> FLAG_CONSTRUCTOR=new ClassValue<>(){
        protected java.lang.reflect.Constructor<?> computeValue(Class<?> c){
            try{return c.getConstructor();}
            catch(ReflectiveOperationException ex){throw new IllegalStateException(ex);}
        }
    };
    /** The JDK synchronizedMap locks on itself, including stock get/put/contains. */
    public static Object canonicalNonAiFlags(java.util.Map<String,Object> map,String key,Class<?> type){
        synchronized(map){
            Object flags=map.get(key);
            if(type.isInstance(flags))return flags;
            try{flags=FLAG_CONSTRUCTOR.get(type).newInstance();}
            catch(ReflectiveOperationException ex){throw new IllegalStateException(ex);}
            map.put(key,flags);
            return flags;
        }
    }

    private SharedStateRuntime() {}
    public static final Object NO_SNAPSHOT = new Object();
    private static final Object PRESENT_NULL = new Object();
    private static final Object[] EMPTY_FLAGS = new Object[0];
    private static final ConcurrentHashMap<Object, Object[]> FLAG_SNAPSHOTS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Object, Object> TARGET_SNAPSHOTS = new ConcurrentHashMap<>();
    private static final int POOL_LIMIT=4096, MAX_POOLED_LENGTH=1024;
    private static final Object[][] FREE=new Object[POOL_LIMIT][];
    private static int freeCount;
    private static final ClassValue<Integer> ENUM_COUNT=new ClassValue<>(){
        protected Integer computeValue(Class<?> c){return c.getEnumConstants().length;}
    };
    // Null-only stock maps carry no enum instance. Resolve in the defining loader of the flags object.
    private static final ClassValue<Integer> FLAGS_ENUM_COUNT=new ClassValue<>(){
        protected Integer computeValue(Class<?> c){
            try{
                Class<?> type=Class.forName("com.fs.starfarer.api.combat.ShipwideAIFlags$AIFlags",false,c.getClassLoader());
                return type.isEnum()?ENUM_COUNT.get(type):-1;
            }catch(ClassNotFoundException|LinkageError|SecurityException unavailable){return -1;}
        }
    };
    private static final ClassValue<Field> CUSTOM=new ClassValue<>(){
        protected Field computeValue(Class<?> c){
            try{Field f=c.getDeclaredField("custom");f.setAccessible(true);return f;}
            catch(NoSuchFieldException ex){return null;}
        }
    };
    private static final ThreadLocal<State> STATE = ThreadLocal.withInitial(State::new);
    // Only weak identity keys are stored. The reusable lookup probe is never inserted
    // and never keeps its referent between calls (including exceptional paths).
    private static final class WeakKey extends java.lang.ref.WeakReference<Object> {
        final int hash;
        WeakKey(Object key,java.lang.ref.ReferenceQueue<Object> queue){super(key,queue);hash=System.identityHashCode(key);}
        public int hashCode(){return hash;}
        public boolean equals(Object other){
            if(this==other)return true;
            Object k=get();
            return k!=null&&(other instanceof WeakKey w?w.refersTo(k):other instanceof Probe p&&p.key==k);
        }
    }
    private static final class Probe {
        Object key;
        public int hashCode(){return System.identityHashCode(key);}
        public boolean equals(Object other){return this==other||(key!=null&&other instanceof WeakKey w&&w.refersTo(key));}
    }
    private static final class State {
        boolean active, attackFlag;
        float a, b;
        Object ownShip, ownFlags;
        long battleEpoch;
        final java.util.HashMap<WeakKey,CachedBounds> waveBounds=new java.util.HashMap<>();
        final java.lang.ref.ReferenceQueue<Object> deadBounds=new java.lang.ref.ReferenceQueue<>();
        final Probe probe=new Probe();
        void evictDead(){for(var ref=deadBounds.poll();ref!=null;ref=deadBounds.poll())waveBounds.remove(ref);}
        CachedBounds cached(Object key,boolean remove){
            probe.key=key;
            try{return remove?waveBounds.remove(probe):waveBounds.get(probe);}
            finally{probe.key=null;}
        }
        final IdentityHashMap<Object, Object> bounds = new IdentityHashMap<>();
    }
    private static Object[] borrow(int n){
        if(n==0)return EMPTY_FLAGS;
        if(n<=MAX_POOLED_LENGTH)synchronized(FREE){
            for(int i=freeCount-1;i>=0;i--){
                Object[] v=FREE[i];
                if(v.length==n){FREE[i]=FREE[--freeCount];FREE[freeCount]=null;return v;}
            }
        }
        return new Object[n];
    }
    private static void recycle(Object[] v){
        if(v==null||v==EMPTY_FLAGS)return;
        java.util.Arrays.fill(v,null);
        if(v.length<=MAX_POOLED_LENGTH)synchronized(FREE){
            if(freeCount<POOL_LIMIT)FREE[freeCount++]=v;
        }
    }
    // Both boundaries are called only after the previous worker rendezvous.
    private static volatile boolean inWave;
    private static volatile long waveEpoch,battleEpoch;
    public static void beginWave(){clearSnapshots();waveEpoch++;inWave=true;}
    public static void endWave(){inWave=false;waveEpoch++;clearSnapshots();STATE.get().bounds.clear();}
    private static void clearSnapshots(){
        for(Object[] a:FLAG_SNAPSHOTS.values())recycle(a);
        FLAG_SNAPSHOTS.clear();
        TARGET_SNAPSHOTS.clear();
    }
    static void resetBattle(){
        battleEpoch++;inWave=false;waveEpoch++;clearSnapshots();releaseThreadCaches();
        synchronized(FREE){java.util.Arrays.fill(FREE,0,freeCount,null);freeCount=0;}
    }
    public static void setCurrentOwner(Object ownShip, Object ownFlags) {
        State s = STATE.get();
        s.ownShip = ownShip;
        s.ownFlags = ownFlags;
    }
    public static void clearCurrentOwner() {
        State s = STATE.get();
        s.ownShip = null;
        s.ownFlags = null;
    }
    public static void enterParallelCall() {
        State s = STATE.get();
        if (s.active) throw new IllegalStateException("nested vanilla AI scope");
        s.a = s.b = 0;
        s.attackFlag = false;
        s.active = true;
    }
    public static void exitParallelCall() {
        State s = STATE.get();
        s.active = false;
        s.bounds.clear();
    }
    public static boolean parallelCall() { return STATE.get().active; }
    public static void setFirst(float f) { STATE.get().a = f; }
    public static void setSecond(float f) { STATE.get().b = f; }
    public static float getFirst() { return STATE.get().a; }
    public static float getSecond() { return STATE.get().b; }
    public static boolean getAttackFlag() { return STATE.get().attackFlag; }
    public static void setAttackFlag(boolean value) { STATE.get().attackFlag = value; }
    private static Field customField(Object data)throws NoSuchFieldException{
        Field f=CUSTOM.get(data.getClass());
        if(f==null)throw new NoSuchFieldException("custom");
        return f;
    }
    private static Object snapshotValue(Object data)throws ReflectiveOperationException{
        Object value=data==null?null:customField(data).get(data);
        return value==null?PRESENT_NULL:value;
    }
    /** Called under synchronized(flagsObj) before mutating ShipwideAIFlags.flags during a parallel wave. */
    public static void beforeFlagsWrite(Object flagsObj, Map<?, ?> rawMap) {
        if (flagsObj == null || !STATE.get().active) return;
        if (FLAG_SNAPSHOTS.containsKey(flagsObj)) return;
        if (rawMap == null || rawMap.isEmpty()) {
            FLAG_SNAPSHOTS.putIfAbsent(flagsObj, EMPTY_FLAGS);
            return;
        }
        Object[] snap = null;
        boolean published=false;
        try {
            if(rawMap instanceof EnumFlagSlots slots){
                int n=slots.slots.length;
                snap=borrow(n+1);
                for(int i=0;i<n;i++)if(slots.isPresent(i))snap[i]=snapshotValue(slots.slots[i]);
                if(slots.hasNull())snap[n]=snapshotValue(slots.nullData);
            }else{
                Class<?> domain=null;
                Object nullKey=null;
                for(Map.Entry<?,?> entry:rawMap.entrySet()){
                    Object k=entry.getKey();
                    if(k==null){nullKey=snapshotValue(entry.getValue());continue;}
                    if(!(k instanceof Enum<?> e))return;
                    if(domain==null){domain=e.getDeclaringClass();snap=borrow(ENUM_COUNT.get(domain)+1);}
                    else if(domain!=e.getDeclaringClass())return;
                    snap[e.ordinal()]=snapshotValue(entry.getValue());
                }
                if(snap==null){
                    int n=FLAGS_ENUM_COUNT.get(flagsObj.getClass());
                    if(n<0)return; // Do not publish a partial or empty view of an unknown domain.
                    snap=borrow(n+1);
                }
                snap[snap.length-1]=nullKey;
            }
            published=FLAG_SNAPSHOTS.putIfAbsent(flagsObj,snap)==null;
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Failed to snapshot ShipwideAIFlags", ex);
        } finally {
            if(!published)recycle(snap);
        }
    }
    // The reserved tail is never a valid enum ordinal, even for a foreign caller.
    private static int snapshotIndex(Object key,int len){
        if(key==null)return len-1;
        int ordinal=((Enum<?>)key).ordinal();
        return ordinal<len-1?ordinal:-1;
    }
    /** Returns -1 to fall through to live map, 0 for false, 1 for true (under synchronized(flagsObj)). */
    public static int foreignHasFlag(Object flagsObj, Object flagKey) {
        State s = STATE.get();
        if (!s.active || flagsObj == null || flagsObj == s.ownFlags || (flagKey!=null && !(flagKey instanceof Enum<?>))) return -1;
        Object[] snap = FLAG_SNAPSHOTS.get(flagsObj);
        if (snap == null) return -1;
        int idx=snapshotIndex(flagKey,snap.length);
        return idx>=0&&snap[idx]!=null?1:0;
    }
    /** Returns NO_SNAPSHOT to fall through to live map, else the snapshotted custom value (possibly null). */
    public static Object foreignGetCustom(Object flagsObj, Object flagKey) {
        State s = STATE.get();
        if (!s.active || flagsObj == null || flagsObj == s.ownFlags || (flagKey!=null && !(flagKey instanceof Enum<?>))) return NO_SNAPSHOT;
        Object[] snap = FLAG_SNAPSHOTS.get(flagsObj);
        if (snap == null) return NO_SNAPSHOT;
        int idx=snapshotIndex(flagKey,snap.length);
        if(idx<0)return null;
        Object v = snap[idx];
        return (v == null || v == PRESENT_NULL) ? null : v;
    }
    /** Called immediately before volatile PUTFIELD Ship.shipTarget during a parallel wave. */
    public static void beforeShipTargetWrite(Object ship, Object oldTarget) {
        if (ship == null || !STATE.get().active) return;
        if (!TARGET_SNAPSHOTS.containsKey(ship)) {
            TARGET_SNAPSHOTS.putIfAbsent(ship, oldTarget == null ? PRESENT_NULL : oldTarget);
        }
    }
    /** Called immediately after volatile GETFIELD Ship.shipTarget during a parallel wave. */
    public static Object afterShipTargetRead(Object ship, Object liveTarget) {
        State s = STATE.get();
        if (!s.active || ship == null || ship == s.ownShip) return liveTarget;
        Object snap = TARGET_SNAPSHOTS.get(ship);
        if (snap == null) return liveTarget;
        return snap == PRESENT_NULL ? null : snap;
    }
    public static void releaseThreadCaches(){STATE.remove();}
    private static final MethodHandle NO_CLONE=MethodHandles.identity(Object.class);
    private static final ClassValue<MethodHandle> CLONE=new ClassValue<>(){
        protected MethodHandle computeValue(Class<?> type){
            try{return MethodHandles.publicLookup().unreflect(type.getMethod("clone")).asType(MethodType.methodType(Object.class,Object.class));}
            catch(ReflectiveOperationException e){return NO_CLONE;}
        }
    };
    public static boolean canCloneBounds(Object bounds){return bounds==null||CLONE.get(bounds.getClass())!=NO_CLONE;}
    @SuppressWarnings("unchecked")
    private static <E extends Throwable> RuntimeException rethrow(Throwable t)throws E{throw (E)t;}
    private static Object cloneBounds(Object b){
        MethodHandle clone=CLONE.get(b.getClass());
        if(clone==NO_CLONE)throw new IllegalStateException("Bounds clone unavailable");
        try{return (Object)clone.invokeExact(b);}
        catch(Exception e){throw new IllegalStateException("Cannot clone bounds",e);}
        catch(Throwable fatal){throw rethrow(fatal);}
    }
    private static final java.util.concurrent.atomic.AtomicBoolean WARNED_BOUNDS=new java.util.concurrent.atomic.AtomicBoolean();
    private static Object cloneOrOriginal(Object bounds){
        try{Object copy=cloneBounds(bounds);if(copy!=null)return copy;}
        catch(IllegalStateException unavailable){ /* custom BoundsAPI without a usable clone */ }
        if(WARNED_BOUNDS.compareAndSet(false,true))
            io.combatturbo.agent.TurboRuntime.log(java.util.logging.Level.WARNING,
                "Cannot snapshot bounds; using original bounds ("+bounds.getClass().getName()+")");
        return bounds;
    }
    private static Object stockClone(Object bounds,BoundsAccessor acc){
        Object copy=cloneBounds(bounds);
        if(copy==null||copy==bounds)throw new IllegalStateException("Bounds clone is not independent");
        // FR may shallow-copy its derived polygon cache. Detach only the independent copy.
        if(acc.frCache!=null&&bounds.getClass().isInstance(copy))acc.frCache.set(copy,(Object)null);
        return copy;
    }
    private static final class CachedBounds {
        Object copy; long epoch;
        CachedBounds(Object copy,long epoch){this.copy=copy;this.epoch=epoch;}
    }
    /** Accessors exist only for the two stock layouts. No game types are resolved by the agent loader. */
    private static final class BoundsAccessor{
        final Class<?> seg,vec;
        final VarHandle segs,orig,edge,x1,y1,x2,y2,p1,p2,vx,vy,f0,f1,tess,frCache;
        static VarHandle field(Class<?> c,String n,Class<?> t)throws ReflectiveOperationException{
            return MethodHandles.privateLookupIn(c,MethodHandles.lookup()).findVarHandle(c,n,t);
        }
        BoundsAccessor(Class<?> b)throws ReflectiveOperationException{
            seg=Class.forName(b.getName()+"$o",false,b.getClassLoader());
            vec=Class.forName("org.lwjgl.util.vector.Vector2f",false,b.getClassLoader());
            segs=field(b,"segments",List.class);orig=field(b,"origSegments",List.class);
            var floats=java.util.Arrays.stream(b.getDeclaredFields()).filter(f->!Modifier.isStatic(f.getModifiers())&&f.getType()==float.class).toList();
            if(floats.size()!=2)throw new NoSuchFieldException("bounds floats");
            f0=field(b,floats.get(0).getName(),float.class);f1=field(b,floats.get(1).getName(),float.class);
            edge=field(seg,"isBreakEdge",boolean.class);x1=field(seg,"x1",float.class);y1=field(seg,"y1",float.class);
            x2=field(seg,"x2",float.class);y2=field(seg,"y2",float.class);p1=field(seg,"p1",vec);p2=field(seg,"p2",vec);
            vx=field(vec,"x",float.class);vy=field(vec,"y",float.class);
            tess=optionalCache(b,"io$ct$tessCache");
            frCache=optionalCache(b,"cachedPolygons");
            int expected=4+(tess!=null?1:0)+(frCache!=null?1:0);
            if(b.getSuperclass()!=Object.class||seg.getSuperclass()!=Object.class||b.getDeclaredFields().length!=expected||seg.getDeclaredFields().length!=7)
                throw new NoSuchFieldException("unrecognized bounds layout");
        }
        static VarHandle optionalCache(Class<?> owner,String name)throws ReflectiveOperationException{
            Field f;
            try{f=owner.getDeclaredField(name);}catch(NoSuchFieldException absent){return null;}
            // A present but incompatible cache is not an absent cache. It must also be writable.
            if(f.getType()!=Object.class||Modifier.isStatic(f.getModifiers())||Modifier.isFinal(f.getModifiers()))
                throw new NoSuchFieldException("unexpected bounds cache: "+name);
            return field(owner,name,Object.class);
        }
        boolean compatible(List<?> a,List<?> b){
            if(a==null||b==null||a.getClass()!=java.util.ArrayList.class||b.getClass()!=java.util.ArrayList.class||a.size()!=b.size())return false;
            for(int i=0;i<a.size();i++){
                Object s=a.get(i),d=b.get(i);
                if(s==null||d==null||s.getClass()!=seg||d.getClass()!=seg||!vectors(s)||!vectors(d))return false;
            }return true;
        }
        boolean vectors(Object s){Object a=p1.get(s),b=p2.get(s);return a!=null&&b!=null&&a.getClass()==vec&&b.getClass()==vec;}
        void vector(Object s,Object d){vx.set(d,(float)vx.get(s));vy.set(d,(float)vy.get(s));}
        void copyList(List<?> a,List<?> b){
            for(int i=0,n=a.size();i<n;i++){
                Object s=a.get(i),d=b.get(i);
                edge.set(d,(boolean)edge.get(s));x1.set(d,(float)x1.get(s));x2.set(d,(float)x2.get(s));
                y1.set(d,(float)y1.get(s));y2.set(d,(float)y2.get(s));
                vector(p1.get(s),p1.get(d));vector(p2.get(s),p2.get(d));
            }
        }
        boolean syncInPlace(Object s,Object d){
            List<?> a=(List<?>)segs.get(s),b=(List<?>)segs.get(d),oa=(List<?>)orig.get(s),ob=(List<?>)orig.get(d);
            if(!compatible(a,b)||!compatible(oa,ob))return false;
            f0.set(d,(float)f0.get(s));f1.set(d,(float)f1.get(s));copyList(a,b);copyList(oa,ob);
            if(tess!=null)tess.set(d,(Object)null);
            if(frCache!=null)frCache.set(d,(Object)null);
            return true;
        }
    }
    private static final ClassValue<BoundsAccessor> ACCESS=new ClassValue<>(){
        protected BoundsAccessor computeValue(Class<?> c){
            String n=c.getName();if(!n.equals("com.fs.starfarer.combat.E.o0OO")&&!n.equals("com.fs.starfarer.combat.E.String"))return null;
            try{return new BoundsAccessor(c);}catch(ReflectiveOperationException|LinkageError|SecurityException e){return null;}
        }
    };
    public static Object boundsView(Object bounds){
        if(bounds==null)return null;
        State s=STATE.get();s.evictDead();if(!s.active)return bounds;
        if(inWave){
            long battle=battleEpoch,wave=waveEpoch;
            if(s.battleEpoch!=battle){s.waveBounds.clear();s.battleEpoch=battle;}
            var acc=ACCESS.get(bounds.getClass());
            if(acc!=null){
                Object perCall=s.bounds.get(bounds);if(perCall!=null)return perCall;
                var cb=s.cached(bounds,false);
                if(cb!=null&&cb.epoch==wave)return cb.copy;
                if(cb!=null&&acc.syncInPlace(bounds,cb.copy)){cb.epoch=wave;return cb.copy;}
                Object copy=stockClone(bounds,acc);
                {
                    // A modded list or segment may implement a non-stock clone. Never keep
                    // that result across AI calls, even when its outer class is stock.
                    if(copy.getClass()!=bounds.getClass()||!acc.compatible((List<?>)acc.segs.get(bounds),(List<?>)acc.segs.get(copy))||
                            !acc.compatible((List<?>)acc.orig.get(bounds),(List<?>)acc.orig.get(copy))){
                        s.cached(bounds,true);s.bounds.put(bounds,copy);return copy;
                    }
                    if(cb!=null){cb.copy=copy;cb.epoch=wave;}
                    else{if(s.waveBounds.size()>=512)s.waveBounds.clear();s.waveBounds.put(new WeakKey(bounds,s.deadBounds),new CachedBounds(copy,wave));}
                }
                return copy;
            }
        }
        Object copy=s.bounds.get(bounds);
        if(copy==null){var acc=ACCESS.get(bounds.getClass());copy=acc!=null?stockClone(bounds,acc):cloneOrOriginal(bounds);if(copy!=bounds)s.bounds.put(bounds,copy);}
        return copy;
    }
}
