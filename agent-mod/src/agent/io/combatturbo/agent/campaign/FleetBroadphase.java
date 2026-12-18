package io.combatturbo.agent.campaign;

import java.lang.reflect.Field;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.*;

/** RC8-only read-only snapshot. A plan is local to one advance invocation, never serialized. */
public final class FleetBroadphase {
    private static final String ROOT = "com.fs.starfarer.campaign.";
    private static final String VISIBILITY = "$canOnlyBeEngagedWhenVisibleToPlayer";
    private static final ClassValue<Fields> FIELDS = new ClassValue<>() {
        @Override protected Fields computeValue(Class<?> c) {
            try { return new Fields(c); } catch (ReflectiveOperationException | RuntimeException | LinkageError e) { return null; }
        }
    };

    private static Field field(Class<?> c, String name) throws ReflectiveOperationException {
        Field f = c.getDeclaredField(name);
        if (!f.trySetAccessible()) throw new IllegalAccessException(name);
        return f;
    }

    private static final class Fields {
        final Field loc, x, y, memory, data, target, battle, station, instance, fast, noCombat, fade;
        final MethodHandle size;
        Fields(Class<?> c) throws ReflectiveOperationException {
            if (!c.getName().equals(ROOT + "fleet.CampaignFleet")) throw new IllegalAccessException();
            Class<?> base = c.getSuperclass();
            if (!base.getName().equals(ROOT + "BaseCampaignEntity")) throw new IllegalAccessException();
            loc = field(base, "loc");
            x = loc.getType().getField("x"); y = loc.getType().getField("y");
            memory = field(base, "memory"); data = field(memory.getType(), "data");
            target = field(c, "interactionTarget"); battle = field(c, "battle"); station = field(c, "stationMode");
            Class<?> engine = Class.forName(ROOT + "CampaignEngine", false, c.getClassLoader());
            instance = field(engine, "instance"); fast = field(engine, "isInFastAdvance");
            noCombat = field(c, "noCombat"); fade = field(c, "fadeAndExpire");
            size = MethodHandles.publicLookup().unreflect(c.getDeclaredMethod("getSelectionSize"))
                .asType(MethodType.methodType(float.class,Object.class));
        }
    }

    /** Link-free (game classes are not part of the agent's classpath). Unknown layout/state fails open. */
    public static FleetBroadphase build(List<?> list) {
        try {
            if (list == null || list.getClass() != ArrayList.class || list.size() < 16 || list.size() > 8192) return null;
            Object first = list.get(0);
            if (first == null) return null;
            Class<?> type = first.getClass();
            Fields f = FIELDS.get(type);
            if (f == null) return null;
            Object engine = f.instance.get(null);
            if (engine == null || engine.getClass() != f.instance.getType()) return null;
            int n = list.size();
            float[] xs = new float[n], ys = new float[n], r = new float[n];
            boolean[] special = new boolean[n];
            int[] target = new int[n];
            var ids = new IdentityHashMap<Object,Integer>(n);
            int engageable = 0;
            for (int i = 0; i < n; i++) {
                Object o = list.get(i);
                if (o == null || o.getClass() != type || ids.put(o, i) != null) return null;
                Object memory = f.memory.get(o), p = f.loc.get(o);
                // Native canBeEngaged can initialize Memory or invoke an arbitrary value.toString().
                // Neither call can be elided or speculatively executed.
                if (memory == null || memory.getClass() != f.memory.getType() || p == null || p.getClass() != f.loc.getType()) return null;
                Object map = f.data.get(memory);
                if (map == null || map.getClass() != LinkedHashMap.class || ((Map<?,?>)map).containsKey(VISIBILITY)) return null;
                xs[i] = f.x.getFloat(p); ys[i] = f.y.getFloat(p);
                r[i] = (float) f.size.invokeExact(o);
                if (f.noCombat.get(o) == null && f.fade.get(o) == null) engageable++;
                special[i] = f.battle.get(o) != null || f.station.get(o) != null;
            }
            if (engageable < 16) return null;
            for (int i = 0; i < n; i++) target[i] = ids.getOrDefault(f.target.get(list.get(i)), -1);
            return make(xs, ys, r, target, special, f.fast.getBoolean(engine));
        } catch (Throwable e) {
            return null;
        }
    }

    private final Map<Long,BitSet> buckets = new HashMap<>();
    private final int n;
    private final int[] cx, cy, target, nextIncoming, incoming;
    private final boolean[] special;
    private final BitSet exceptional = new BitSet(), row = new BitSet();
    private int last = -1;

    static FleetBroadphase make(float[] x, float[] y, float[] radius, int[] target, boolean[] special, boolean fast) {
        float max = 0f;
        for (float r : radius) {
            if (!Float.isFinite(r) || r < 0) return null;
            max = Math.max(r, max);
        }
        float bound = max + max;
        if (fast) bound += 1000f;
        if (!Float.isFinite(bound)) return null;
        // Margin covers native float subtraction and sqrt rounding. With cell width strictly
        // larger than the maximum interaction distance, adjacent cells are sufficient.
        double width = Math.max(1.0, (double)bound * 1.001);
        FleetBroadphase g = new FleetBroadphase(x, y, target, special, width);
        return g.cx != null ? g : null;
    }

    private FleetBroadphase(float[] x, float[] y, int[] target, boolean[] special, double width) {
        n = x.length; this.target = target; this.special = special;
        cy = new int[n]; incoming = new int[n]; nextIncoming = new int[n];
        int[] cells = new int[n];
        Arrays.fill(incoming, -1);
        for (int i = 0; i < n; i++) {
            double a = Math.floor(x[i] / width), b = Math.floor(y[i] / width);
            if (!(Math.abs(a) <= 1_000_000_000 && Math.abs(b) <= 1_000_000_000)) { cx = null; return; }
            cells[i] = (int)a; cy[i] = (int)b;

            buckets.computeIfAbsent(key(cells[i], cy[i]), k -> new BitSet()).set(i);
            if (special[i]) exceptional.set(i);
            if (target[i] >= 0) {
                nextIncoming[i] = incoming[target[i]];
                incoming[target[i]] = i;
            }
        }
        cx = cells;
    }

    private static long key(int x,int y) { return ((long)x << 32) | (y & 0xffffffffL); }

    // j is the live vanilla cursor, not a callback count. The guard only advances it before
    // the native size test. Null plan (including callback invalidation) advances by zero.
    public static int next(FleetBroadphase g, int i, int j) {
        try { return nextCandidate(g, i, j); } catch (RuntimeException | LinkageError e) { return j; }
    }
    private static int nextCandidate(FleetBroadphase g, int i, int j) {
        if (g == null || i < 0 || i >= g.n || j >= g.n || g.special[i]) return j;
        if (i != g.last) {
            g.row.clear(); g.row.or(g.exceptional);
            for (int a = -1; a <= 1; a++) for (int b = -1; b <= 1; b++) {
                BitSet set = g.buckets.get(key(g.cx[i] + a, g.cy[i] + b));
                if (set != null) g.row.or(set);
            }
            if (g.target[i] >= 0) g.row.set(g.target[i]);
            for (int k = g.incoming[i]; k >= 0; k = g.nextIncoming[k]) g.row.set(k);
            g.last = i;
        }
        int v = g.row.nextSetBit(j);
        return v < 0 ? g.n : v;
    }
}





