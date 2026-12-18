package io.combatturbo.agent;

import java.util.Arrays;

/** Thread-confined non-escaping vector scratch for the verified attack scalar region. */
public final class AttackVectorScratch {
    private static final class State {
        final Object[] vectors = new Object[3];
        Class<?> vectorType;
        boolean busy;
    }

    private static final ThreadLocal<State> LOCAL = ThreadLocal.withInitial(State::new);

    private AttackVectorScratch() {}

    /** Reentrant callers use the vanilla allocation path. */
    public static Object[] acquire(Class<?> vectorType) {
        State s = LOCAL.get();
        if (s.busy) return null;
        if (s.vectorType != vectorType) {
            Arrays.fill(s.vectors, null);
            s.vectorType = vectorType;
        }
        s.busy = true;
        return s.vectors;
    }

    public static void release(Object[] vectors) {
        if (vectors != null) LOCAL.get().busy = false;
    }
}
