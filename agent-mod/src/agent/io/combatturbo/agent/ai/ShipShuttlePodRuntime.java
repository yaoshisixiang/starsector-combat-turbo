package io.combatturbo.agent.ai;

import io.combatturbo.agent.TurboRuntime;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.concurrent.atomic.LongAdder;
import java.util.logging.Level;

/**
 * Monotonic generation counter + opt-in zero-overhead shadow oracle for ShipShuttlePodFastCachePatch.
 */
public final class ShipShuttlePodRuntime {
    public static final boolean SHADOW = Boolean.getBoolean("combatturbo.p0fix.shadow");
    public static volatile long GEN = 1L;

    private static final VarHandle GEN_VH;
    private static final LongAdder S_FAST_HITS = new LongAdder();
    private static final LongAdder S_SLOW_MISSES = new LongAdder();
    private static final LongAdder S_GEN_BUMPS = new LongAdder();
    private static final LongAdder S_MISMATCHES = new LongAdder();

    private static final ClassValue<SpecAccess> SPEC_ACCESS = new ClassValue<>() {
        @Override
        protected SpecAccess computeValue(Class<?> shipType) {
            try {
                MethodHandles.Lookup l = MethodHandles.privateLookupIn(shipType, MethodHandles.lookup());
                java.lang.reflect.Field sf = shipType.getDeclaredField("spec");
                sf.setAccessible(true);
                VarHandle specVh = l.unreflectVarHandle(sf);
                Class<?> specCls = sf.getType();
                MethodHandle getSize = MethodHandles.publicLookup().unreflect(specCls.getMethod("getHullSize"));
                MethodHandle getId = MethodHandles.publicLookup().unreflect(specCls.getMethod("getHullVariantId"));
                Class<?> sizeCls = getSize.type().returnType();
                Object frigate = sizeCls.getField("FRIGATE").get(null);
                return new SpecAccess(specVh, getSize, getId, frigate);
            } catch (Throwable t) {
                throw new ExceptionInInitializerError(t);
            }
        }
    };

    private record SpecAccess(VarHandle specVh, MethodHandle getSize, MethodHandle getId, Object frigate) {}

    static {
        try {
            GEN_VH = MethodHandles.lookup().findStaticVarHandle(ShipShuttlePodRuntime.class, "GEN", long.class);
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
        if (SHADOW) {
            Runtime.getRuntime().addShutdownHook(new Thread(ShipShuttlePodRuntime::dumpShadow, "ct-shuttlepod-shadow"));
        }
    }

    private ShipShuttlePodRuntime() {}

    public static void bump() {
        if (SHADOW) S_GEN_BUMPS.increment();
        GEN_VH.getAndAdd(1L);
    }

    public static boolean shadowFastCheck(Object ship, boolean fastRes) {
        S_FAST_HITS.increment();
        try {
            SpecAccess a = SPEC_ACCESS.get(ship.getClass());
            Object spec = a.specVh.get(ship);
            boolean vanilla = a.getSize.invoke(spec) == a.frigate
                && "shuttlepod_xfer".equals(a.getId.invoke(spec));
            if (vanilla != fastRes) {
                long m = S_MISMATCHES.sumThenReset();
                S_MISMATCHES.add(m + 1);
                if (m < 5) {
                    TurboRuntime.log(Level.WARNING, "[P0FIX-SHADOW-SHUTTLEPOD] MISMATCH fast=" + fastRes
                        + " vanilla=" + vanilla + " gen=" + GEN);
                }
            }
        } catch (Throwable t) {
            S_MISMATCHES.increment();
            TurboRuntime.log(Level.WARNING, "[P0FIX-SHADOW-SHUTTLEPOD] shadow error: " + t);
        }
        return fastRes;
    }

    public static void shadowSlowCount() {
        S_SLOW_MISSES.increment();
    }

    private static void dumpShadow() {
        long fh = S_FAST_HITS.sum(), sm = S_SLOW_MISSES.sum(), tot = fh + sm;
        String line = String.format(
            "[P0FIX-SHADOW-SHUTTLEPOD] total=%d fastHits=%d slowMisses=%d fastHitPct=%.2f%% genBumps=%d finalGen=%d mismatches=%d",
            tot, fh, sm, tot > 0 ? (100.0 * fh / tot) : 0.0, S_GEN_BUMPS.sum(), GEN, S_MISMATCHES.sum());
        TurboRuntime.log(Level.INFO, line);
        System.out.println(line);
    }
}
