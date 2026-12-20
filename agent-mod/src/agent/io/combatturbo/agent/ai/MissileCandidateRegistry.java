package io.combatturbo.agent.ai;

import io.combatturbo.agent.FastGridState;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-batch registry of missile candidate snapshots for one fighter wing (Item 3, Track B).
 *
 * <p>A WAVE1 leader publishes copies of the frozen FastGridState cells in its expanded
 * (clamped) rectangle, without running an expanded stock query. A later query for the leader or
 * a nearby wingman replays {@code E.G$o} over the copies: scan x-major / y-minor in that query's
 * own clamped rectangle and append each cell's occupants into a {@code LinkedHashSet}, so membership and
 * iteration order equal a vanilla {@code getCheckIterator} call on the live grid.
 *
 * <p>Thread model: the owner thread calls {@link #beginBatch()} before WAVE1 and
 * {@link #unpublish()} in its finally block; workers call {@link #publish} and {@link #find}.
 * Slots live in a lock-free {@code ConcurrentHashMap} keyed by object identity, and the epoch
 * is volatile, so a reader that misses an epoch check after a batch boundary falls back to the
 * stock iterator instead of observing a stale snapshot.
 *
 * <p>This class has no game-class dependency, so it can be unit tested with plain Java.
 */
public final class MissileCandidateRegistry {
    /** Collision grid cell size, matching {@code com.fs.starfarer.combat.E.G}'s {@code new} field. */
    public static final float CELL = 300F;
    /** Base query halo added to a ship's collision radius on each axis (half extent = 200 + r). */
    public static final float BASE_HALF = 200F;
    /** Minimum separation below which a wingman may reuse the leader's scan. */
    public static final float REUSE_RANGE = 350F;
    /** Extra width/height the leader requests on each axis: 2 * 350. */
    public static final float EXPAND = 700F;

    /** Identity-keyed by the raw wing object (M); lock-free reads for WAVE2 workers. */
    private static final ConcurrentHashMap<IdentityKey, Snapshot> SLOTS = new ConcurrentHashMap<>();
    private static volatile long EPOCH;

    private MissileCandidateRegistry() {
    }

    // ---------------------------------------------------------------- public lifecycle API

    /** Start a new batch: invalidate every previous snapshot and advance the epoch. */
    public static void beginBatch() {
        EPOCH++;
        SLOTS.clear();
    }

    /** End of batch / fault: drop every snapshot so any late reader falls back to vanilla. */
    public static void unpublish() {
        SLOTS.clear();
    }

    /** Epoch of the currently open batch. */
    public static long epoch() {
        return EPOCH;
    }

    // ---------------------------------------------------------------- runtime support

    /** Publish (or replace) the snapshot for a wing. Package use by the runtime only. */
    public static void publish(Snapshot snapshot) {
        if (snapshot == null || snapshot.wing == null) return;
        SLOTS.put(new IdentityKey(snapshot.wing), snapshot);
    }

    /** Latest snapshot for a wing, or null. Package use by the runtime only. */
    public static Snapshot find(Object wing) {
        if (wing == null) return null;
        return SLOTS.get(new IdentityKey(wing));
    }

    // ---------------------------------------------------------------- pure geometry helpers

    /**
     * Cell rectangle occupied by an entity at (x, y) with the given half extent.
     *
     * <p>Exact arithmetic of {@code E.G.getCheckIterator} and {@code E.G.addObject}: each bound
     * is {@code (int)(offset + (coordinate -/+ halfExtent) / cell)} with float arithmetic and
     * C-style truncation toward zero. {@code offsetX}/{@code offsetY} are E.G's {@code o00000}/
     * {@code \u00f500000} fields widened to float by the original bytecode. Inside the grid's
     * non-negative index range truncation equals floor; truncation is used so that even
     * out-of-grid coordinates match the stock code exactly.
     *
     * @return {@code [x0, x1, y0, y1]} inclusive cell indices
     */
    public static int[] cellRect(float x, float y, float halfExtent, float cell, float offsetX, float offsetY) {
        requireFinite(x, "x");
        requireFinite(y, "y");
        requireFinite(halfExtent, "halfExtent");
        requireFinite(cell, "cell");
        requireFinite(offsetX, "offsetX");
        requireFinite(offsetY, "offsetY");
        if (cell <= 0F) throw new IllegalArgumentException("cell must be positive");
        int x0 = (int) (offsetX + (x - halfExtent) / cell);
        int x1 = (int) (offsetX + (x + halfExtent) / cell);
        int y0 = (int) (offsetY + (y - halfExtent) / cell);
        int y1 = (int) (offsetY + (y + halfExtent) / cell);
        return new int[] {x0, x1, y0, y1};
    }

    /** Inclusive cell-rectangle intersection. Inverted or malformed rectangles never intersect. */
    public static boolean cellRectsIntersect(int[] a, int[] b) {
        if (a == null || b == null || a.length < 4 || b.length < 4) return false;
        if (a[0] > a[1] || a[2] > a[3] || b[0] > b[1] || b[2] > b[3]) return false;
        return a[0] <= b[1] && b[0] <= a[1] && a[2] <= b[3] && b[2] <= a[3];
    }

    /**
     * Wingman reuse gate. All comparisons are exact: the wingman radius must equal the radius
     * recorded in the snapshot; the leader/wingman separation must be below 350 and each axis
     * delta must fit within {@code 350 + rL - rW}. Non-finite or non-positive input fails closed.
     */
    public static boolean wingmanReuseAllowed(float dx, float dy, float distance, float rLeader,
                                              float rWing, float snapshotRWing) {
        if (!Float.isFinite(dx) || !Float.isFinite(dy) || !Float.isFinite(distance)
            || !Float.isFinite(rLeader) || !Float.isFinite(rWing) || !Float.isFinite(snapshotRWing)) {
            return false;
        }
        if (!(rLeader > 0F) || !(rWing > 0F)) return false;
        if (Float.compare(rWing, snapshotRWing) != 0) return false;
        if (!(distance < REUSE_RANGE)) return false;
        float margin = REUSE_RANGE + rLeader - rWing;
        return Math.abs(dx) <= margin && Math.abs(dy) <= margin;
    }

    // ---------------------------------------------------------------- testable model helpers

    /**
     * Build a snapshot without any game classes, unbounded model (no grid clamping).
     * See {@link #buildForTest(Object, Object, Object, float, float, float, float, float, float, Object[], float[], float[], float[], int, int)}.
     */
    public static Snapshot buildForTest(Object wing, Object leader, Object grid, float offsetX, float offsetY,
                                        float cell, float leaderX, float leaderY, float rLeader,
                                        Object[] missiles, float[] mx, float[] my, float[] mr) {
        return buildForTest(wing, leader, grid, offsetX, offsetY, cell, leaderX, leaderY, rLeader,
                missiles, mx, my, mr, 0, 0);
    }

    /**
     * Build a snapshot without any game classes.
     *
     * <p>The model simulates the real grid: objects are appended, in the supplied array order, to
     * every occupied cell inside the model grid (bounds {@code [0,width-1] x [0,height-1]}; pass
     * {@code width=height=0} for an unbounded model with no clamping). The snapshot records the
     * leader's expanded window: the cell rectangle of half extent {@code 200 + rLeader + 350} for
     * the leader at {@code (leaderX, leaderY)}, clamped to the model grid. The recorded cell table
     * holds a copy of each cell list in the window (x-major / y-minor), and {@code entries} holds
     * the objects of the window's stock scan order.
     */
    public static Snapshot buildForTest(Object wing, Object leader, Object grid, float offsetX, float offsetY,
                                        float cell, float leaderX, float leaderY, float rLeader,
                                        Object[] missiles, float[] mx, float[] my, float[] mr,
                                        int width, int height) {
        if (missiles == null || mx == null || my == null || mr == null) {
            throw new IllegalArgumentException("missile arrays required");
        }
        if (mx.length != missiles.length || my.length != missiles.length || mr.length != missiles.length) {
            throw new IllegalArgumentException("missile array length mismatch");
        }
        if (width < 0 || height < 0 || (width == 0) != (height == 0)) {
            throw new IllegalArgumentException("grid dimensions must both be 0 or both positive");
        }
        float halfL = BASE_HALF + rLeader + REUSE_RANGE;
        int[] lraw = cellRect(leaderX, leaderY, halfL, cell, offsetX, offsetY);
        int[] lrect = clampRect(lraw, width, height);
        int lx0, ly0, nx, ny;
        Object[][] cells;
        Entry[] entries;
        if (lrect == null) {
            lx0 = lraw[0];
            ly0 = lraw[2];
            nx = 0;
            ny = 0;
            cells = new Object[0][];
            entries = new Entry[0];
        } else {
            lx0 = lrect[0];
            ly0 = lrect[2];
            nx = lrect[1] - lx0 + 1;
            ny = lrect[3] - ly0 + 1;
            @SuppressWarnings("unchecked")
            ArrayList<Object>[] lists = new ArrayList[nx * ny];
            IdentityHashMap<Object, int[]> occupied = new IdentityHashMap<>();
            for (int i = 0; i < missiles.length; i++) {
                int[] occRaw = cellRect(mx[i], my[i], mr[i], cell, offsetX, offsetY);
                int[] occ = clampRect(occRaw, width, height);
                if (occ == null) continue;
                int[] prev = occupied.get(missiles[i]);
                if (prev == null) occupied.put(missiles[i], occ);
                for (int cx = occ[0]; cx <= occ[1]; cx++) {
                    for (int cy = occ[2]; cy <= occ[3]; cy++) {
                        if (cx < lx0 || cx >= lx0 + nx || cy < ly0 || cy >= ly0 + ny) continue;
                        int idx = (cx - lx0) * ny + (cy - ly0);
                        ArrayList<Object> list = lists[idx];
                        if (list == null) {
                            list = new ArrayList<>();
                            lists[idx] = list;
                        }
                        list.add(missiles[i]);
                    }
                }
            }
            cells = new Object[nx * ny][];
            for (int k = 0; k < cells.length; k++) {
                cells[k] = lists[k] == null ? null : lists[k].toArray();
            }
            // entries mirror the runtime publish: the stock scan of the L window, in E.G$o order.
            LinkedHashSet<Object> seen = new LinkedHashSet<>();
            for (int cx = lx0; cx < lx0 + nx; cx++) {
                for (int cy = ly0; cy < ly0 + ny; cy++) {
                    Object[] cellCopy = cells[(cx - lx0) * ny + (cy - ly0)];
                    if (cellCopy == null) continue;
                    for (Object o : cellCopy) seen.add(o);
                }
            }
            entries = new Entry[seen.size()];
            int k = 0;
            for (Object o : seen) {
                int[] occ = occupied.get(o);
                entries[k++] = new Entry(o, occ == null ? null : occ.clone());
            }
        }
        long epoch = EPOCH;
        return new Snapshot(epoch, wing, leader, grid, offsetX, offsetY, cell, width, height,
                lx0, ly0, nx, ny, leaderX, leaderY, rLeader, rLeader, entries, cells);
    }

    /**
     * Exact wingman filter used by tests: validate the reuse gate against the snapshot's
     * recorded geometry, then replay the stock query for the wingman's own cell rectangle.
     *
     * @return null when reuse is not allowed or the query rectangle is not inside the leader's
     *         captured window (caller must fall back to vanilla);
     *         an empty list when the query is valid and nothing matches
     */
    public static List<Object> filterForTest(Snapshot snap, float wingX, float wingY, float rWing) {
        if (snap == null) return null;
        if (!Float.isFinite(wingX) || !Float.isFinite(wingY) || !Float.isFinite(rWing) || !(rWing > 0F)) {
            return null;
        }
        float dx = wingX - snap.leaderX;
        float dy = wingY - snap.leaderY;
        float distance = (float) Math.sqrt((double) dx * (double) dx + (double) dy * (double) dy);
        if (!wingmanReuseAllowed(dx, dy, distance, snap.rLeader, rWing, snap.rWing)) return null;
        return orderedForQuery(snap, queryRect(snap, wingX, wingY, rWing));
    }

    /** Install a snapshot directly for tests. */
    public static void installForTest(Snapshot snap) {
        if (snap != null) publish(snap);
    }

    /** Clear all snapshots without touching the epoch (test cleanup). */
    public static void clearForTest() {
        SLOTS.clear();
    }

    // ---------------------------------------------------------------- query replay (runtime + tests)

    /**
     * Query cell rectangle for a ship at (x, y) with radius r: half extent = 200 + r, clamped to
     * the grid bounds recorded in the snapshot when they are non-zero.
     */
    public static int[] queryRect(Snapshot snap, float x, float y, float r) {
        int[] q = cellRect(x, y, BASE_HALF + r, snap.cell, snap.offsetX, snap.offsetY);
        if (snap.width > 0 && snap.height > 0) {
            q[0] = Math.max(q[0], 0);
            q[1] = Math.min(q[1], snap.width - 1);
            q[2] = Math.max(q[2], 0);
            q[3] = Math.min(q[3], snap.height - 1);
        }
        return q;
    }

    /**
     * Replay the exact stock query for a cell rectangle over the snapshot's cell copies.
     *
     * <p>Semantics match {@code E.G.getCheckIterator}: clamp the rectangle to the grid (if the
     * snapshot records grid bounds), scan cells x-major then y-minor, and add each cell's full
     * object list into a {@code LinkedHashSet} (insertion order, first occurrence wins). All
     * objects present in the cell lists are kept, including non-missile placeholders; the caller's
     * {@code instanceof Missile} check is unchanged.
     *
     * @return null when there is no snapshot or the rectangle is not covered by the snapshot's
     *         captured leader window (or the cell table is malformed): caller falls back to the
     *         stock iterator; an empty list when the rectangle is null/empty/inverted or matches
     *         nothing: a valid empty result
     */
    public static List<Object> orderedForQuery(Snapshot snap, int[] queryRectangle) {
        if (snap == null) return null;
        if (queryRectangle == null || queryRectangle.length < 4) return Collections.emptyList();
        int x0 = queryRectangle[0];
        int x1 = queryRectangle[1];
        int y0 = queryRectangle[2];
        int y1 = queryRectangle[3];
        if (snap.width > 0 && snap.height > 0) {
            x0 = Math.max(x0, 0);
            x1 = Math.min(x1, snap.width - 1);
            y0 = Math.max(y0, 0);
            y1 = Math.min(y1, snap.height - 1);
        }
        if (x0 > x1 || y0 > y1) return Collections.emptyList();
        if (snap.nx <= 0 || snap.ny <= 0 || snap.cellCopies == null
            || (snap.cellCopies != FastGridState.EMPTY_RECT && snap.cellCopies.length != (long) snap.nx * snap.ny)) {
            return null;
        }
        if (x0 < snap.lx0 || x1 > snap.lx0 + snap.nx - 1 || y0 < snap.ly0 || y1 > snap.ly0 + snap.ny - 1) {
            return null;
        }
        if (!snap.hasAny || snap.cellCopies == FastGridState.EMPTY_RECT) return Collections.emptyList();
        LinkedHashSet<Object> set = null;
        Object first = null;
        boolean haveFirst = false;
        int nonEmptyCells = 0;
        for (int cx = x0; cx <= x1; cx++) {
            int row = (cx - snap.lx0) * snap.ny;
            for (int cy = y0; cy <= y1; cy++) {
                Object[] cell = snap.cellCopies[row + (cy - snap.ly0)];
                if (cell == null || cell.length == 0) continue;
                nonEmptyCells++;
                if (set == null) {
                    if (nonEmptyCells == 1 && cell.length == 1) {
                        first = cell[0];
                        haveFirst = true;
                        continue;
                    }
                    set = new LinkedHashSet<>();
                    if (haveFirst) set.add(first);
                }
                for (Object o : cell) set.add(o);
            }
        }
        if (set == null) {
            return haveFirst ? Collections.singletonList(first) : Collections.emptyList();
        }
        return new ArrayList<>(set);
    }

    /**
     * Filter snapshot entries by a query cell rectangle. Delegates to {@link #orderedForQuery},
     * so the result is in stock E.G order, or null when the rectangle is outside the captured
     * window.
     */
    public static List<Object> filterEntries(Snapshot snap, int[] queryRect) {
        return orderedForQuery(snap, queryRect);
    }

    private static int[] clampRect(int[] r, int width, int height) {
        if (r == null || r.length < 4) return null;
        int x0 = r[0], x1 = r[1], y0 = r[2], y1 = r[3];
        if (width > 0 && height > 0) {
            x0 = Math.max(x0, 0);
            x1 = Math.min(x1, width - 1);
            y0 = Math.max(y0, 0);
            y1 = Math.min(y1, height - 1);
        }
        if (x0 > x1 || y0 > y1) return null;
        return new int[] {x0, x1, y0, y1};
    }

    private static void requireFinite(float v, String name) {
        if (!Float.isFinite(v)) throw new IllegalArgumentException(name + " must be finite");
    }

    /** ConcurrentHashMap key with System.identityHashCode + reference equality semantics. */
    private static final class IdentityKey {
        private final Object referent;
        private final int hash;

        IdentityKey(Object referent) {
            this.referent = referent;
            this.hash = System.identityHashCode(referent);
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof IdentityKey && ((IdentityKey) other).referent == referent;
        }
    }

    // ---------------------------------------------------------------- model types

    /** One candidate missile with the cell rectangle it occupied when the snapshot was built. */
    public static final class Entry {
        /** Strong reference to the missile; the snapshot is dropped at batch end. */
        public final Object missile;
        /** Inclusive cell rectangle {@code [x0, x1, y0, y1]} at snapshot time (may be null in tests). */
        public final int[] cells;

        public Entry(Object missile, int[] cells) {
            this.missile = missile;
            this.cells = cells;
        }
    }

    /**
     * Immutable snapshot for one wing.
     *
     * <p>{@code lx0, ly0, nx, ny} describe the captured leader window (cell indices x-major /
     * y-minor, clamped to the grid). {@code cellCopies} is the empty-rectangle sentinel or a flat table of length {@code nx * ny}:
     * slot {@code (cx - lx0) * ny + (cy - ly0)} is a {@code Object[]} copy of that cell's list
     * (in add order), or null for an empty cell. {@code entries} is kept for compatibility and
     * diagnostics. The {@code width}/{@code height} fields are package-private grid dimensions
     * used to clamp query rectangles; 0 means unbounded (test snapshots).
     */
    public static final class Snapshot {
        public final long epoch;
        public final Object wing;
        public final Object leader;
        public final Object grid;
        public final float offsetX;
        public final float offsetY;
        public final float cell;
        public final float leaderX;
        public final float leaderY;
        public final float rLeader;
        public final float rWing;
        public final Entry[] entries;
        public final int lx0;
        public final int ly0;
        public final int nx;
        public final int ny;
        public final Object[][] cellCopies;
        /** True when at least one captured (or test-built) cell copy has an element. */
        public final boolean hasAny;
        final int width;
        final int height;

        Snapshot(long epoch, Object wing, Object leader, Object grid, float offsetX, float offsetY, float cell,
                 int width, int height, int lx0, int ly0, int nx, int ny,
                 float leaderX, float leaderY, float rLeader, float rWing,
                 Entry[] entries, Object[][] cellCopies) {
            this(epoch, wing, leader, grid, offsetX, offsetY, cell, width, height, lx0, ly0, nx, ny,
                    leaderX, leaderY, rLeader, rWing, entries, cellCopies, anyCell(cellCopies));
        }

        Snapshot(long epoch, Object wing, Object leader, Object grid, float offsetX, float offsetY, float cell,
                 int width, int height, int lx0, int ly0, int nx, int ny,
                 float leaderX, float leaderY, float rLeader, float rWing,
                 Entry[] entries, Object[][] cellCopies, boolean hasAny) {
            this.epoch = epoch;
            this.wing = wing;
            this.leader = leader;
            this.grid = grid;
            this.offsetX = offsetX;
            this.offsetY = offsetY;
            this.cell = cell;
            this.width = width;
            this.height = height;
            this.lx0 = lx0;
            this.ly0 = ly0;
            this.nx = nx;
            this.ny = ny;
            this.leaderX = leaderX;
            this.leaderY = leaderY;
            this.rLeader = rLeader;
            this.rWing = rWing;
            this.entries = entries == null ? new Entry[0] : entries;
            this.cellCopies = cellCopies == null ? new Object[0][] : cellCopies;
            this.hasAny = hasAny;
        }

        private static boolean anyCell(Object[][] cellCopies) {
            if (cellCopies == null) return false;
            for (Object[] cell : cellCopies) {
                if (cell != null && cell.length > 0) return true;
            }
            return false;
        }
    }
}
