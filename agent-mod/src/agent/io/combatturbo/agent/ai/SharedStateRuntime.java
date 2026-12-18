package io.combatturbo.agent.ai;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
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
    private static volatile Field flagDataCustom;
    private static volatile int aiFlagsEnumCount;
    private static final ThreadLocal<State> STATE = ThreadLocal.withInitial(State::new);
    private static final class State {
        boolean active, attackFlag;
        float a, b;
        Object ownShip, ownFlags;
        final IdentityHashMap<Object, Object> bounds = new IdentityHashMap<>();
    }
    public static void beginWave() {
        FLAG_SNAPSHOTS.clear();
        TARGET_SNAPSHOTS.clear();
    }
    public static void endWave() {
        FLAG_SNAPSHOTS.clear();
        TARGET_SNAPSHOTS.clear();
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
    private static int enumCount(Enum<?> key) {
        int n = aiFlagsEnumCount;
        if (n > 0) return n;
        Object[] all = key.getDeclaringClass().getEnumConstants();
        n = all == null ? 0 : all.length;
        aiFlagsEnumCount = n;
        return n;
    }
    private static Field customField(Object flagData) throws ReflectiveOperationException {
        Field f = flagDataCustom;
        if (f != null && f.getDeclaringClass() == flagData.getClass()) return f;
        f = flagData.getClass().getDeclaredField("custom");
        f.setAccessible(true);
        flagDataCustom = f;
        return f;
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
        try {
            for (Map.Entry<?, ?> entry : rawMap.entrySet()) {
                Object k = entry.getKey();
                if (!(k instanceof Enum<?> e)) continue;
                if (snap == null) {
                    int n = enumCount(e);
                    snap = n > 0 ? new Object[n] : EMPTY_FLAGS;
                }
                int idx = e.ordinal();
                if (idx >= 0 && idx < snap.length) {
                    Object data = entry.getValue();
                    Object custom = data == null ? null : customField(data).get(data);
                    snap[idx] = custom == null ? PRESENT_NULL : custom;
                }
            }
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException("Failed to snapshot ShipwideAIFlags", ex);
        }
        FLAG_SNAPSHOTS.putIfAbsent(flagsObj, snap == null ? EMPTY_FLAGS : snap);
    }
    /** Returns -1 to fall through to live map, 0 for false, 1 for true (under synchronized(flagsObj)). */
    public static int foreignHasFlag(Object flagsObj, Object flagKey) {
        State s = STATE.get();
        if (!s.active || flagsObj == null || flagsObj == s.ownFlags || !(flagKey instanceof Enum<?> e)) return -1;
        Object[] snap = FLAG_SNAPSHOTS.get(flagsObj);
        if (snap == null) return -1;
        int idx = e.ordinal();
        return (idx >= 0 && idx < snap.length && snap[idx] != null) ? 1 : 0;
    }
    /** Returns NO_SNAPSHOT to fall through to live map, else the snapshotted custom value (possibly null). */
    public static Object foreignGetCustom(Object flagsObj, Object flagKey) {
        State s = STATE.get();
        if (!s.active || flagsObj == null || flagsObj == s.ownFlags || !(flagKey instanceof Enum<?> e)) return NO_SNAPSHOT;
        Object[] snap = FLAG_SNAPSHOTS.get(flagsObj);
        if (snap == null) return NO_SNAPSHOT;
        int idx = e.ordinal();
        if (idx < 0 || idx >= snap.length) return null;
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
    private static final ClassValue<Method> CLONE = new ClassValue<>() {
        @Override protected Method computeValue(Class<?> type) {
            try { return type.getMethod("clone"); }
            catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
        }
    };
    public static Object boundsView(Object bounds) {
        if (bounds == null) return null;
        State s = STATE.get();
        if (!s.active) return bounds;
        Object copy = s.bounds.get(bounds);
        if (copy != null) return copy;
        try {
            copy = CLONE.get(bounds.getClass()).invoke(bounds);
            s.bounds.put(bounds, copy);
            return copy;
        } catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
    }
}

