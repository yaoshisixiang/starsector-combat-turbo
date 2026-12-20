package io.combatturbo.agent;

import static io.combatturbo.agent.TrackBTestSupport.*;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import com.fs.starfarer.api.combat.CollisionGridAPI;
import org.lwjgl.util.vector.Vector2f;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import static org.objectweb.asm.Opcodes.*;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import io.combatturbo.agent.ai.MissileCandidateRegistry;
import io.combatturbo.agent.ai.MissileCandidateRuntime;
import io.combatturbo.agent.ai.WaveContext;

/**
 * Item 3 offline verification: cell-rect subset equivalence for the +700F expanded leader scan,
 * wingman reuse-gate counterexamples, empty/invalid/epoch invalidation behavior, Route A/B property
 * gating, read-only AI phase flag contract, and bytecode assertions on FighterAI after
 * FighterMissileSquadCachePatch (alone and composed with the Item 2 race-guard patch in both orders).
 * args[0] = starsector-core dir, args[1] = expected profile (RC8|RC10).
 */
public final class Item3MissileCacheTest {
    private static final String ITER_DESC = "(Ljava/lang/Object;)Ljava/util/Iterator;";
    private static final String RUNTIME = "io/combatturbo/agent/ai/MissileCandidateRuntime";
    private static final String GRID = "com/fs/starfarer/combat/E/G";

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && "--grid-child".equals(args[0])) {
            realGridChild(VersionProfile.valueOf(args[1]));
            return;
        }
        ok(args.length >= 2, "usage: Item3MissileCacheTest <coreDir> <RC8|RC10>");
        ClassLoader loader = ClassLoader.getSystemClassLoader();
        VersionProfile profile = VersionProfile.detect(loader);
        eq(profile.name(), args[1], "VersionProfile.detect(system loader) must match expected slot");

        enabledFlagTest();
        subsetEquivalenceTest();
        counterexamplesTest();
        emptyInvalidEpochTest();
        fastPathAndOrderingTest();
        concurrentIdentityTest();
        nonEmptySnapshotTest();
        routeABTest();
        freezeFlagTest();
        bytecodeTest(loader, profile);
        realGridTest(loader, profile);
        System.out.println("PASS Item3 " + profile.name() + " all sections (enabled flag, subset model, counterexamples, empty/invalid, fast path/order, concurrent identity, non-empty snapshot, route A/B, freeze flag, bytecode+composition)");
    }

    // ------------------------------------------------------------------ enabled flag

    private static void enabledFlagTest() {
        ok(!FighterMissileSquadCachePatch.isApplied(ClassLoader.getSystemClassLoader()), "ENABLED defaults to false before the production patch is applied");
        Iterator<Object> it = MissileCandidateRuntime.iterator(new Object());
        ok(it != null && !it.hasNext(), "disabled runtime falls back to an empty safe iterator");
        MissileCandidateRuntime.publishIfRouteA(new Object());
        ok(MissileCandidateRegistry.find(new Object()) == null, "disabled runtime never publishes a snapshot");
        System.out.println("PASS Item3 uncommitted runtime: entry points fall back safely");
    }

    // ------------------------------------------------------------------ subset equivalence

    private static void subsetEquivalenceTest() {
        crossCellOrderCounterexample();
        Random rnd = new Random(0x3007C0DE);
        int snapshots = 0, queries = 0, entriesChecked = 0, nonEmpty = 0, fallbacks = 0, emptyValid = 0, bounded = 0;
        float[] offsets = {0F, 0.5F, 1F, 2.5F, -1F};
        for (int s = 0; s < 160; s++) {
            boolean useGrid = (s % 5) == 4;
            float cell = 300F;
            float rL = 5F + rnd.nextInt(80);
            float offX = offsets[rnd.nextInt(offsets.length)], offY = offsets[rnd.nextInt(offsets.length)];
            int w = 0, h = 0;
            float leaderX, leaderY;
            if (useGrid) {
                // bounded grid: 40..159 cells a side, leader anywhere (including outside the grid on purpose)
                w = 40 + rnd.nextInt(120);
                h = 40 + rnd.nextInt(120);
                leaderX = (rnd.nextFloat() * 1.2F - 0.1F) * w * cell;
                leaderY = (rnd.nextFloat() * 1.2F - 0.1F) * h * cell;
                bounded++;
            } else {
                leaderX = (rnd.nextFloat() * 2 - 1) * 3000F;
                leaderY = (rnd.nextFloat() * 2 - 1) * 3000F;
            }
            int n = rnd.nextInt(41);
            Object[] missiles = new Object[n];
            float[] mx = new float[n], my = new float[n], mr = new float[n];
            float half = 200F + rL + 350F + 200F; // expanded scan half extent + float/rounding margin
            RefGrid ref = new RefGrid(cell, offX, offY, w, h);
            for (int i = 0; i < n; i++) {
                missiles[i] = new Object();
                mx[i] = leaderX + (rnd.nextFloat() * 2 - 1) * half;
                my[i] = leaderY + (rnd.nextFloat() * 2 - 1) * half;
                mr[i] = rnd.nextFloat() * 80F;
                ref.add(missiles[i], mx[i], my[i], mr[i]);
            }
            Object wing = new Object(), leader = new Object(), grid = new Object();
            MissileCandidateRegistry.Snapshot snap = useGrid
                    ? MissileCandidateRegistry.buildForTest(wing, leader, grid, offX, offY, cell,
                            leaderX, leaderY, rL, missiles, mx, my, mr, w, h)
                    : MissileCandidateRegistry.buildForTest(wing, leader, grid, offX, offY, cell,
                            leaderX, leaderY, rL, missiles, mx, my, mr);
            snapshots++;
            // Snapshot window must be the leader's expanded cell rect: half extent 200 + rL + 350 = +700F total width.
            float halfL = 200F + rL + 350F;
            int[] lraw = refCellRect(leaderX, leaderY, halfL, cell, offX, offY);
            int[] lrect = refClamp(lraw, w, h);
            if (lrect != null && (lrect[0] > lrect[1] || lrect[2] > lrect[3])) lrect = null; // clamped empty -> no window
            if (lrect == null) {
                eq(snap.nx, 0, "outside-grid leader window has nx=0");
                eq(snap.ny, 0, "outside-grid leader window has ny=0");
            } else {
                eq(snap.lx0, lrect[0], "window lx0 (snapshot " + s + ")");
                eq(snap.ly0, lrect[2], "window ly0 (snapshot " + s + ")");
                eq(snap.nx, lrect[1] - lrect[0] + 1, "window nx (snapshot " + s + ")");
                eq(snap.ny, lrect[3] - lrect[2] + 1, "window ny (snapshot " + s + ")");
            }
            // The window really is wider than the leader's plain query by 700F: check raw cell rects when unclamped.
            int[] plain = refCellRect(leaderX, leaderY, 200F + rL, cell, offX, offY);
            ok(lraw[0] <= plain[0] && lraw[1] >= plain[1] && lraw[2] <= plain[2] && lraw[3] >= plain[3],
                    "expanded window contains the leader's plain query rect");
            for (int q = 0; q < 4; q++) {
                float rW = (q < 2) ? rL : (5F + rnd.nextInt(80));
                float margin = 350F + rL - rW;
                float dx = 0F, dy = 0F, distance = 0F;
                if (margin > 0F && rnd.nextInt(5) != 0) {
                    // allowed wingman candidate: inside the margin box and distance < 350 (retry a few times)
                    boolean found = false;
                    for (int tries = 0; tries < 500; tries++) {
                        dx = (rnd.nextFloat() * 2 - 1) * margin;
                        dy = (rnd.nextFloat() * 2 - 1) * margin;
                        distance = (float) Math.sqrt((double) dx * dx + (double) dy * dy);
                        if (distance < 350F) { found = true; break; }
                    }
                    if (!found) { dx = 0F; dy = 0F; distance = 0F; }
                } else {
                    // arbitrary wingman (may or may not pass the reuse gate)
                    dx = (rnd.nextFloat() * 2 - 1) * 400F;
                    dy = (rnd.nextFloat() * 2 - 1) * 400F;
                    distance = (float) Math.sqrt((double) dx * dx + (double) dy * dy);
                }
                float wx = leaderX + dx, wy = leaderY + dy;
                boolean allowed = refReuseAllowed(dx, dy, distance, rL, rW, rL);
                List<Object> actual = MissileCandidateRegistry.filterForTest(snap, wx, wy, rW);
                if (!allowed) {
                    ok(actual == null, "gate rejection falls back (null) for snapshot " + s + " q " + q);
                    fallbacks++;
                    continue;
                }
                // Gate allowed: the wingman's query rect (half = 200 + rW) is inside the leader window.
                ok(200F + rW + Math.abs(dx) <= halfL && 200F + rW + Math.abs(dy) <= halfL,
                        "allowed wingman query rect fits in the +350F-per-side window (snapshot " + s + ")");
                int[] qraw = refCellRect(wx, wy, 200F + rW, cell, offX, offY);
                int[] qc = refClamp(qraw, w, h);
                if (qc == null || qc[0] > qc[1] || qc[2] > qc[3]) {
                    ok(actual != null && actual.isEmpty(), "empty clamped query returns valid empty list (snapshot " + s + ")");
                    emptyValid++;
                    queries++;
                    continue;
                }
                List<Object> expected = ref.query(wx, wy, rW);
                ok(actual != null, "allowed wingman with non-empty query must not fall back (snapshot " + s + " q " + q + ")");
                eq(actual.size(), expected.size(), "wingman candidate count == independent E.G reference (snapshot " + s + " q " + q + ")");
                for (int i = 0; i < expected.size(); i++) {
                    ok(actual.get(i) == expected.get(i), "wingman candidate identity/order at " + i
                            + " == independent E.G reference (snapshot " + s + " q " + q + ")");
                }
                // filterEntries must delegate to the exact same E.G replay.
                List<Object> entries = MissileCandidateRegistry.filterEntries(snap, refClamp(qraw, w, h));
                eq(entries, actual, "filterEntries delegates to orderedForQuery (snapshot " + s + " q " + q + ")");
                if (!expected.isEmpty()) nonEmpty++; else emptyValid++;
                entriesChecked += expected.size();
                queries++;
            }
        }
        ok(nonEmpty > 0 && emptyValid > 0 && fallbacks > 0 && bounded > 0, "random coverage: non-empty, empty, gate fallbacks and bounded grids all exercised");
        System.out.println("PASS Item3 subset: " + queries + " wingman queries over " + snapshots + " random snapshots (" + bounded
                + " bounded grids, " + entriesChecked + " candidate hits, " + nonEmpty + " non-empty, " + emptyValid
                + " valid-empty, " + fallbacks + " gate fallbacks); output == independent E.G reference (cell table x-outer/y-inner scan,"
                + " LinkedHashSet dedupe, per-cell insertion order)");
    }

    /**
     * Deterministic counterexample where the old "filter the leader's L-order entries by W's cell rect" model
     * gives [C, B] while the stock E.G order for W's own query gives [B, C].
     */
    private static void crossCellOrderCounterexample() {
        float cell = 300F, offX = 10F, offY = 10F, lx = 1000F, ly = 1000F, rL = 10F, rW = 10F;
        Object B = new Object(), C = new Object();
        Object[] ms = {B, C};
        float[] mx = {700F, 680F}, my = {700F, 1050F}, mr = {10F, 100F};
        int[] bc = refCellRect(700F, 700F, 10F, cell, offX, offY);
        int[] cc = refCellRect(680F, 1050F, 100F, cell, offX, offY);
        eq(java.util.Arrays.toString(bc), "[12, 12, 12, 12]", "B occupies cell (12,12)");
        eq(java.util.Arrays.toString(cc), "[11, 12, 13, 13]", "C occupies cells (11..12, 13)");
        MissileCandidateRegistry.Snapshot snap = MissileCandidateRegistry.buildForTest(new Object(), new Object(), new Object(),
                offX, offY, cell, lx, ly, rL, ms, mx, my, mr);
        // W at the leader position, rW = rL: W's own query rect is cells (12..14, 12..14).
        int[] wq = refCellRect(lx, ly, 200F + rW, cell, offX, offY);
        eq(java.util.Arrays.toString(wq), "[12, 14, 12, 14]", "W query rect cells (12..14, 12..14)");
        List<Object> actual = MissileCandidateRegistry.filterForTest(snap, lx, ly, rW);
        ok(actual != null && actual.size() == 2, "counterexample wingman is allowed and returns 2 candidates");
        ok(actual.get(0) == B && actual.get(1) == C, "E.G order is [B, C]: x=12 scans (12,12)=B before (12,13)=C");
        // Legacy model: scan the leader's L window (cells 11..15 x 11..15) in L order and keep entries intersecting W's rect.
        RefGrid legacy = new RefGrid(cell, offX, offY, 0, 0);
        legacy.add(B, 700F, 700F, 10F);
        legacy.add(C, 680F, 1050F, 100F);
        int[] lraw = refCellRect(lx, ly, 200F + rL + 350F, cell, offX, offY);
        LinkedHashSet<Object> set = new LinkedHashSet<>();
        for (int cx = lraw[0]; cx <= lraw[1]; cx++)
            for (int cy = lraw[2]; cy <= lraw[3]; cy++)
                for (Object o : legacy.cellList(cx, cy))
                    if (intersects(legacy.cellRect(o), wq)) set.add(o);
        List<Object> oldOrder = new ArrayList<>(set);
        ok(oldOrder.size() == 2 && oldOrder.get(0) == C && oldOrder.get(1) == B,
                "the old L-order filter model would return [C, B] (counterexample demonstrates why E.G replay is required)");
        System.out.println("PASS Item3 cross-cell counterexample: leader(1000,1000,r10) offset(10,10) cell300, B(700,700,r10) then "
                + "C(680,1050,r100); W query (12..14,12..14) -> E.G [B, C] vs old L-order filter [C, B]");
    }

    private static boolean intersects(int[] a, int[] b) {
        return a[0] <= b[1] && b[0] <= a[1] && a[2] <= b[3] && b[2] <= a[3];
    }

    // ---- independent vanilla E.G model (does not call the production implementation) ----

    private static int[] refCellRect(float x, float y, float halfExtent, float cell, float offX, float offY) {
        int x0 = (int) (offX + (x - halfExtent) / cell);
        int x1 = (int) (offX + (x + halfExtent) / cell);
        int y0 = (int) (offY + (y - halfExtent) / cell);
        int y1 = (int) (offY + (y + halfExtent) / cell);
        return new int[] {x0, x1, y0, y1};
    }

    private static int[] refClamp(int[] r, int width, int height) {
        if (r == null) return null;
        int x0 = r[0], x1 = r[1], y0 = r[2], y1 = r[3];
        if (width > 0 && height > 0) {
            x0 = Math.max(x0, 0);
            x1 = Math.min(x1, width - 1);
            y0 = Math.max(y0, 0);
            y1 = Math.min(y1, height - 1);
        }
        return new int[] {x0, x1, y0, y1};
    }

    private static boolean refReuseAllowed(float dx, float dy, float distance, float rL, float rW, float snapRW) {
        if (!Float.isFinite(dx) || !Float.isFinite(dy) || !Float.isFinite(distance)
                || !Float.isFinite(rL) || !Float.isFinite(rW) || !Float.isFinite(snapRW)) return false;
        if (!(rL > 0F) || !(rW > 0F)) return false;
        if (Float.compare(rW, snapRW) != 0) return false;
        if (!(distance < 350F)) return false;
        float margin = 350F + rL - rW;
        return Math.abs(dx) <= margin && Math.abs(dy) <= margin;
    }

    /**
     * Independent model of the stock E.G grid: objects are appended to every cell of their occupied cell
     * rectangle (clamped to the grid when bounded); getCheckIterator scans x-major/y-minor and collects
     * into a LinkedHashSet.
     */
    private static final class RefGrid {
        final float cell, offX, offY;
        final int width, height;
        final Map<Long, List<Object>> cells = new HashMap<>();
        final java.util.IdentityHashMap<Object, int[]> rects = new java.util.IdentityHashMap<>();

        RefGrid(float cell, float offX, float offY, int width, int height) {
            this.cell = cell;
            this.offX = offX;
            this.offY = offY;
            this.width = width;
            this.height = height;
        }

        static long key(int cx, int cy) {
            return ((long) cx << 32) | (cy & 0xffffffffL);
        }

        void add(Object o, float x, float y, float r) {
            int[] occ = refClamp(refCellRect(x, y, r, cell, offX, offY), width, height);
            if (occ == null || occ[0] > occ[1] || occ[2] > occ[3]) return;
            rects.put(o, occ);
            for (int cx = occ[0]; cx <= occ[1]; cx++)
                for (int cy = occ[2]; cy <= occ[3]; cy++)
                    cells.computeIfAbsent(key(cx, cy), k -> new ArrayList<>()).add(o);
        }

        int[] cellRect(Object o) {
            return rects.get(o).clone();
        }

        List<Object> cellList(int cx, int cy) {
            List<Object> l = cells.get(key(cx, cy));
            return l == null ? List.of() : l;
        }

        List<Object> query(float x, float y, float r) {
            int[] q = refClamp(refCellRect(x, y, 200F + r, cell, offX, offY), width, height);
            if (q == null || q[0] > q[1] || q[2] > q[3]) return List.of();
            LinkedHashSet<Object> set = new LinkedHashSet<>();
            for (int cx = q[0]; cx <= q[1]; cx++)
                for (int cy = q[2]; cy <= q[3]; cy++)
                    set.addAll(cellList(cx, cy));
            return new ArrayList<>(set);
        }
    }

    // ------------------------------------------------------------------ counterexamples / gate rows

    private static void counterexamplesTest() {
        // rL=10, rW=200: margin = 350+10-200 = 160; dx=200,dy=200, dist=282.84 < 350 but |dx|>margin => false.
        float dist = (float) Math.sqrt(200.0 * 200.0 + 200.0 * 200.0);
        ok(dist < 350F, "counterexample distance still below 350 (control)");
        ok(!MissileCandidateRegistry.wingmanReuseAllowed(200F, 200F, dist, 10F, 200F, 200F),
                "rL=10 rW=200 dx=200 dy=200 dist=282.84<350 must be rejected by the 350+rL-rW margin (160)");
        // r_W mismatch: snapshot recorded 10, wingman radius 50 => false even at zero distance.
        ok(!MissileCandidateRegistry.wingmanReuseAllowed(0F, 0F, 0F, 10F, 50F, 10F), "r_W mismatch must be rejected");
        // Positive control: dx=160, dy=100 => allowed with margin 160 and dist 188.68 < 350.
        ok(MissileCandidateRegistry.wingmanReuseAllowed(160F, 100F, 188.68F, 10F, 200F, 200F), "exact margin boundary allowed (dx=160)");
        ok(!MissileCandidateRegistry.wingmanReuseAllowed(160.01F, 0F, 160.01F, 10F, 200F, 200F), "beyond margin rejected");
        // Equality boundary and 350 boundary.
        ok(MissileCandidateRegistry.wingmanReuseAllowed(0F, 0F, 349.9F, 10F, 10F, 10F), "dist<350 allowed when radii equal");
        ok(!MissileCandidateRegistry.wingmanReuseAllowed(0F, 0F, 350F, 10F, 10F, 10F), "dist==350 rejected (strict <)");
        // Non-finite / non-positive inputs fail closed.
        ok(!MissileCandidateRegistry.wingmanReuseAllowed(Float.NaN, 0F, 0F, 10F, 10F, 10F), "NaN dx rejected");
        ok(!MissileCandidateRegistry.wingmanReuseAllowed(0F, 0F, Float.POSITIVE_INFINITY, 10F, 10F, 10F), "Infinite distance rejected");
        ok(!MissileCandidateRegistry.wingmanReuseAllowed(0F, 0F, 0F, 0F, 10F, 10F), "non-positive rLeader rejected");
        ok(!MissileCandidateRegistry.wingmanReuseAllowed(0F, 0F, 0F, 10F, 0F, 10F), "non-positive rWing rejected");

        // filterForTest with mismatched wingman radius -> null (fallback).
        Object[] ships = {new Object(), new Object()};
        float[] mx = {100F, 1300F}, my = {100F, 100F}, mr = {10F, 10F};
        MissileCandidateRegistry.Snapshot snap = MissileCandidateRegistry.buildForTest(new Object(), new Object(), new Object(),
                0F, 0F, 300F, 100F, 100F, 10F, ships, mx, my, mr);
        ok(MissileCandidateRegistry.filterForTest(snap, 100F, 100F, 10F) != null, "matching rWing returns a list");
        ok(MissileCandidateRegistry.filterForTest(snap, 100F, 100F, 50F) == null, "r_W mismatch in filterForTest returns null");
        ok(MissileCandidateRegistry.filterForTest(snap, 100F, 100F, 0F) == null, "non-positive rWing returns null");
        ok(MissileCandidateRegistry.filterForTest(snap, 100F, 100F, Float.NaN) == null, "NaN rWing returns null");
        ok(MissileCandidateRegistry.filterForTest(snap, Float.NaN, 100F, 10F) == null, "NaN wing position returns null");
        // Cell-rect helpers: exact boundary + negative coords + inverted rects.
        int[] a = MissileCandidateRegistry.cellRect(0F, 0F, 200F, 300F, 0F, 0F); // [-1,0,-1,0] by truncation
        eq(a[0], 0, "cellRect truncation: (0-200)/300 = -0.666 -> 0 (truncation toward zero, stock semantics)");
        eq(a[1], 0, "cellRect x1");
        eq(MissileCandidateRegistry.cellRect(300F, 300F, 0F, 300F, 0F, 0F)[0], 1, "cell boundary x=300 -> cell 1");
        eq(MissileCandidateRegistry.cellRect(-300F, -300F, 0F, 300F, 0F, 0F)[0], -1, "negative boundary -300 -> cell -1");
        ok(!MissileCandidateRegistry.cellRectsIntersect(new int[] {2, 1, 0, 0}, new int[] {0, 5, 0, 5}), "inverted rect never intersects");
        ok(!MissileCandidateRegistry.cellRectsIntersect(null, new int[] {0, 1, 0, 1}), "null rect never intersects");
        ok(MissileCandidateRegistry.cellRectsIntersect(new int[] {0, 2, 0, 2}, new int[] {2, 4, 2, 4}), "corner-touching rects intersect");
        ok(!MissileCandidateRegistry.cellRectsIntersect(new int[] {0, 1, 0, 1}, new int[] {2, 4, 2, 4}), "disjoint rects do not intersect");
        System.out.println("PASS Item3 counterexamples: rL=10,rW=200 margin=160 rejects (dx=200,dy=200,dist=282.84<350); r_W mismatch rejects; "
                + "boundary dx=160 / dist=350 exact; NaN/Inf/non-positive fail closed; filterForTest null on invalid, cellRect truncation/boundary rows exact");
    }

    // ------------------------------------------------------------------ empty / invalid / epoch

    private static void emptyInvalidEpochTest() {
        Object wing = new Object(), leader = new Object(), grid = new Object();
        float[] none = new float[0];
        MissileCandidateRegistry.Snapshot empty = MissileCandidateRegistry.buildForTest(wing, leader, grid, 0F, 0F, 300F, 0F, 0F, 10F,
                new Object[0], none, none, none);
        List<Object> r = MissileCandidateRegistry.filterForTest(empty, 0F, 0F, 10F);
        ok(r != null && r.isEmpty(), "empty valid snapshot returns empty list, not null");
        ok(MissileCandidateRegistry.filterForTest(null, 0F, 0F, 10F) == null, "uncached (null snapshot) returns null fallback");
        // beyond reuse gate -> null.
        ok(MissileCandidateRegistry.filterForTest(empty, 400F, 0F, 10F) == null, "distance >= 350 returns null fallback");

        // orderedForQuery: rectangle outside the captured leader window -> null (vanilla fallback);
        // empty/inverted rectangle -> valid empty list; rectangle inside the window -> list.
        int[] outRect = new int[] {empty.lx0 - 1, empty.lx0 - 1, empty.ly0, empty.ly0};
        ok(MissileCandidateRegistry.orderedForQuery(empty, outRect) == null,
                "query rect outside captured window returns null");
        ok(MissileCandidateRegistry.filterEntries(empty, outRect) == null,
                "filterEntries delegates: outside window -> null");
        List<Object> inverted = MissileCandidateRegistry.orderedForQuery(empty,
                new int[] {empty.lx0, empty.lx0 - 1, empty.ly0, empty.ly0});
        ok(inverted != null && inverted.isEmpty(), "inverted query rect returns valid empty list");
        List<Object> nullRect = MissileCandidateRegistry.orderedForQuery(empty, null);
        ok(nullRect != null && nullRect.isEmpty(), "null query rect returns valid empty list");
        ok(MissileCandidateRegistry.orderedForQuery(empty, new int[] {empty.lx0, empty.lx0, empty.ly0, empty.ly0}) != null,
                "window-covering rect inside window returns a list (possibly empty)");

        // Window entirely outside a bounded grid: nx=ny=0; an in-grid (clamped non-empty) query rect falls back (null),
        // while a clamped-empty query yields the valid empty result.
        float[] zeroF = new float[0];
        MissileCandidateRegistry.Snapshot outsideWin = MissileCandidateRegistry.buildForTest(wing, leader, grid,
                0F, 0F, 300F, 5000F, 5000F, 10F, new Object[0], zeroF, zeroF, zeroF, 10, 10);
        eq(outsideWin.nx, 0, "leader window outside the bounded grid has nx=0");
        eq(outsideWin.ny, 0, "leader window outside the bounded grid has ny=0");
        ok(MissileCandidateRegistry.orderedForQuery(outsideWin, new int[] {0, 0, 0, 0}) == null,
                "empty window + in-grid query rect -> null fallback");
        List<Object> clampedEmpty = MissileCandidateRegistry.filterForTest(outsideWin, 5000F, 5000F, 10F);
        ok(clampedEmpty != null && clampedEmpty.isEmpty(), "clamped-empty wingman query -> valid empty list, not null");

        // Registry lifecycle, epoch bump and leader change.
        MissileCandidateRegistry.beginBatch();
        long e0 = MissileCandidateRegistry.epoch();
        MissileCandidateRegistry.installForTest(empty);
        ok(MissileCandidateRegistry.find(wing) == empty, "installed snapshot found by wing identity");
        // Snapshots are stamped with the epoch open at build time; installForTest does not re-stamp.
        eq(empty.epoch, e0 - 1, "snapshot built before beginBatch keeps its old epoch");
        MissileCandidateRegistry.Snapshot fresh = MissileCandidateRegistry.buildForTest(wing, leader, grid,
                0F, 0F, 300F, 0F, 0F, 10F, new Object[0], none, none, none);
        eq(fresh.epoch, e0, "snapshot built in the open batch is stamped with the open batch epoch");
        MissileCandidateRegistry.installForTest(fresh);
        ok(MissileCandidateRegistry.find(wing) == fresh, "fresh snapshot installed for the open batch");
        eq(empty.leader, leader, "snapshot records leader identity");
        MissileCandidateRegistry.beginBatch();
        ok(MissileCandidateRegistry.epoch() > e0, "beginBatch bumps epoch");
        ok(MissileCandidateRegistry.find(wing) == null, "beginBatch drops the snapshot -> filter falls back");
        ok(MissileCandidateRegistry.filterForTest(MissileCandidateRegistry.find(wing), 0F, 0F, 10F) == null, "dropped snapshot -> null");
        // Leader handover: a new snapshot for the same wing with a different leader replaces it and is the only one found.
        Object leaderB = new Object();
        MissileCandidateRegistry.Snapshot snapB = MissileCandidateRegistry.buildForTest(wing, leaderB, grid, 0F, 0F, 300F, 0F, 0F, 10F,
                new Object[0], none, none, none);
        MissileCandidateRegistry.installForTest(snapB);
        ok(MissileCandidateRegistry.find(wing) == snapB && snapB.leader == leaderB, "leader handover replaces snapshot; registry holds new leader only");
        ok(snapB.leader != empty.leader, "old leader identity differs from new snapshot leader");
        MissileCandidateRegistry.installForTest(null);
        ok(MissileCandidateRegistry.find(wing) == snapB, "installForTest(null) is a no-op");
        MissileCandidateRegistry.unpublish();
        ok(MissileCandidateRegistry.find(wing) == null, "unpublish drops snapshots");
        MissileCandidateRegistry.clearForTest();
        System.out.println("PASS Item3 empty/invalid/epoch: 0-entry snapshot -> empty list; null snapshot/distance>=350 -> null; "
                + "beginBatch bumps epoch and drops snapshot; leader handover replaces snapshot (identity fallback inside runtime not exercised offline); "
                + "unpublish/clearForTest drop snapshots; installForTest(null) no-op");
    }

    // ------------------------------------------------------------------ fast path / exact order

    private static void fastPathAndOrderingTest() {
        Object wing = new Object(), leader = new Object(), grid = new Object();
        float[] none = new float[0];
        MissileCandidateRegistry.Snapshot empty = MissileCandidateRegistry.buildForTest(
                wing, leader, grid, 0F, 0F, 300F, 0F, 0F, 10F,
                new Object[0], none, none, none);
        ok(!empty.hasAny, "empty snapshot has hasAny=false");
        int[] inside = {empty.lx0, empty.lx0, empty.ly0, empty.ly0};
        List<Object> fast = MissileCandidateRegistry.orderedForQuery(empty, inside);
        ok(fast == Collections.<Object>emptyList(),
                "hasAny=false returns the shared Collections.emptyList() instance (no allocation)");
        ok(MissileCandidateRegistry.filterForTest(empty, 0F, 0F, 10F) == Collections.<Object>emptyList(),
                "filterForTest hits the same empty fast path");
        ok(MissileCandidateRegistry.orderedForQuery(empty, new int[] {empty.lx0 - 1, empty.lx0 - 1, empty.ly0, empty.ly0}) == null,
                "outside-window query still returns null even when hasAny=false");

        // One occupied cell with one element: singleton fast path across a 2x2 query area.
        Object singleton = new Object();
        MissileCandidateRegistry.Snapshot one = MissileCandidateRegistry.buildForTest(
                wing, leader, grid, 0F, 0F, 300F, 100F, 100F, 10F,
                new Object[] {singleton}, new float[] {100F}, new float[] {100F}, new float[] {10F});
        ok(one.hasAny, "single-cell snapshot has hasAny=true");
        List<Object> oneResult = MissileCandidateRegistry.filterForTest(one, 100F, 100F, 10F);
        ok(oneResult != null && oneResult.size() == 1 && oneResult.get(0) == singleton,
                "single non-empty cell with one element returns exactly that element");

        // Two non-empty cells with one element each: LinkedHashSet path preserves x-major/y-minor order.
        Object first = new Object(), second = new Object();
        MissileCandidateRegistry.Snapshot two = MissileCandidateRegistry.buildForTest(
                wing, leader, grid, 0F, 0F, 300F, 1000F, 1000F, 10F,
                new Object[] {first, second}, new float[] {700F, 700F}, new float[] {700F, 1000F},
                new float[] {10F, 10F});
        List<Object> twoResult = MissileCandidateRegistry.filterForTest(two, 1000F, 1000F, 10F);
        ok(twoResult != null && twoResult.size() == 2
                        && twoResult.get(0) == first && twoResult.get(1) == second,
                "two single-element cells return [cell(2,2), cell(2,3)] in E.G$o order");

        // Multi-cell object C overlaps A and B cells; dedupe keeps first insertion and exact order.
        Object A = new Object(), B = new Object(), C = new Object();
        MissileCandidateRegistry.Snapshot multi = MissileCandidateRegistry.buildForTest(
                wing, leader, grid, 0F, 0F, 300F, 1000F, 1000F, 10F,
                new Object[] {A, B, C}, new float[] {700F, 700F, 700F}, new float[] {700F, 1000F, 700F},
                new float[] {10F, 10F, 200F});
        RefGrid ref = new RefGrid(300F, 0F, 0F, 0, 0);
        ref.add(A, 700F, 700F, 10F);
        ref.add(B, 700F, 1000F, 10F);
        ref.add(C, 700F, 700F, 200F);
        List<Object> expected = ref.query(1000F, 1000F, 10F);
        List<Object> multiResult = MissileCandidateRegistry.filterForTest(multi, 1000F, 1000F, 10F);
        ok(multiResult != null && multiResult.size() == 3
                        && multiResult.get(0) == A && multiResult.get(1) == C && multiResult.get(2) == B,
                "overlapping cells dedupe C across cells and keep [A, C, B] E.G$o order");
        eq(multiResult, expected, "multi-cell dedupe/order equals independent E.G$o reference");
        eq(MissileCandidateRegistry.filterEntries(multi, MissileCandidateRegistry.queryRect(multi, 1000F, 1000F, 10F)),
                multiResult, "filterEntries uses the same dedupe/order path");
        System.out.println("PASS Item3 fast path/order: hasAny=false returns shared empty list; singleton one-cell result; "
                + "multi-cell order [A,C,B] with C deduped across overlapping cells matches E.G$o reference");
    }

    // ------------------------------------------------------------------ concurrent identity registry

    private static void concurrentIdentityTest() throws Exception {
        Field slotsField = MissileCandidateRegistry.class.getDeclaredField("SLOTS");
        slotsField.setAccessible(true);
        ok(slotsField.get(null) instanceof ConcurrentHashMap, "SLOTS is a ConcurrentHashMap");
        try {
            MissileCandidateRegistry.class.getDeclaredField("LOCK");
            ok(false, "LOCK field must be removed with the lock-free registry");
        } catch (NoSuchFieldException expected) {
            // expected: no synchronized LOCK remains
        }

        float[] none = new float[0];
        Object leader = new Object(), grid = new Object();
        String s1 = new String("equal-wing");
        String s2 = new String("equal-wing");
        ok(s1 != s2 && s1.equals(s2), "control: distinct wing objects with equal equals()");
        MissileCandidateRegistry.Snapshot snap1 = MissileCandidateRegistry.buildForTest(
                s1, leader, grid, 0F, 0F, 300F, 0F, 0F, 10F, new Object[0], none, none, none);
        MissileCandidateRegistry.Snapshot snap2 = MissileCandidateRegistry.buildForTest(
                s2, leader, grid, 0F, 0F, 300F, 0F, 0F, 10F, new Object[0], none, none, none);
        MissileCandidateRegistry.beginBatch();
        try {
            MissileCandidateRegistry.installForTest(snap1);
            ok(MissileCandidateRegistry.find(s1) == snap1, "identity key finds the exact wing object");
            ok(MissileCandidateRegistry.find(s2) == null, "equal-but-not-identical wing object must not match");
            MissileCandidateRegistry.installForTest(snap2);
            ok(MissileCandidateRegistry.find(s1) == snap1 && MissileCandidateRegistry.find(s2) == snap2,
                    "equal-but-distinct identity keys stay separate in the table");

            int n = 64;
            Object[] wings = new Object[n];
            MissileCandidateRegistry.Snapshot[] snaps = new MissileCandidateRegistry.Snapshot[n];
            MissileCandidateRegistry.Snapshot[] replacements = new MissileCandidateRegistry.Snapshot[n];
            for (int i = 0; i < n; i++) {
                wings[i] = new Object();
                snaps[i] = MissileCandidateRegistry.buildForTest(
                        wings[i], leader, grid, 0F, 0F, 300F, 0F, 0F, 10F, new Object[0], none, none, none);
                replacements[i] = MissileCandidateRegistry.buildForTest(
                        wings[i], leader, grid, 0F, 0F, 300F, 0F, 0F, 10F, new Object[0], none, none, none);
                MissileCandidateRegistry.installForTest(snaps[i]);
            }

            ExecutorService pool = Executors.newFixedThreadPool(8);
            try {
                CountDownLatch start = new CountDownLatch(1);
                List<Future<?>> futures = new ArrayList<>();
                for (int r = 0; r < 7; r++) {
                    final int rr = r;
                    futures.add(pool.submit(() -> {
                        start.await();
                        for (int i = 0; i < 20000; i++) {
                            int idx = (i * 31 + rr * 17) % n;
                            MissileCandidateRegistry.Snapshot got = MissileCandidateRegistry.find(wings[idx]);
                            if (got == null || got.wing != wings[idx]
                                    || (got != snaps[idx] && got != replacements[idx])) {
                                throw new AssertionError("concurrent find identity mismatch at idx=" + idx);
                            }
                        }
                        return null;
                    }));
                }
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < 5000; i++) {
                        MissileCandidateRegistry.installForTest(replacements[i % n]);
                    }
                    return null;
                }));
                start.countDown();
                for (Future<?> future : futures) future.get(30, TimeUnit.SECONDS);
            } finally {
                pool.shutdownNow();
            }
            for (int i = 0; i < n; i++) {
                MissileCandidateRegistry.Snapshot got = MissileCandidateRegistry.find(wings[i]);
                ok(got != null && got.wing == wings[i] && (got == snaps[i] || got == replacements[i]),
                        "post-concurrency identity lookup " + i + " still returns its own wing snapshot");
            }
            System.out.println("PASS Item3 concurrent identity: SLOTS is ConcurrentHashMap with no LOCK; "
                    + "equals-but-distinct wings stay separate; 7 readers x 20000 finds + 1 writer x 5000 replacements keep identity-safe");
        } finally {
            MissileCandidateRegistry.unpublish();
            MissileCandidateRegistry.clearForTest();
        }
    }

    // ------------------------------------------------------------------ non-empty snapshot compatibility

    private static void nonEmptySnapshotTest() {
        Object wing = new Object(), leader = new Object(), grid = new Object();
        Object A = new Object(), B = new Object();
        MissileCandidateRegistry.Snapshot snap = MissileCandidateRegistry.buildForTest(
                wing, leader, grid, 0F, 0F, 300F, 1000F, 1000F, 10F,
                new Object[] {A, B}, new float[] {700F, 700F}, new float[] {700F, 1000F},
                new float[] {10F, 10F}, 20, 20);
        ok(snap.hasAny, "non-empty snapshot has hasAny=true");
        eq(snap.entries.length, 2, "Entry[] constructor compatibility: entries still populated");
        ok(snap.entries[0].missile == A && snap.entries[1].missile == B,
                "Entry[] keeps E.G order [A, B]");
        ok(snap.cellCopies != null && snap.cellCopies.length == snap.nx * snap.ny,
                "cellCopies flat table has nx*ny slots");
        int nonEmptyCells = 0;
        for (Object[] cell : snap.cellCopies) if (cell != null && cell.length > 0) nonEmptyCells++;
        ok(nonEmptyCells >= 2, "cellCopies retains non-empty cell lists");
        List<Object> actual = MissileCandidateRegistry.filterForTest(snap, 1000F, 1000F, 10F);
        ok(actual != null && actual.size() == 2 && actual.get(0) == A && actual.get(1) == B,
                "non-empty snapshot query returns [A, B]");
        eq(MissileCandidateRegistry.filterEntries(snap, MissileCandidateRegistry.queryRect(snap, 1000F, 1000F, 10F)),
                actual, "filterEntries compatibility with non-empty snapshot");
        System.out.println("PASS Item3 non-empty snapshot: hasAny=true, entries/cellCopies populated, filterForTest/filterEntries return [A, B]");
    }

    // ------------------------------------------------------------------ Route A vs B

    private static void routeABTest() {
        eq(MissileCandidateRuntime.MODE_PROPERTY, "combatturbo.fighter.missileCacheMode", "mode property name");
        String previous = System.getProperty(MissileCandidateRuntime.MODE_PROPERTY);
        Object wing = new Object(), leader = new Object(), grid = new Object();
        float[] none = new float[0];
        MissileCandidateRegistry.Snapshot model = MissileCandidateRegistry.buildForTest(wing, leader, grid, 0F, 0F, 300F, 0F, 0F, 10F,
                new Object[0], none, none, none);
        try {
            // Default (Route B): publishIfRouteA must be a no-op even in WAVE1.
            System.clearProperty(MissileCandidateRuntime.MODE_PROPERTY);
            MissileCandidateRegistry.beginBatch();
            MissileCandidateRegistry.installForTest(model);
            WaveContext.enter(WaveContext.WAVE1);
            MissileCandidateRuntime.publishIfRouteA(new Object());
            ok(MissileCandidateRegistry.find(wing) == model, "Route B: publishIfRouteA leaves the Route B snapshot untouched (no-op)");
            MissileCandidateRegistry.unpublish();
            ok(MissileCandidateRegistry.find(wing) == null, "Route B: unpublish clears");
            // Iterator without snapshot -> vanilla fallback, never throws, for fake/non-game objects.
            for (Object fake : new Object[] {null, new Object(), 42}) {
                java.util.Iterator<Object> it = MissileCandidateRuntime.iterator(fake);
                ok(it != null, "iterator never returns null (input " + fake + ")");
                ok(!it.hasNext(), "iterator without game classes/snapshot falls back to empty vanilla iterator (input " + fake + ")");
            }
            // "always" (Route A): property is read, but non-FighterAI objects still fail closed without publishing.
            System.setProperty(MissileCandidateRuntime.MODE_PROPERTY, "always");
            MissileCandidateRegistry.beginBatch();
            MissileCandidateRuntime.publishIfRouteA(new Object());
            ok(MissileCandidateRegistry.find(wing) == null, "Route A property set: non-FighterAI fake object publishes nothing");
            WaveContext.clear();
            MissileCandidateRuntime.publishIfRouteA(new Object());
            ok(MissileCandidateRegistry.find(wing) == null, "Route A property set outside WAVE1 publishes nothing");
            java.util.Iterator<Object> it2 = MissileCandidateRuntime.iterator(new Object());
            ok(it2 != null && !it2.hasNext(), "Route A property set: iterator on non-game object still falls back safely");
            System.out.println("PASS Item3 route A/B: default property -> publishIfRouteA no-op; property combatturbo.fighter.missileCacheMode=always read; "
                    + "non-FighterAI objects fail closed and publish nothing; iterator without snapshot returns safe empty fallback (game-class success paths need real FighterAI/Ship/E.G, covered by separate real-grid fixture)");
        } finally {
            WaveContext.clear();
            if (previous == null) System.clearProperty(MissileCandidateRuntime.MODE_PROPERTY);
            else System.setProperty(MissileCandidateRuntime.MODE_PROPERTY, previous);
            MissileCandidateRegistry.unpublish();
            MissileCandidateRegistry.clearForTest();
        }
    }

    // ------------------------------------------------------------------ RC10 freeze gate (flag contract)

    private static void freezeFlagTest() {
        boolean before = io.combatturbo.agent.FastGridState.readOnlyAiPhase();
        ok(!before, "readOnlyAiPhase must be false outside the owner AI window");
        io.combatturbo.agent.FastGridState.publishReadOnlyAiPhase();
        try {
            ok(io.combatturbo.agent.FastGridState.readOnlyAiPhase(), "readOnlyAiPhase true inside the published owner window");
        } finally {
            io.combatturbo.agent.FastGridState.endReadOnlyAiPhase();
        }
        ok(!io.combatturbo.agent.FastGridState.readOnlyAiPhase(), "readOnlyAiPhase false after end");
        System.out.println("PASS Item3 freeze gate: FastGridState.readOnlyAiPhase false -> true (published) -> false (ended); "
                + "real grid geometry is covered by the isolated runtime fixture");
    }

    // ------------------------------------------------------------------ bytecode

    private static void bytecodeTest(ClassLoader loader, VersionProfile profile) throws Exception {
        Config config = new Config(new Properties());
        FighterMissileSquadCachePatch patch = new FighterMissileSquadCachePatch();
        ok(patch.defaultEnabled(), "fighter-ai-missile-squad-cache must be default ON");
        eq(patch.id(), "fighter-ai-missile-squad-cache", "missile cache patch id");
        PatchEngine engine = new PatchEngine(config, List.of(patch), false);
        ok(!FighterMissileSquadCachePatch.isApplied(ClassLoader.getSystemClassLoader()), "ENABLED reset to false before production transform");
        byte[] raw = resource(FIGHTER);
        byte[] out = engine.transform(loader, FIGHTER, null, null, raw);
        ok(out != null, "FighterAI must be transformed by " + patch.id());
        ok(FighterMissileSquadCachePatch.isApplied(loader), "committed transform enables runtime for this loader");
        ok(!FighterMissileSquadCachePatch.isApplied(new ClassLoader(loader) {}), "commit does not authorize another loader");
        ok(engine.transform(loader, FIGHTER, null, null, out) == null, "second transform must be a no-op");
        ok(!patch.inspect(read(out)).matched(), "inspect() on patched FighterAI must miss");
        ok(patch.inspect(read(raw)).matched(), "inspect() on stock FighterAI must hit (control)");

        ClassNode before = read(raw), after = read(out);
        eq(after.methods.size(), before.methods.size(), "FighterAI method count unchanged");
        eq(tryCatchTotal(after), tryCatchTotal(before), "FighterAI try/catch count unchanged");

        MethodNode avBefore = uniqueMethod(before, "avoidMissiles"), avAfter = uniqueMethod(after, "avoidMissiles");
        eq(real(avBefore).size(), 50, "stock avoidMissiles opcode count 50");
        eq(real(avAfter).size(), 37, "patched avoidMissiles opcode count 37");
        eq(avAfter.tryCatchBlocks == null ? 0 : avAfter.tryCatchBlocks.size(), 0, "avoidMissiles has no try/catch after patch");
        eq(countInvokeAnyOwner(avBefore, "getCheckIterator"), 1, "stock avoidMissiles uses getCheckIterator once (control)");
        eq(countInvokeAnyOwner(avAfter, "getCheckIterator"), 0, "patched avoidMissiles has 0 getCheckIterator calls");
        eq(countInvoke(avAfter, RUNTIME, "iterator", ITER_DESC), 1, "exactly one MissileCandidateRuntime.iterator(this) call");
        List<AbstractInsnNode> avReal = real(avAfter);
        int callIndex = -1;
        for (int i = 0; i < avReal.size(); i++) {
            if (avReal.get(i) instanceof org.objectweb.asm.tree.MethodInsnNode mi && mi.owner.equals(RUNTIME) && mi.name.equals("iterator")) {
                callIndex = i;
                break;
            }
        }
        ok(callIndex >= 0, "iterator call found");
        ok(avReal.get(callIndex + 1).getOpcode() == Opcodes.ASTORE && ((VarInsnNode) avReal.get(callIndex + 1)).var == 4,
                "iterator call result is stored in local 4 (astore 4)");
        // PC50-108 loop anchors unchanged counts.
        eq(countTypeInsn(avAfter, Opcodes.INSTANCEOF, "com/fs/starfarer/combat/entities/Missile"),
                countTypeInsn(avBefore, Opcodes.INSTANCEOF, "com/fs/starfarer/combat/entities/Missile"),
                "loop INSTANCEOF Missile count unchanged");
        eq(countInvokeAnyOwner(avAfter, "getOwner"), countInvokeAnyOwner(avBefore, "getOwner"), "loop getOwner count unchanged");
        eq(countField(avAfter, FIGHTER, "flockingAI"), countField(avBefore, FIGHTER, "flockingAI"),
                "loop flockingAI field access count unchanged");
        eq(countInvokeAnyOwner(avAfter, "isMissile") + countInvokeAnyOwner(avAfter, "getOwner"), countInvokeAnyOwner(avBefore, "isMissile") + countInvokeAnyOwner(avBefore, "getOwner"),
                "owner-related loop invokes unchanged");

        MethodNode adBefore = method(before, "advance", "(F)V"), adAfter = method(after, "advance", "(F)V");
        eq(countInvokeAnyOwner(adBefore, "publishIfRouteA"), 0, "stock advance has no Route A hook (control)");
        eq(countInvoke(adAfter, RUNTIME, "publishIfRouteA", "(Ljava/lang/Object;)V"), 1, "advance entry hook publishIfRouteA(this) present exactly once");
        eq(countInvokeAnyOwner(adAfter, "publishIfRouteA"), 1, "publishIfRouteA total calls exactly once");
        ok(real(adAfter).size() > real(adBefore).size(), "advance gains the entry hook instructions");

        // Composition with Item 2 race guard in both orders (direct inspect/apply/postVerify dry-run).
        FighterAiReturningRaceGuardPatch race = new FighterAiReturningRaceGuardPatch();
        eq(race.id(), "fighter-ai-returning-race-guard", "race patch id");
        List<List<CombatPatch>> orders = List.of(List.of(patch, race), List.of(race, patch));
        int tc = tryCatchTotal(before);
        for (List<CombatPatch> order : orders) {
            ClassNode node = read(raw);
            try (var scope = profile.enter()) {
                for (CombatPatch p : order) {
                    ok(p.targetCandidateFilter(FIGHTER), p.id() + " targets FighterAI");
                    MatchPlan plan = p.inspect(node);
                    ok(plan.matched(), p.id() + " inspect hits in order " + ids(order));
                    plan = p.inspectDependencies(loader, node, plan);
                    ok(plan.matched(), p.id() + " inspectDependencies hits in order " + ids(order));
                    p.apply(node, plan);
                    ok(p.postVerify(node), p.id() + " postVerify passes in order " + ids(order));
                }
                MethodNode av = uniqueMethod(node, "avoidMissiles"), ad = method(node, "advance", "(F)V");
                eq(countInvokeAnyOwner(av, "getCheckIterator"), 0, "composition " + ids(order) + ": avoidMissiles 0 getCheckIterator");
                eq(countInvoke(av, RUNTIME, "iterator", ITER_DESC), 1, "composition " + ids(order) + ": one iterator call");
                eq(countInvoke(ad, RUNTIME, "publishIfRouteA", "(Ljava/lang/Object;)V"), 1, "composition " + ids(order) + ": one publishIfRouteA hook");
                eq(countInvoke(ad, M, "setLeaderFlockingAI"), 1, "composition " + ids(order) + ": race guard still applied (setLeaderFlockingAI=1)");
                eq(tryCatchTotal(node), tc, "composition " + ids(order) + ": FighterAI try/catch unchanged");
            }
        }
        System.out.println("PASS Item3 bytecode: avoidMissiles 50->37 opcodes, getCheckIterator 1->0, MissileCandidateRuntime.iterator(this) 1 then astore 4; "
                + "loop anchors (INSTANCEOF Missile, getOwner, flockingAI) counts unchanged; advance publishIfRouteA hook once; "
                + "composes with FighterAiReturningRaceGuardPatch in both orders with postVerify passing; idempotent");
    }

    private static String ids(List<CombatPatch> order) {
        StringBuilder sb = new StringBuilder("(");
        for (CombatPatch p : order) sb.append(sb.length() > 1 ? " then " : "").append(p.id());
        return sb.append(")").toString();
    }

    // Actual stock and transformed E.G run in the same fixture VM. Lightweight
    // actor/engine stand-ins isolate runtime arguments without booting the game.
    private static void realGridTest(ClassLoader loader, VersionProfile profile) throws Exception {
        Path work = Files.createTempDirectory("ct-item3-grid-");
        try {
            var patch = new CollisionGridPatch();
            byte[] raw = resource(GRID);
            var engine = new PatchEngine(new Config(new Properties()), List.of(patch), false);
            byte[] patched = engine.transform(loader, GRID, null, null, raw);
            ok(patched != null && patch.postVerify(read(patched)), "real collision-grid transform: " + TurboRuntime.snapshot());
            Files.write(work.resolve("item3-stock-grid.bin"), raw);
            writeClass(work, GRID, patched);
            emitActors(work, profile);
            // E.G.<clinit> reads only the LWJGL timer resolution. Keep native
            // code and graphics initialization out of this JVM, as GridTests does.
            var timer = model("org/lwjgl/Sys");
            var resolution = timer.visitMethod(ACC_PUBLIC | ACC_STATIC, "getTimerResolution", "()J", null, null);
            resolution.visitCode();
            resolution.visitLdcInsn(1000L);
            resolution.visitInsn(LRETURN);
            resolution.visitMaxs(0, 0);
            resolution.visitEnd();
            writeClass(work, "org/lwjgl/Sys", timer.toByteArray());
            String exe = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            // RC8's wing has the real obfuscated field "new.super". Only the
            // disposable fixture VM uses the same mode as RuntimeFixtureTests.
            Process process = new ProcessBuilder(exe, "-XX:+UnlockDiagnosticVMOptions",
                    "-XX:-BytecodeVerificationRemote", "-cp",
                    work + java.io.File.pathSeparator + System.getProperty("java.class.path"),
                    Item3MissileCacheTest.class.getName(), "--grid-child", profile.name())
                    .inheritIO().start();
            if (!process.waitFor(60, TimeUnit.SECONDS)) {
                process.destroyForcibly().waitFor();
                throw new AssertionError("Item3 real-grid fixture child timeout");
            }
            eq(0, process.exitValue(), "Item3 real-grid fixture child exit");
        } finally {
            try (var paths = Files.walk(work)) {
                for (Path file : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(file);
            }
        }
    }

    private static final String ENGINE_NAME = "com/fs/starfarer/combat/CombatEngine";
    private static final String VECTOR_DESC = "Lorg/lwjgl/util/vector/Vector2f;";
    private static final String LIST_DESC = "Ljava/util/ArrayList;";

    private static void writeClass(Path work, String name, byte[] bytes) throws Exception {
        Path path = work.resolve(name + ".class");
        Files.createDirectories(path.getParent());
        Files.write(path, bytes);
    }

    private static ClassWriter model(String name) {
        var w = new ClassWriter(ClassWriter.COMPUTE_MAXS);
        w.visit(V17, ACC_PUBLIC | ACC_SUPER, name, null, "java/lang/Object", null);
        MethodVisitor ctor = w.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(ALOAD, 0);
        ctor.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
        ctor.visitInsn(RETURN);
        ctor.visitMaxs(0, 0);
        ctor.visitEnd();
        return w;
    }

    private static String type(String name) { return "L" + name + ";"; }

    private static void field(ClassWriter w, int access, String name, String desc) {
        w.visitField(access, name, desc, null, null).visitEnd();
    }

    private static void getter(ClassWriter w, String owner, String name, String desc, int opcode) {
        boolean stat = name.equals("instance");
        String method = name.equals("location") ? "getLocation" :
                name.equals("radius") ? "getCollisionRadius" :
                stat ? "getInstance" : "getAiGridMissiles";
        MethodVisitor mv = w.visitMethod(ACC_PUBLIC | (stat ? ACC_STATIC : 0), method, "()" + desc, null, null);
        mv.visitCode();
        if (!stat) mv.visitVarInsn(ALOAD, 0);
        mv.visitFieldInsn(stat ? GETSTATIC : GETFIELD, owner, name, desc);
        mv.visitInsn(opcode);
        mv.visitMaxs(0, 0);
        mv.visitEnd();
    }

    private static void emitActors(Path work, VersionProfile profile) throws Exception {
        var ship = model(SHIP);
        field(ship, ACC_PUBLIC, "location", VECTOR_DESC);
        field(ship, ACC_PUBLIC, "radius", "F");
        field(ship, ACC_PUBLIC, "wing", type(M));
        getter(ship, SHIP, "location", VECTOR_DESC, ARETURN);
        getter(ship, SHIP, "radius", "F", FRETURN);
        writeClass(work, SHIP, ship.toByteArray());
        var wing = model(M);
        field(wing, ACC_PUBLIC, profile.isRc10() ? "void" : "\u00d800000", type(SHIP));
        field(wing, ACC_PUBLIC, "\u00d3O0000", LIST_DESC);
        field(wing, ACC_PUBLIC, profile.isRc10() ? "\u00f4O0000" : "new.super", LIST_DESC);
        writeClass(work, M, wing.toByteArray());
        var ai = model(FIGHTER);
        field(ai, ACC_PUBLIC, "ship", type(SHIP));
        field(ai, ACC_PUBLIC, "wing", type(M));
        writeClass(work, FIGHTER, ai.toByteArray());
        var engine = model(ENGINE_NAME);
        field(engine, ACC_PUBLIC | ACC_STATIC, "instance", type(ENGINE_NAME));
        field(engine, ACC_PUBLIC, "grid", type(GRID));
        getter(engine, ENGINE_NAME, "instance", type(ENGINE_NAME), ARETURN);
        getter(engine, ENGINE_NAME, "grid", type(GRID), ARETURN);
        writeClass(work, ENGINE_NAME, engine.toByteArray());
    }

    private static Object ai(Class<?> actor, Class<?> ship, Object wing, Vector2f loc) throws Exception {
        Object craft = ship.getConstructor().newInstance();
        ship.getField("location").set(craft, loc);
        ship.getField("radius").setFloat(craft, 10F);
        ship.getField("wing").set(craft, wing);
        Object instance = actor.getConstructor().newInstance();
        actor.getField("ship").set(instance, craft);
        actor.getField("wing").set(instance, wing);
        return instance;
    }

    private static CollisionGridAPI newGrid(Class<?> grid) throws Exception {
        return (CollisionGridAPI) grid.getConstructor(float.class, float.class, float.class,
                float.class, float.class).newInstance(-3000F, 3000F, -3000F, 3000F, 300F);
    }

    private static void sameObjects(Iterator<?> expected, Iterator<?> actual, String tag) {
        while (expected.hasNext()) ok(actual.hasNext() && expected.next() == actual.next(), tag + ": identity/order");
        ok(!actual.hasNext(), tag + ": unexpected extra candidate");
    }

    private static void realGridChild(VersionProfile profile) throws Exception {
        ClassLoader sys = ClassLoader.getSystemClassLoader();
        eq(profile, VersionProfile.detect(sys), "fixture core profile");
        Class<?> liveType = Class.forName(GRID.replace('/', '.'));
        CollisionGridAPI live = newGrid(liveType);
        Class<?> stockType = new ClassLoader(sys) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                String internal = name.replace('.', '/');
                if (!internal.equals(GRID) && !internal.startsWith(GRID + "$")) return super.loadClass(name, resolve);
                synchronized (getClassLoadingLock(name)) {
                    Class<?> c = findLoadedClass(name);
                    if (c == null) {
                        byte[] bytes;
                        if (internal.equals(GRID)) {
                            try (var input = sys.getResourceAsStream("item3-stock-grid.bin")) {
                                if (input == null) throw new ClassNotFoundException(name);
                                bytes = input.readAllBytes();
                            } catch (java.io.IOException ex) {
                                throw new ClassNotFoundException(name, ex);
                            }
                        } else bytes = resource(internal);
                        c = defineClass(name, bytes, 0, bytes.length);
                    }
                    if (resolve) resolveClass(c);
                    return c;
                }
            }
        }.loadClass(GRID.replace('/', '.'));
        CollisionGridAPI stock = newGrid(stockType);
        var legacy = liveType.getDeclaredField("class");
        legacy.setAccessible(true);
        ok(legacy.get(live) == null, "patched E.G leaves original cell table null");
        var stateField = liveType.getDeclaredField(CollisionGridPatch.STATE);
        stateField.setAccessible(true);
        var state = (FastGridState) stateField.get(live);
        var width = liveType.getDeclaredField("\u00d300000");
        var height = liveType.getDeclaredField("float");
        width.setAccessible(true);
        height.setAccessible(true);
        ok(state != null && state.width() == width.getInt(live) && state.height() == height.getInt(live)
                && state.width() > 0 && state.height() > 0, "new state matches live grid dimensions");

        Object a = new Object(), b = new Object(), c = new Object(), d = new Object();
        for (var grid : List.of(stock, live)) {
            grid.addObject(a, new Vector2f(700F, 700F), 20F, 20F);
            grid.addObject(b, new Vector2f(700F, 700F), 20F, 20F); // same cell: insertion order
            grid.addObject(c, new Vector2f(680F, 1050F), 200F, 200F); // multiple cells: dedupe
            grid.addObject(d, new Vector2f(2050F, 1000F), 10F, 10F); // outside leader coverage
        }

        Class<?> actor = Class.forName(FIGHTER.replace('/', '.')), ship = Class.forName(SHIP.replace('/', '.'));
        Class<?> wingType = Class.forName(M.replace('/', '.')), engineType = Class.forName(ENGINE_NAME.replace('/', '.'));
        Object eng = engineType.getConstructor().newInstance();
        engineType.getField("grid").set(eng, live);
        engineType.getField("instance").set(null, eng);
        Object wing = wingType.getConstructor().newInstance();
        Vector2f l = new Vector2f(1000F, 1000F), n = new Vector2f(1100F, 1000F), f = new Vector2f(2000F, 1000F);
        Object leader = ai(actor, ship, wing, l), near = ai(actor, ship, wing, n), far = ai(actor, ship, wing, f);
        var shipField = actor.getField("ship");
        wingType.getField(profile.isRc10() ? "void" : "\u00d800000").set(wing, shipField.get(leader));
        wingType.getField("\u00d3O0000").set(wing, new ArrayList<>());
        wingType.getField(profile.isRc10() ? "\u00f4O0000" : "new.super").set(wing,
                new ArrayList<>(List.of(shipField.get(leader), shipField.get(near), shipField.get(far))));

        ok(state.copyRectCells(0, 0, 1, 1) == null, "copy unavailable outside freeze");
        ok(stock.getCheckIterator(l, 420F, 420F).hasNext(), "nonempty leader control");
        ok(stock.getCheckIterator(n, 420F, 420F).hasNext(), "nonempty near control");
        ok(stock.getCheckIterator(f, 420F, 420F).hasNext(), "nonempty far control");
        MissileCandidateRuntime.resetStatsForTest();
        MissileCandidateRegistry.beginBatch();
        FastGridState.publishReadOnlyAiPhase();
        try {
            ok(state.copyRectCells(0, 0, 1, 1) == FastGridState.EMPTY_RECT, "allocated but empty rect sentinel");
            ok(state.copyRectCells(1, 0, Integer.MAX_VALUE, 1) == null, "reject overflowing bounds");
            ok(new FastGridState(1, 1).copyRectCells(0, 0, 1, 1) == FastGridState.EMPTY_RECT, "unallocated sentinel");
            WaveContext.enter(WaveContext.WAVE1);
            sameObjects(stock.getCheckIterator(l, 420F, 420F), MissileCandidateRuntime.iterator(leader), "uncommitted fallback");
            eq(0L, MissileCandidateRuntime.publishedCount(), "uncommitted loader cannot publish");
            eq(1L, MissileCandidateRuntime.vanillaFallbackCount(), "uncommitted loader falls back");
        } finally {
            WaveContext.clear();
            FastGridState.endReadOnlyAiPhase();
            MissileCandidateRegistry.unpublish();
        }

        // The parent bytecode test verifies that a successful production transform invokes this hook.
        new FighterMissileSquadCachePatch().onCommit(sys, FIGHTER);
        for (boolean routeA : new boolean[]{false, true}) {
            if (routeA) System.setProperty(MissileCandidateRuntime.MODE_PROPERTY, "always");
            else System.clearProperty(MissileCandidateRuntime.MODE_PROPERTY);
            MissileCandidateRuntime.resetStatsForTest();
            MissileCandidateRegistry.beginBatch();
            FastGridState.publishReadOnlyAiPhase();
            try {
                WaveContext.enter(WaveContext.WAVE1);
                MissileCandidateRuntime.publishIfRouteA(leader);
                eq(routeA ? 1L : 0L, MissileCandidateRuntime.publishedCount(), "mode-specific entry publication");
                sameObjects(stock.getCheckIterator(l, 420F, 420F), MissileCandidateRuntime.iterator(leader), "leader cached");
                var snapshot = MissileCandidateRegistry.find(wing);
                ok(snapshot != null && snapshot.hasAny, "leader published occupied cells");
                eq(1L, MissileCandidateRuntime.publishedCount(), "exactly one publication");
                eq(1L, MissileCandidateRuntime.leaderHitCount(), "positive leader hit");
                WaveContext.enter(WaveContext.WAVE2);
                sameObjects(stock.getCheckIterator(n, 420F, 420F), MissileCandidateRuntime.iterator(near), "near cached");
                eq(1L, MissileCandidateRuntime.wave2HitCount(), "positive WAVE2 hit");
                sameObjects(stock.getCheckIterator(f, 420F, 420F), MissileCandidateRuntime.iterator(far), "far fallback");
                eq(1L, MissileCandidateRuntime.vanillaFallbackCount(), "far wingman outside coverage falls back");
            } finally {
                FastGridState.endReadOnlyAiPhase();
            }
            try {
                sameObjects(stock.getCheckIterator(n, 420F, 420F), MissileCandidateRuntime.iterator(near), "closed freeze fallback");
                eq(2L, MissileCandidateRuntime.vanillaFallbackCount(), "closed phase falls back with snapshot still present");
                eq(1L, MissileCandidateRuntime.wave2HitCount(), "no cache hit after close");
                System.out.println("PASS Item3 " + profile + " real E.G Route " + (routeA ? "A " : "B ")
                        + MissileCandidateRuntime.statsLine());
            } finally {
                WaveContext.clear();
                MissileCandidateRegistry.unpublish();
                System.clearProperty(MissileCandidateRuntime.MODE_PROPERTY);
            }
        }
    }
}
