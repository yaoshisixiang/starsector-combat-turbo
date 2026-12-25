package io.combatturbo.agent.ai;

import io.combatturbo.agent.TurboRuntime;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.List;
import java.util.concurrent.atomic.LongAdder;
import java.util.logging.Level;

/**
 * Opt-in zero-overhead shadow differential oracle for ListenerManagerFastBitsPatch
 * (live-list pointer cache for WeaponRangeModifier & WeaponBaseRangeModifier buckets).
 *
 * When -Dcombatturbo.p0fix.shadow=false (default), no calls to this class are emitted into
 * transformed bytecode at all.
 */
public final class ListenerFastBitsRuntime {
    public static final boolean SHADOW = Boolean.getBoolean("combatturbo.p0fix.shadow");

    public static final int KIND_HAS_RANGE = 1;
    public static final int KIND_HAS_BASE = 2;
    public static final int KIND_GET_RANGE = 3;
    public static final int KIND_GET_BASE = 4;

    private static final LongAdder S_HAS_RANGE = new LongAdder();
    private static final LongAdder S_HAS_BASE = new LongAdder();
    private static final LongAdder S_HAS_OTHER = new LongAdder();
    private static final LongAdder S_GET_RANGE = new LongAdder();
    private static final LongAdder S_GET_BASE = new LongAdder();
    private static final LongAdder S_GET_OTHER = new LongAdder();
    private static final LongAdder S_HAS_MISMATCH = new LongAdder();
    private static final LongAdder S_GET_ID_MISMATCH = new LongAdder();

    static {
        if (SHADOW) {
            Runtime.getRuntime().addShutdownHook(new Thread(ListenerFastBitsRuntime::dumpShadow, "ct-fastbits-shadow"));
        }
    }

    private static final ClassValue<MethodHandle> REPO_GET_LIST = new ClassValue<>() {
        @Override
        protected MethodHandle computeValue(Class<?> repoType) {
            try {
                return MethodHandles.publicLookup().findVirtual(
                    repoType, "getList", MethodType.methodType(List.class, Class.class));
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }
    };

    private ListenerFastBitsRuntime() {}

    public static boolean shadowHas(Object repo, Class<?> cls, boolean fastResult, int kind) {
        if (kind == KIND_HAS_RANGE) S_HAS_RANGE.increment();
        else if (kind == KIND_HAS_BASE) S_HAS_BASE.increment();
        try {
            List<?> list = (List<?>) REPO_GET_LIST.get(repo.getClass()).invoke(repo, cls);
            boolean vanilla = !list.isEmpty();
            if (vanilla != fastResult) {
                long m = S_HAS_MISMATCH.sumThenReset();
                S_HAS_MISMATCH.add(m + 1);
                if (m < 5) {
                    TurboRuntime.log(Level.WARNING, "[P0FIX-SHADOW-FASTBITS] HAS MISMATCH kind=" + kind
                        + " cls=" + (cls == null ? "null" : cls.getName())
                        + " fast=" + fastResult + " vanilla=" + vanilla);
                }
            }
        } catch (Throwable t) {
            S_HAS_MISMATCH.increment();
            TurboRuntime.log(Level.WARNING, "[P0FIX-SHADOW-FASTBITS] shadowHas error: " + t);
        }
        return fastResult;
    }

    public static void shadowHasOther() {
        S_HAS_OTHER.increment();
    }

    public static List<?> shadowGet(Object repo, Class<?> cls, List<?> fastList, int kind) {
        if (kind == KIND_GET_RANGE) S_GET_RANGE.increment();
        else if (kind == KIND_GET_BASE) S_GET_BASE.increment();
        try {
            List<?> vanilla = (List<?>) REPO_GET_LIST.get(repo.getClass()).invoke(repo, cls);
            if (vanilla != fastList) {
                long m = S_GET_ID_MISMATCH.sumThenReset();
                S_GET_ID_MISMATCH.add(m + 1);
                if (m < 5) {
                    TurboRuntime.log(Level.WARNING, "[P0FIX-SHADOW-FASTBITS] GET IDENTITY MISMATCH kind=" + kind
                        + " cls=" + (cls == null ? "null" : cls.getName()));
                }
            }
        } catch (Throwable t) {
            S_GET_ID_MISMATCH.increment();
            TurboRuntime.log(Level.WARNING, "[P0FIX-SHADOW-FASTBITS] shadowGet error: " + t);
        }
        return fastList;
    }

    public static void shadowGetOther() {
        S_GET_OTHER.increment();
    }

    private static void dumpShadow() {
        long hr = S_HAS_RANGE.sum(), hb = S_HAS_BASE.sum(), ho = S_HAS_OTHER.sum();
        long hTot = hr + hb + ho;
        long gr = S_GET_RANGE.sum(), gb = S_GET_BASE.sum(), go = S_GET_OTHER.sum();
        long gTot = gr + gb + go;
        String line = String.format(
            "[P0FIX-SHADOW-FASTBITS] hasTotal=%d hasRange=%d hasBase=%d hasOther=%d hasHitPct=%.4f%% hasMismatches=%d | getTotal=%d getRange=%d getBase=%d getOther=%d getHitPct=%.2f%% getIdMismatches=%d",
            hTot, hr, hb, ho, hTot > 0 ? (100.0 * (hr + hb) / hTot) : 0.0, S_HAS_MISMATCH.sum(),
            gTot, gr, gb, go, gTot > 0 ? (100.0 * (gr + gb) / gTot) : 0.0, S_GET_ID_MISMATCH.sum());
        TurboRuntime.log(Level.INFO, line);
        System.out.println(line);
    }
}
