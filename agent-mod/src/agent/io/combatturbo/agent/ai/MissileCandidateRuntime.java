package io.combatturbo.agent.ai;

import io.combatturbo.agent.FastGridState;
import io.combatturbo.agent.FighterMissileSquadCachePatch;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.LongAdder;

/**
 * Runtime side of Item 3 (fighter missile candidate cache). Injected into
 * {@code FighterAI.avoidMissiles()} ({@link #iterator}) and {@code FighterAI.advance()}
 * ({@link #publishIfRouteA}).
 *
 * <p>Every query (the leader's own and each wingman's) is answered by replaying the stock
 * {@code E.G$o} cell scan over the snapshot's per-cell list copies, so both the candidate set
 * and its iteration order equal a vanilla {@code getCheckIterator} call.
 *
 * <p>All entry points are fail-safe: any unexpected condition or throwable makes the caller
 * fall back to the stock {@code getCheckIterator(ship.getLocation(), 400 + 2r, 400 + 2r)} call,
 * never to an exception escaping into the game's AI loop.
 *
 * <p>Two modes, selected per call from {@code System.getProperty("combatturbo.fighter.missileCacheMode")}:
 * <ul>
 *   <li>default (Route B): the WAVE1 leader builds and publishes its expanded snapshot inside
 *       {@link #iterator} when its own tracker fires, then returns its own cell-rect filtered subset;</li>
 *   <li>{@code "always"} (Route A): {@link #publishIfRouteA} builds the snapshot at {@code advance()}
 *       entry; {@link #iterator} only reads it.</li>
 * </ul>
 *
 * <p>Reuse is enabled only when the live {@code E.G} grid actually carries the
 * {@code io$ct$state} field installed by {@code CollisionGridPatch} and the FastGridState
 * read-only AI phase is active. That is a positive, runtime proof that the grid is frozen and
 * patched; on any runtime where CollisionGridPatch does not apply, every reuse gate fails and
 * the stock query is used.
 */
public final class MissileCandidateRuntime {
    /** JVM flag selecting Route A ("always") or the default Route B. */
    public static final String MODE_PROPERTY = "combatturbo.fighter.missileCacheMode";

    private static final String C = "com.fs.starfarer.combat.";
    private static final String SHIP = C + "entities.Ship";
    private static final String FIGHTER = C + "ai.FighterAI";
    private static final String ENGINE = C + "CombatEngine";
    private static final String GRID = C + "E.G";
    private static final String GRID_STATE_FIELD = "io$ct$state";
    private static final String VECTOR = "org.lwjgl.util.vector.Vector2f";

    private static final LongAdder PUBLISHED = new LongAdder();
    private static final LongAdder WAVE2_HIT = new LongAdder();
    private static final LongAdder LEADER_HIT = new LongAdder();
    private static final LongAdder VANILLA_FALLBACK = new LongAdder();
    private static final Field[] NO_FIELDS = new Field[0];
    private static final Iterator<Object> EMPTY = Collections.emptyIterator();
    private static final MissileCandidateRegistry.Entry[] NO_ENTRIES = new MissileCandidateRegistry.Entry[0];

    private MissileCandidateRuntime() {
    }

    public static long publishedCount() { return PUBLISHED.sum(); }
    public static long wave2HitCount() { return WAVE2_HIT.sum(); }
    public static long leaderHitCount() { return LEADER_HIT.sum(); }
    public static long vanillaFallbackCount() { return VANILLA_FALLBACK.sum(); }

    /** Reset only with workers stopped. */
    public static void resetStatsForTest() {
        PUBLISHED.reset();
        WAVE2_HIT.reset();
        LEADER_HIT.reset();
        VANILLA_FALLBACK.reset();
    }

    public static String statsLine() {
        return "published=" + publishedCount() + " wave2Hits=" + wave2HitCount()
                + " leaderHits=" + leaderHitCount() + " vanillaFallbacks=" + vanillaFallbackCount();
    }

    private static final class EntityAccess {
        final MethodHandle getLocation;
        final MethodHandle getCollisionRadius;

        EntityAccess(MethodHandle getLocation, MethodHandle getCollisionRadius) {
            this.getLocation = getLocation;
            this.getCollisionRadius = getCollisionRadius;
        }
    }

    private static final EntityAccess NO_ENTITY = new EntityAccess(null, null);

    private static final ClassValue<EntityAccess> ENTITY_ACCESS = new ClassValue<>() {
        @Override
        protected EntityAccess computeValue(Class<?> type) {
            MethodHandle location = methodFor(type, "getLocation");
            MethodHandle radius = methodFor(type, "getCollisionRadius");
            if (location == null || radius == null) return NO_ENTITY;
            return new EntityAccess(location, radius);
        }
    };

    private static final ClassValue<Field[]> VECTOR_FIELDS = new ClassValue<>() {
        @Override
        protected Field[] computeValue(Class<?> type) {
            try {
                Field x = type.getField("x");
                Field y = type.getField("y");
                if (x.getType() != float.class || y.getType() != float.class) return NO_FIELDS;
                if (!x.trySetAccessible() || !y.trySetAccessible()) return NO_FIELDS;
                return new Field[] {x, y};
            } catch (Throwable failure) {
                return NO_FIELDS;
            }
        }
    };

    private static final class EngineAccess {
        final Class<?> engineType;
        final MethodHandle getInstance;
        final MethodHandle getAiGridMissiles;

        EngineAccess(Class<?> engineType, MethodHandle getInstance, MethodHandle getAiGridMissiles) {
            this.engineType = engineType;
            this.getInstance = getInstance;
            this.getAiGridMissiles = getAiGridMissiles;
        }
    }

    private static final EngineAccess NO_ENGINE = new EngineAccess(null, null, null);

    /** Keyed by a ship class so the engine lookups are resolved once per classloader. */
    private static final ClassValue<EngineAccess> ENGINE_ACCESS = new ClassValue<>() {
        @Override
        protected EngineAccess computeValue(Class<?> shipType) {
            try {
                ClassLoader loader = shipType.getClassLoader();
                Class<?> engineType = Class.forName(ENGINE, false, loader);
                if (engineType.isInterface()) return NO_ENGINE;
                Method getInstance = engineType.getMethod("getInstance");
                if (!Modifier.isStatic(getInstance.getModifiers())) return NO_ENGINE;
                Method getGrid = engineType.getMethod("getAiGridMissiles");
                MethodHandle instance = methodHandle(getInstance);
                MethodHandle grid = methodHandle(getGrid);
                if (instance == null || grid == null) return NO_ENGINE;
                return new EngineAccess(engineType, instance, grid);
            } catch (Throwable failure) {
                return NO_ENGINE;
            }
        }
    };

    private static final ClassValue<MethodHandle> GRID_QUERY = new ClassValue<>() {
        @Override
        protected MethodHandle computeValue(Class<?> gridType) {
            try {
                Class<?> vectorType = Class.forName(VECTOR, false, gridType.getClassLoader());
                return methodHandle(gridType.getMethod("getCheckIterator", vectorType, float.class, float.class));
            } catch (Throwable failure) {
                return null;
            }
        }
    };

    private static MethodHandle methodFor(Class<?> type, String name) {
        try {
            return methodHandle(type.getMethod(name));
        } catch (Throwable failure) {
            return null;
        }
    }

    private static MethodHandle methodHandle(Method method) {
        try {
            try {
                return MethodHandles.publicLookup().unreflect(method);
            } catch (IllegalAccessException publicFailure) {
                if (!method.trySetAccessible()) return null;
                return MethodHandles.privateLookupIn(method.getDeclaringClass(), MethodHandles.lookup())
                        .unreflect(method);
            }
        } catch (Throwable failure) {
            return null;
        }
    }

    /** Injected at FighterAI.advance() entry. Publishes only in Route A for a WAVE1 leader. */
    public static void publishIfRouteA(Object fighterAi) {
        try {
            publishIfRouteAChecked(fighterAi);
        } catch (Throwable ignored) {
            // Never disturb the AI loop; iterator() will fall back to the stock query.
        }
    }

    /** Injected in place of the leader's stock getCheckIterator call in avoidMissiles(). */
    public static Iterator<Object> iterator(Object fighterAi) {
        try {
            Iterator<Object> cached = iteratorChecked(fighterAi);
            if (cached != null) return cached;
        } catch (Throwable ignored) {
            // fall through to the stock query
        }
        VANILLA_FALLBACK.increment();
        return vanilla(fighterAi);
    }

    // ---------------------------------------------------------------- route logic

    private static void publishIfRouteAChecked(Object fighterAi) throws Throwable {
        if (fighterAi == null || !FighterMissileSquadCachePatch.isApplied(fighterAi.getClass().getClassLoader()) || !routeA()) return;
        if (!WaveContext.isWave1()) return;
        if (!FastGridState.readOnlyAiPhase()) return;
        if (!DualLaneGate.exact(fighterAi, FIGHTER)) return;
        Object ship = DualLaneGate.get(fighterAi, "ship");
        Object wing = DualLaneGate.get(fighterAi, "wing");
        if (ship == null || wing == null || !DualLaneGate.exact(ship, SHIP)) return;
        if (DualLaneGate.wing(fighterAi, ship) != wing) return;
        if (DualLaneGate.leader(wing) != ship) return;
        if (DualLaneGate.isReturning(wing, ship) || !DualLaneGate.cleanWing(wing)) return;
        MissileCandidateRegistry.Snapshot existing = MissileCandidateRegistry.find(wing);
        long epoch = MissileCandidateRegistry.epoch();
        if (existing != null && existing.epoch == epoch && existing.wing == wing && existing.leader == ship) {
            return; // already published this batch
        }
        Geo geo = geography(ship);
        if (!reuseGate(geo)) return;
        publish(ship, wing, ship, geo);
    }

    private static Iterator<Object> iteratorChecked(Object fighterAi) throws Throwable {
        if (fighterAi == null || !FighterMissileSquadCachePatch.isApplied(fighterAi.getClass().getClassLoader()) || !DualLaneGate.exact(fighterAi, FIGHTER)) return null;
        Object ship = DualLaneGate.get(fighterAi, "ship");
        Object wing = DualLaneGate.get(fighterAi, "wing");
        if (ship == null || wing == null || !DualLaneGate.exact(ship, SHIP)) return null;
        // ai.wing == ship.getWing() == wing; otherwise the lane membership is not trustworthy.
        if (DualLaneGate.wing(fighterAi, ship) != wing) return null;
        Object leader = DualLaneGate.leader(wing);
        if (leader == null) return null;

        if (WaveContext.isWave1()) {
            if (leader != ship) return null; // not the raw leader
            if (DualLaneGate.isReturning(wing, ship) || !DualLaneGate.cleanWing(wing)) return null;
            if (!FastGridState.readOnlyAiPhase()) return null;
            Geo geo = geography(ship);
            if (!reuseGate(geo)) return null;

            MissileCandidateRegistry.Snapshot snap;
            if (routeA()) {
                snap = MissileCandidateRegistry.find(wing);
                if (snap == null || snap.epoch != MissileCandidateRegistry.epoch()
                    || snap.wing != wing || snap.leader != leader || !geometryMatches(snap, geo)) {
                    return null;
                }
            } else {
                snap = publish(ship, wing, leader, geo);
                if (snap == null) return null;
            }

            // The leader's own query must be at the exact location/radius the snapshot was built
            // from; any drift makes the cached entries unprovable, so fall back.
            Object loc = location(ship);
            float x = vectorX(loc);
            float y = vectorY(loc);
            float r = radius(ship);
            if (!finite(x) || !finite(y) || !finite(r) || !(r > 0F)) return null;
            if (Float.compare(x, snap.leaderX) != 0 || Float.compare(y, snap.leaderY) != 0
                || Float.compare(r, snap.rLeader) != 0) {
                return null;
            }
            int[] query = MissileCandidateRegistry.queryRect(snap, x, y, r);
            List<Object> out = MissileCandidateRegistry.orderedForQuery(snap, query);
            if (out == null) return null; // query outside the captured window: stock fallback
            LEADER_HIT.increment();
            return out.iterator(); // possibly empty: still a valid cached result
        }

        if (WaveContext.isWave2()) {
            if (leader == ship) return null;
            if (DualLaneGate.isReturning(wing, ship) || !DualLaneGate.cleanWing(wing)) return null;
            if (!FastGridState.readOnlyAiPhase()) return null;
            MissileCandidateRegistry.Snapshot snap = MissileCandidateRegistry.find(wing);
            if (snap == null) return null;
            if (snap.epoch != MissileCandidateRegistry.epoch()) return null;
            if (snap.wing != wing || snap.leader != leader) return null;
            Geo geo = geography(ship);
            if (!reuseGate(geo) || !geometryMatches(snap, geo)) return null;

            Object loc = location(ship);
            float x = vectorX(loc);
            float y = vectorY(loc);
            float r = radius(ship);
            if (!finite(x) || !finite(y) || !finite(r) || !(r > 0F)) return null;
            float dx = x - snap.leaderX;
            float dy = y - snap.leaderY;
            float distance = (float) Math.sqrt((double) dx * (double) dx + (double) dy * (double) dy);
            if (!MissileCandidateRegistry.wingmanReuseAllowed(dx, dy, distance, snap.rLeader, r, snap.rWing)) {
                return null;
            }
            int[] query = MissileCandidateRegistry.queryRect(snap, x, y, r);
            List<Object> out = MissileCandidateRegistry.orderedForQuery(snap, query);
            if (out == null) return null; // query outside the captured window: stock fallback
            WAVE2_HIT.increment();
            return out.iterator(); // possibly empty: reuse succeeded with zero candidates
        }

        return null; // SAFE / NONE / serial / unknown wave
    }

    // ---------------------------------------------------------------- publish

    /**
     * Build the expanded leader snapshot from the live grid and publish it.
     *
     * @return the published snapshot, or null on any failure (caller falls back to vanilla)
     */
    private static MissileCandidateRegistry.Snapshot publish(Object ship, Object wing, Object leader, Geo geo) {
        try {
            if (!WaveContext.isWave1() || !FastGridState.readOnlyAiPhase()) return null;
            if (DualLaneGate.isReturning(wing, ship) || !DualLaneGate.cleanWing(wing)) return null;
            long epoch = MissileCandidateRegistry.epoch();

            Object loc = location(ship);
            float lx = vectorX(loc);
            float ly = vectorY(loc);
            float rLeader = radius(ship);
            if (!finite(lx) || !finite(ly) || !finite(rLeader) || !(rLeader > 0F)) return null;

            float width = 400F + 2F * rLeader + MissileCandidateRegistry.EXPAND;
            // Same clamp the stock E.G$o iterator applies to the leader's expanded query rect.
            int[] lraw = MissileCandidateRegistry.cellRect(lx, ly, width / 2F, geo.cell, geo.offX, geo.offY);
            int[] lrect = clamp(lraw, geo.width, geo.height);
            int lx0, ly0, nx, ny;
            Object[][] cellCopies;
            if (lrect == null) {
                lx0 = lraw[0];
                ly0 = lraw[2];
                nx = 0;
                ny = 0;
                cellCopies = FastGridState.EMPTY_RECT;
            } else {
                lx0 = lrect[0];
                ly0 = lrect[2];
                nx = lrect[1] - lx0 + 1;
                ny = lrect[3] - ly0 + 1;
                cellCopies = geo.fastState.copyRectCells(lx0, ly0, nx, ny);
                if (cellCopies == null) return null;
            }

            if (epoch != MissileCandidateRegistry.epoch() || !WaveContext.isWave1()) return null;

            MissileCandidateRegistry.Snapshot snap = new MissileCandidateRegistry.Snapshot(
                    epoch, wing, leader, geo.grid, geo.offX, geo.offY, geo.cell, geo.width, geo.height,
                    lx0, ly0, nx, ny, lx, ly, rLeader, rLeader,
                    NO_ENTRIES, cellCopies, cellCopies != FastGridState.EMPTY_RECT);
            MissileCandidateRegistry.publish(snap);
            PUBLISHED.increment();
            return snap;
        } catch (Throwable failure) {
            return null;
        }
    }

    // ---------------------------------------------------------------- stock fallback

    /**
     * Exact stock query with the original parameters. Deliberately uses runtime-class reflection
     * only (no stock-structure assumptions), so custom engines/grids keep their vanilla semantics.
     */
    private static Iterator<Object> vanilla(Object fighterAi) {
        try {
            Object ship = DualLaneGate.get(fighterAi, "ship");
            if (ship == null) return EMPTY;
            Class<?> shipType = ship.getClass();
            EngineAccess engineAccess = ENGINE_ACCESS.get(shipType);
            if (engineAccess == NO_ENGINE) return EMPTY;
            Object engine = engineAccess.getInstance.invoke();
            if (engine == null || !engineAccess.engineType.isInstance(engine)) return EMPTY;
            Object grid = engineAccess.getAiGridMissiles.invoke(engine);
            if (grid == null) return EMPTY;
            EntityAccess entity = ENTITY_ACCESS.get(shipType);
            if (entity.getLocation == null || entity.getCollisionRadius == null) return EMPTY;
            Object loc = entity.getLocation.invoke(ship);
            if (loc == null) return EMPTY;
            Object rawRadius = entity.getCollisionRadius.invoke(ship);
            if (!(rawRadius instanceof Number)) return EMPTY;
            float r = ((Number) rawRadius).floatValue();
            MethodHandle query = GRID_QUERY.get(grid.getClass());
            if (query == null) return EMPTY;
            Object raw = query.invoke(grid, loc, 400F + 2F * r, 400F + 2F * r);
            if (!(raw instanceof Iterator<?>)) return EMPTY;
            @SuppressWarnings("unchecked")
            Iterator<Object> it = (Iterator<Object>) raw;
            return it;
        } catch (Throwable failure) {
            return EMPTY;
        }
    }

    // ---------------------------------------------------------------- grid facts

    /** Live-grid geometry read through raw fields; no game getters are invoked here. */
    private static final class Geo {
        final Object grid;
        final float cell;
        final float offX;
        final float offY;
        final int width;
        final int height;
        /** Non-null only when CollisionGridPatch installed its FastGridState on this grid. */
        final FastGridState fastState;

        Geo(Object grid, float cell, float offX, float offY, int width, int height,
            FastGridState fastState) {
            this.grid = grid;
            this.cell = cell;
            this.offX = offX;
            this.offY = offY;
            this.width = width;
            this.height = height;
            this.fastState = fastState;
        }
    }

    /**
     * ClassValue cache: [0]=new(F cell), [1]=o00000(I offsetX), [2]=\u00f500000(I offsetY),
     * [3]=\u00d300000(I width), [4]=float(I height), [5]=io$ct$state (required).
     */
    private static final ClassValue<Field[]> GRID_FIELDS = new ClassValue<>() {
        @Override
        protected Field[] computeValue(Class<?> type) {
            if (!GRID.equals(type.getName())) return NO_FIELDS;
            try {
                Field cell = type.getDeclaredField("new");
                Field offX = type.getDeclaredField("o00000");
                Field offY = type.getDeclaredField("\u00f500000");
                Field width = type.getDeclaredField("\u00d300000");
                Field height = type.getDeclaredField("float");
                Field state = type.getDeclaredField(GRID_STATE_FIELD);
                if (state.getType() != FastGridState.class || Modifier.isStatic(state.getModifiers())) return NO_FIELDS;
                Field[] out = {cell, offX, offY, width, height, state};
                for (Field field : out) {
                    if (!field.trySetAccessible()) return NO_FIELDS;
                }
                return out;
            } catch (Throwable failure) {
                return NO_FIELDS;
            }
        }
    };

    private static Geo geography(Object ship) {
        try {
            Class<?> shipType = ship.getClass();
            EngineAccess engineAccess = ENGINE_ACCESS.get(shipType);
            if (engineAccess == NO_ENGINE) return null;
            Object engine = engineAccess.getInstance.invoke();
            if (engine == null || engine.getClass() != engineAccess.engineType) return null;
            Object grid = engineAccess.getAiGridMissiles.invoke(engine);
            if (grid == null) return null;
            Class<?> gridType = grid.getClass();
            if (gridType.getClassLoader() != shipType.getClassLoader()) return null;
            if (!GRID.equals(gridType.getName())) return null;
            Field[] fields = GRID_FIELDS.get(gridType);
            if (fields == NO_FIELDS) return null;
            float cell = fields[0].getFloat(grid);
            float offX = fields[1].getFloat(grid);
            float offY = fields[2].getFloat(grid);
            int width = fields[3].getInt(grid);
            int height = fields[4].getInt(grid);
            Object state = fields[5].get(grid);
            if (!Float.isFinite(cell) || !Float.isFinite(offX) || !Float.isFinite(offY)) return null;
            if (width <= 0 || height <= 0) return null;
            if (!(state instanceof FastGridState fastState)
                    || fastState.width() != width || fastState.height() != height) return null;
            return new Geo(grid, cell, offX, offY, width, height, fastState);
        } catch (Throwable failure) {
            return null;
        }
    }

    /** Positive runtime gate: the grid is patched and frozen, and geometry is the expected 300-cell grid. */
    private static boolean reuseGate(Geo geo) {
        return geo != null && geo.fastState != null && Float.compare(geo.cell, 300F) == 0
                && geo.width > 0 && geo.height > 0;
    }

    private static boolean geometryMatches(MissileCandidateRegistry.Snapshot snap, Geo geo) {
        return snap.grid == geo.grid
                && Float.compare(snap.cell, geo.cell) == 0
                && Float.compare(snap.offsetX, geo.offX) == 0
                && Float.compare(snap.offsetY, geo.offY) == 0
                && snap.width == geo.width && snap.height == geo.height;
    }

    // ---------------------------------------------------------------- small helpers

    private static boolean routeA() {
        try {
            return "always".equals(System.getProperty(MODE_PROPERTY));
        } catch (Throwable failure) {
            return false;
        }
    }

    private static Object location(Object entity) throws Throwable {
        if (entity == null) throw new NoSuchMethodException("null entity");
        EntityAccess access = ENTITY_ACCESS.get(entity.getClass());
        if (access.getLocation == null) throw new NoSuchMethodException("getLocation");
        Object loc = access.getLocation.invoke(entity);
        if (loc == null) throw new NoSuchFieldException("null location");
        return loc;
    }

    private static Field[] vectorFields(Object vector) {
        if (vector == null) return NO_FIELDS;
        return VECTOR_FIELDS.get(vector.getClass());
    }

    private static float vectorX(Object vector) throws ReflectiveOperationException {
        Field[] fields = vectorFields(vector);
        if (fields == NO_FIELDS) throw new NoSuchFieldException("Vector2f.x");
        return fields[0].getFloat(vector);
    }

    private static float vectorY(Object vector) throws ReflectiveOperationException {
        Field[] fields = vectorFields(vector);
        if (fields == NO_FIELDS) throw new NoSuchFieldException("Vector2f.y");
        return fields[1].getFloat(vector);
    }

    private static float radius(Object entity) throws Throwable {
        if (entity == null) throw new NoSuchMethodException("null entity");
        EntityAccess access = ENTITY_ACCESS.get(entity.getClass());
        if (access.getCollisionRadius == null) throw new NoSuchMethodException("getCollisionRadius");
        Object value = access.getCollisionRadius.invoke(entity);
        return ((Number) value).floatValue();
    }

    private static boolean finite(float v) {
        return Float.isFinite(v);
    }

    private static int[] clamp(int[] cells, int width, int height) {
        if (cells == null || cells.length < 4 || width <= 0 || height <= 0) return null;
        int x0 = Math.max(cells[0], 0);
        int x1 = Math.min(cells[1], width - 1);
        int y0 = Math.max(cells[2], 0);
        int y1 = Math.min(cells[3], height - 1);
        if (x0 > x1 || y0 > y1) return null;
        return new int[] {x0, x1, y0, y1};
    }
}
