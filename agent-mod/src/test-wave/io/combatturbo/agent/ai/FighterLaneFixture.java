package io.combatturbo.agent.ai;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Synthetic 4-actor lane fixture for ParallelAiRuntime.Batch (Item 2 / item 1 cleanup).
 *
 * <p>Fidelity note: this drives the real Batch dispatch loop, its WaveContext markers and its
 * publish/unpublish callbacks, but lanes are assigned from DualLaneGate.fighterLane (truth-table
 * tested separately) on synthetic fact rows rather than from Live.prepare, which requires real
 * game engine/Ship objects that cannot load on JDK 21. The bay.land / removeObject counters are
 * therefore structural only (no Batch path reaches them).
 */
public final class FighterLaneFixture {
    private FighterLaneFixture() {
    }

    /** Fake bay: any call would be counted; expected to stay 0 throughout the fixture. */
    public static final class FakeBay {
        public int landCalls;

        public void land() {
            landCalls++;
        }
    }

    /** Fake engine: removeObject counter; expected to stay 0. */
    public static final class FakeEngine {
        public int removeCalls;

        public void removeObject(Object o) {
            removeCalls++;
        }
    }

    private static final class Actor {
        final Object id = new Object();
        final int lane;
        final boolean throwInWave;

        Actor(int lane, boolean throwInWave) {
            this.lane = lane;
            this.throwInWave = throwInWave;
        }
    }

    private static final class Result {
        boolean returned;
        boolean threw;
        boolean tripped;
        Throwable thrown;
        ParallelAiRuntime.Batch batch;
        int publish;
        int unpublish;
        final Map<Object, Integer> observedLane = Collections.synchronizedMap(new IdentityHashMap<>());
        final Map<Object, String> observedThread = Collections.synchronizedMap(new IdentityHashMap<>());
        final Map<Object, Integer> calls = Collections.synchronizedMap(new IdentityHashMap<>());
        final Map<Object, Boolean> snapshotActive = Collections.synchronizedMap(new IdentityHashMap<>());
    }

    public static String run() throws Throwable {
        List<String> notes = new ArrayList<>();
        // Scenario lanes from DualLaneGate.fighterLane on a 4-actor wing.
        int healthyLeader = DualLaneGate.fighterLane(true, true, true, false, true, true, false);
        int healthyWingman = DualLaneGate.fighterLane(true, true, true, false, false, true, false);
        int returningWingman = DualLaneGate.fighterLane(true, true, true, false, false, true, true);
        int returningLeaderWingman = DualLaneGate.fighterLane(true, true, true, true, false, true, false);
        int returningLeader = DualLaneGate.fighterLane(true, true, true, true, true, true, false);
        int deadCarrierWingman = DualLaneGate.fighterLane(false, true, true, false, false, true, false);
        int badShapeLeader = DualLaneGate.fighterLane(true, false, true, false, true, true, false);
        int mismatchLeader = DualLaneGate.fighterLane(true, true, false, false, true, true, false);
        int notInMembers = DualLaneGate.fighterLane(true, true, true, false, false, false, false);
        require(healthyLeader == WaveContext.WAVE1 && healthyWingman == WaveContext.WAVE2, "healthy rows");
        for (int lane : new int[] {returningWingman, returningLeaderWingman, returningLeader, deadCarrierWingman,
                badShapeLeader, mismatchLeader, notInMembers}) {
            require(lane == WaveContext.NONE, "returning/dead/bad rows must be NONE");
        }
        notes.add("lanes: healthyLeader=WAVE1 healthyWingman=WAVE2 returning/dead/bad rows=NONE");

        // Fast path needs na + nb >= MIN_FAST (8): 4 healthy pairs = 4 WAVE1 + 4 WAVE2, plus SAFE actors.
        List<Actor> normal = new ArrayList<>();
        for (int k = 0; k < 4; k++) {
            Actor leader = new Actor(healthyLeader, false);
            Actor wingman = new Actor(healthyWingman, false);
            normal.add(leader);
            normal.add(wingman);
        }
        // SAFE actors: returning wingman, returning leader, dead-carrier wingman, shape-bad leader, leader mismatch, non-member.
        normal.add(new Actor(returningWingman, false));
        normal.add(new Actor(returningLeader, false));
        normal.add(new Actor(deadCarrierWingman, false));
        normal.add(new Actor(badShapeLeader, false));
        normal.add(new Actor(mismatchLeader, false));
        normal.add(new Actor(notInMembers, false));

        FakeBay bay = new FakeBay();
        FakeEngine engine = new FakeEngine();
        Object registryWing = new Object();

        Result r = runBatch(normal, -1, bay, engine, registryWing, true, false);
        require(r.returned && !r.threw, "normal finish must return true, got " + r.threw + " " + r.thrown);
        require(r.publish == 1 && r.unpublish == 1, "normal publish/unpublish callbacks must each run once");
        require(!ThreatShipSnapshot.isActive(), "snapshot must be inactive after normal finish");
        require(MissileCandidateRegistry.find(registryWing) == null, "registry snapshot must be cleared after normal finish");
        String caller = Thread.currentThread().getName();
        int w1 = 0, w2 = 0, safe = 0, bad = 0;
        for (Actor actor : normal) {
            int lane = r.observedLane.getOrDefault(actor.id, -99);
            String thread = r.observedThread.get(actor.id);
            require(r.calls.getOrDefault(actor.id, 0) == 1, "each actor advances once on fast path");
            if (actor.lane == WaveContext.WAVE1) {
                require(lane == WaveContext.WAVE1, "WAVE1 actor must observe WaveContext.WAVE1");
                require(Boolean.TRUE.equals(r.snapshotActive.get(actor.id)), "snapshot must be active during WAVE1 callbacks");
                // CombatWorkerPool.run() makes the calling (owner) thread help the team, so a WAVE1 actor
                // may legitimately run on the caller thread or on one of the pool's daemon workers.
                require(thread != null && (thread.equals(caller) || thread.startsWith("combat-turbo-ai-")),
                        "WAVE1 actor runs on the caller or a pool worker thread, caller=" + caller + " got=" + thread);
                w1++;
            } else if (actor.lane == WaveContext.WAVE2) {
                require(lane == WaveContext.WAVE2, "WAVE2 actor must observe WaveContext.WAVE2");
                require(Boolean.TRUE.equals(r.snapshotActive.get(actor.id)), "snapshot must be active during WAVE2 callbacks");
                require(thread != null && (thread.equals(caller) || thread.startsWith("combat-turbo-ai-")),
                        "WAVE2 actor runs on the caller or a pool worker thread, got=" + thread);
                w2++;
            } else {
                require(lane == WaveContext.NONE, "SAFE actor must observe WaveContext.NONE, got " + lane);
                require(caller.equals(thread), "SAFE actor runs on the owner thread");
                require(Boolean.FALSE.equals(r.snapshotActive.get(actor.id)), "snapshot is already unpublished during SAFE callbacks");
                safe++;
            }
        }
        require(w1 == 4 && w2 == 4 && safe == 6, "lane counts");
        // Batch lane arrays (owner-serial c[] vs wave a[]/b[]) after finish.
        int[] a = (int[]) field(ParallelAiRuntime.Batch.class, "a").get(r.batch);
        int[] b = (int[]) field(ParallelAiRuntime.Batch.class, "b").get(r.batch);
        int[] c = (int[]) field(ParallelAiRuntime.Batch.class, "c").get(r.batch);
        require(Arrays.equals(Arrays.copyOf(a, 4), new int[] {0, 2, 4, 6}), "Batch.a must hold WAVE1 ordinals, got " + Arrays.toString(a));
        require(Arrays.equals(Arrays.copyOf(b, 4), new int[] {1, 3, 5, 7}), "Batch.b must hold WAVE2 ordinals, got " + Arrays.toString(b));
        require(Arrays.equals(Arrays.copyOf(c, 6), new int[] {8, 9, 10, 11, 12, 13}), "Batch.c must hold SAFE ordinals, got " + Arrays.toString(c));
        require(bay.landCalls == 0 && engine.removeCalls == 0, "zero bay.land / removeObject calls during WAVE1/WAVE2");
        notes.add("normal Batch: a=" + Arrays.toString(Arrays.copyOf(a, 4)) + " b=" + Arrays.toString(Arrays.copyOf(b, 4))
                + " c=" + Arrays.toString(Arrays.copyOf(c, 6)) + " publish=1 unpublish=1 snapshot inactive after; bay.land=0 engine.removeObject=0");
        require(!r.tripped, "normal batch not tripped");

        // Thrown in WAVE1: finish returns false, batch tripped, snapshot inactive after.
        int throwOrdinal = 0;
        Result r1 = runBatch(normal, throwOrdinal, bay, engine, registryWing, true, false);
        require(!r1.returned, "thrown WAVE1: finish must report false");
        require(r1.tripped, "thrown WAVE1: batch must be tripped");
        require(r1.publish == 1 && r1.unpublish == 1, "thrown WAVE1: callbacks still run once");
        require(!ThreatShipSnapshot.isActive(), "thrown WAVE1: snapshot must be inactive after finish");
        require(MissileCandidateRegistry.find(registryWing) == null, "thrown WAVE1: registry snapshot cleared");
        notes.add("thrown WAVE1: finish=false tripped=true publish=1 unpublish=1 snapshot inactive; observed=" + summary(normal, r1));

        // Thrown in WAVE2 (ordinal 1).
        Result r2 = runBatch(normal, 1, bay, engine, registryWing, true, false);
        require(!r2.returned, "thrown WAVE2: finish must report false");
        require(r2.tripped, "thrown WAVE2: batch must be tripped");
        require(r2.publish == 1 && r2.unpublish == 1, "thrown WAVE2: callbacks still run once");
        require(!ThreatShipSnapshot.isActive(), "thrown WAVE2: snapshot must be inactive after finish");
        require(MissileCandidateRegistry.find(registryWing) == null, "thrown WAVE2: registry snapshot cleared");
        notes.add("thrown WAVE2: finish=false tripped=true publish=1 unpublish=1 snapshot inactive; observed=" + summary(normal, r2));
        require(bay.landCalls == 0 && engine.removeCalls == 0, "zero bay.land / removeObject calls across all scenarios");

        // Serial fallback (no worker admission): every actor runs once on the owner thread with
        // WaveContext NONE; the publish callback is never invoked, but a pre-loaded snapshot and
        // registry entry must still be cleared by the serial path's finally (clearAux).
        Result rs = runBatch(normal, -1, bay, engine, registryWing, false, true);
        require(rs.returned && !rs.tripped && !rs.threw, "serial fallback must return true and not trip");
        require(rs.publish == 0 && rs.unpublish == 0, "serial fallback must not invoke publish/unpublish callbacks");
        require(!ThreatShipSnapshot.isActive(), "serial finish must clear the pre-loaded threat snapshot");
        require(MissileCandidateRegistry.find(registryWing) == null, "serial finish must clear the pre-loaded registry slot");
        for (Actor actor : normal) {
            require(rs.calls.getOrDefault(actor.id, 0) == 1, "serial fallback advances each actor exactly once");
            require(rs.observedLane.getOrDefault(actor.id, -99) == WaveContext.NONE, "serial fallback observes WaveContext.NONE");
            require(caller.equals(rs.observedThread.get(actor.id)), "serial fallback runs on the owner thread");
        }
        require(bay.landCalls == 0 && engine.removeCalls == 0, "zero bay.land / removeObject calls on serial fallback");
        notes.add("serial fallback: finish=true publish=0 unpublish=0 preloaded snapshot/registry cleared; all 18 actors NONE on owner thread; observed="
                + summary(normal, rs));
        // Pool-creation failure is not constructible offline: Batch(int) rejects workers outside 1..32
        // and CombatWorkerPool(int) shares those bounds, so the catch(RuntimeException|LinkageError)
        // around new CombatWorkerPool(workers) only triggers on real thread-creation failure.

        return String.join("; ", notes);
    }

    private static String summary(List<Actor> actors, Result r) {
        int w1 = 0, w2 = 0, none = 0, onCaller = 0, other = 0;
        String caller = Thread.currentThread().getName();
        for (Actor a : actors) {
            Integer lane = r.observedLane.get(a.id);
            if (lane == null) continue;
            if (lane == WaveContext.WAVE1) w1++;
            else if (lane == WaveContext.WAVE2) w2++;
            else none++;
            String t = r.observedThread.get(a.id);
            if (caller.equals(t)) onCaller++;
            else other++;
        }
        return "WAVE1=" + w1 + " WAVE2=" + w2 + " NONE=" + none + " callerThread=" + onCaller + " workerThread=" + other;
    }

    private static Result runBatch(List<Actor> actors, int throwOrdinal, FakeBay bay, FakeEngine engine, Object registryWing,
                                   boolean admitWorkers, boolean preloadSnapshot)
            throws Throwable {
        Result r = new Result();
        AtomicBoolean throwOnce = new AtomicBoolean(false);
        AtomicInteger cursor = new AtomicInteger();
        AtomicReference<Throwable> fault = new AtomicReference<>();
        ParallelAiRuntime.Batch batch = new ParallelAiRuntime.Batch(2);
        r.batch = batch;
        if (admitWorkers) batch.allowWorkersForTests();
        batch.begin();
        for (int i = 0; i < actors.size(); i++) batch.add(actors.get(i).lane, actors.get(i).id, 0.016F);
        Runnable publish = () -> {
            r.publish++;
            Object[] none = new Object[0];
            int[] noInt = new int[0];
            float[] noFloat = new float[0];
            ThreatShipSnapshot.installForTest(ThreatShipSnapshot.buildForTest(none, noInt, noFloat, noFloat));
            MissileCandidateRegistry.installForTest(MissileCandidateRegistry.buildForTest(registryWing, new Object(), new Object(),
                    0F, 0F, 300F, 0F, 0F, 10F, none, noFloat, noFloat, noFloat));
        };
        Runnable unpublish = () -> {
            r.unpublish++;
            ThreatShipSnapshot.unpublish();
            MissileCandidateRegistry.unpublish();
        };
        ParallelAiRuntime.Advance advance = (actor, dt) -> {
            int call = r.calls.merge(actor, 1, Integer::sum);
            int ordinal = -1;
            for (int i = 0; i < actors.size(); i++) if (actors.get(i).id == actor) ordinal = i;
            int observed = WaveContext.current();
            if (call == 1) {
                r.observedLane.put(actor, observed);
                r.observedThread.put(actor, Thread.currentThread().getName());
            }
            r.snapshotActive.put(actor, ThreatShipSnapshot.isActive());
            if (ordinal == throwOrdinal && throwOnce.compareAndSet(false, true)) {
                throw new IllegalStateException("injected wave fault at ordinal " + ordinal);
            }
            // The fake bay/engine must never be touched by dispatch; touching is counted if anyone does.
            if (bay.landCalls > 0 || engine.removeCalls > 0) throw new AssertionError("unexpected bay/engine call");
        };
        if (preloadSnapshot) {
            Object[] none = new Object[0];
            int[] noInt = new int[0];
            float[] noFloat = new float[0];
            ThreatShipSnapshot.installForTest(ThreatShipSnapshot.buildForTest(none, noInt, noFloat, noFloat));
            MissileCandidateRegistry.installForTest(MissileCandidateRegistry.buildForTest(registryWing, new Object(),
                    new Object(), 0F, 0F, 300F, 0F, 0F, 10F, none, noFloat, noFloat, noFloat));
        }
        try {
            r.returned = batch.finish(advance, publish, unpublish);
        } catch (Throwable t) {
            r.threw = true;
            r.thrown = t;
            throw t;
        } finally {
            try {
                r.tripped = batch.tripped();
                batch.close();
            } catch (Throwable ignored) {
                // close must not mask the result
            }
            WaveContext.clear();
        }
        return r;
    }

    private static Field field(Class<?> type, String name) throws NoSuchFieldException {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
