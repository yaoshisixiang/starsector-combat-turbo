package io.combatturbo.agent;

import static io.combatturbo.agent.TrackBTestSupport.*;

import java.lang.reflect.Field;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Random;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.*;
import static org.objectweb.asm.Opcodes.*;
import io.combatturbo.agent.ai.DualLaneGate;
import io.combatturbo.agent.ai.MissileCandidateRegistry;
import io.combatturbo.agent.ai.ThreatShipSnapshot;
import io.combatturbo.agent.ai.WaveContext;

/**
 * Item 1 offline verification: ThreatShipSnapshot randomized model equivalence, WAVE1 gate/fallback behavior
 * with fake repositories, snapshot/registry cleanup, and all 6 patch-order dry-runs of
 * ThreatShipSnapshotPatch + AiThreatEvalFastloopPatch + AiIncomingThreatNoCopyPatch on D and ooOO/Object.
 * args[0] = starsector-core dir, args[1] = expected profile (RC8|RC10).
 */
public final class Item1ThreatSnapshotTest {
    private static final String SHIP_DESC = "Lcom/fs/starfarer/combat/entities/Ship;";
    private static final String D_STATIC_DESC = "(" + SHIP_DESC + "FLcom/fs/starfarer/combat/ai/D;)F";
    private static final String D_NEW_DESC = "(" + SHIP_DESC + "Lcom/fs/starfarer/combat/ai/D$Oo;)V";
    private static final String OTHER_REPO = "io/combatturbo/agent/TrackBFakeRepo";

    public static void main(String[] args) throws Exception {
        ok(args.length >= 2, "usage: Item1ThreatSnapshotTest <coreDir> <RC8|RC10>");
        ClassLoader loader = ClassLoader.getSystemClassLoader();
        VersionProfile profile = VersionProfile.detect(loader);
        eq(profile.name(), args[1], "VersionProfile.detect(system loader) must match expected slot");
        boolean rc10 = profile.isRc10();

        ok(!ThreatShipSnapshot.isEnabled(loader), "production default: snapshot is disabled until patch commit");
        randomizedModelTest();
        csrBoundaryTest();
        gateAndFallbackTest();
        childLoaderFallbackTest();
        splitShipCallerTest();
        try(var scope=profile.enter()){storedOwnerTest(profile);}
        cleanupTest();
        dryRunOrders(loader, profile, rc10);
        System.out.println("PASS Item1 " + profile.name() + " all sections (model, CSR boundaries, gates, cleanup, 12 dry-run orders)");
    }

    // ------------------------------------------------------------------ randomized model equivalence

    private static void randomizedModelTest() {
        Random rnd = new Random(0x5EED1234L);
        int[] sizes = {0, 1, 2, 3, 4, 7, 8, 15, 31, 64, 127, 256, 500, 999, 1000};
        int comparisons = 0, totalShips = 0, nonEmpty = 0;
        float[] radii = {0F, 0.5F, 99F, 2000F, 10000F, 50000F, 100000F, Float.NaN, -1F, Float.POSITIVE_INFINITY, 1e9F, Float.NEGATIVE_INFINITY};
        int[] ownerPool = {-3, -1, 0, 1, 2, 7, 123456789, Integer.MIN_VALUE};
        for (int size : sizes) {
            Object[] ships = new Object[size];
            int[] owners = new int[size];
            float[] xs = new float[size];
            float[] ys = new float[size];
            for (int i = 0; i < size; i++) {
                ships[i] = (rnd.nextInt(23) == 0) ? null : new Object();
                owners[i] = ownerPool[rnd.nextInt(ownerPool.length)];
                xs[i] = randomCoord(rnd);
                ys[i] = randomCoord(rnd);
            }
            totalShips += size;
            ThreatShipSnapshot snap = ThreatShipSnapshot.buildForTest(ships, owners, xs, ys);
            boolean[] unplaced = unplacedFlags(ships, owners, xs, ys);
            for (int q = 0; q < 10; q++) {
                float cx = randomCoord(rnd), cy = randomCoord(rnd), radius = radii[rnd.nextInt(radii.length)];
                int own = ownerPool[rnd.nextInt(ownerPool.length)];
                for (boolean inc : new boolean[] {false, true}) {
                    List<Object> actual = ThreatShipSnapshot.querySnapshot(snap, new Center(cx, cy), radius, own, inc);
                    List<Object> expected = model(ships, owners, xs, ys, unplaced, cx, cy, radius, own, inc);
                    compareLists(expected, actual, "size=" + size + " q=" + q + " cx=" + cx + " cy=" + cy + " r=" + radius
                            + " own=" + own + " includeOwn=" + inc);
                    comparisons++;
                    if (!expected.isEmpty()) nonEmpty++;
                }
            }
            // querySnapshot must always be non-null (empty list allowed).
            ok(ThreatShipSnapshot.querySnapshot(snap, new Center(0F, 0F), 10000F, 0, false) != null,
                    "querySnapshot must never return null (size=" + size + ")");
        }
        System.out.println("PASS Item1 model: " + comparisons + " randomized querySnapshot comparisons over " + sizes.length
                + " list sizes (" + totalShips + " ships total), exact ordered equality; " + nonEmpty + " non-empty results; boundaries/NaN/Inf/unplaced covered");
    }

    private static float randomCoord(Random rnd) {
        switch (rnd.nextInt(14)) {
            case 0: return 0F;
            case 1: return (rnd.nextInt(41) - 20) * 2000F; // exact cell boundaries incl negative
            case 2: return rnd.nextInt(41) * 2000F + (rnd.nextBoolean() ? -1e-3F : 1e-3F); // just off boundary
            case 3: return (float) ((rnd.nextDouble() * 2 - 1) * 1e6);
            case 4: return (rnd.nextBoolean() ? 1F : -1F) * ((rnd.nextInt(5) + 1000) * 2000F);
            case 5: return Float.NaN;
            case 6: return Float.POSITIVE_INFINITY;
            case 7: return Float.NEGATIVE_INFINITY;
            case 8: return (rnd.nextBoolean() ? 1F : -1F) * (ThreatShipSnapshot.INDEX_LIMIT + 2000F);
            case 9: return (rnd.nextBoolean() ? 1F : -1F) * ThreatShipSnapshot.INDEX_LIMIT;
            case 10: return (rnd.nextFloat() * 2 - 1) * 1e-3F;
            case 11: return -0F;
            case 12: return Float.MAX_VALUE;
            default: return (rnd.nextFloat() * 2 - 1) * 5e5F;
        }
    }

    private static int cell(double c) {
        return (int) Math.floor(c / (double) ThreatShipSnapshot.CELL);
    }

    /**
     * Brute-force reference for the candidate model: same ordering (input ordinal ascending), same ownership
     * filter, same cell/radius rules. "unplaced" includes the basic non-indexable ships plus the ships the
     * owner-bounding-box outlier guard demoted (see {@link #unplacedFlags}).
     */
    static List<Object> model(Object[] ships, int[] owners, float[] xs, float[] ys, boolean[] unplaced,
                              float cx, float cy, float radius, int ownOwner, boolean includeOwnOwner) {
        if (Float.isNaN(radius) || radius < 0F || radius > ThreatShipSnapshot.MAX_RADIUS) return new ArrayList<>();
        if (!Float.isFinite(cx) || !Float.isFinite(cy)) return new ArrayList<>();
        int cx0 = cell((double) cx - (double) radius) - 1, cx1 = cell((double) cx + (double) radius) + 1;
        int cy0 = cell((double) cy - (double) radius) - 1, cy1 = cell((double) cy + (double) radius) + 1;
        long width = (long) cx1 - cx0 + 1, height = (long) cy1 - cy0 + 1;
        if (width <= 0 || height <= 0 || width * height > ThreatShipSnapshot.MAX_CELLS) return new ArrayList<>();
        ArrayList<Object> out = new ArrayList<>();
        for (int i = 0; i < ships.length; i++) {
            float x = xs[i], y = ys[i];
            boolean marked;
            if (unplaced[i]) {
                marked = true;
            } else {
                int sx = cell((double) x), sy = cell((double) y);
                marked = sx >= cx0 && sx <= cx1 && sy >= cy0 && sy <= cy1;
            }
            if (marked && (includeOwnOwner || owners[i] != ownOwner)) out.add(ships[i]);
        }
        return out;
    }

    /** Convenience overload for fixtures without outlier demotion. */
    static List<Object> model(Object[] ships, int[] owners, float[] xs, float[] ys, float cx, float cy, float radius,
                              int ownOwner, boolean includeOwnOwner) {
        return model(ships, owners, xs, ys, unplacedFlags(ships, owners, xs, ys), cx, cy, radius, ownOwner, includeOwnOwner);
    }

    /**
     * Independent slow reference for the snapshot's unplaced classification: non-indexable ships, then for each
     * owner whose bounding box exceeds {@link ThreatShipSnapshot#MAX_OWNER_SIDE} cells, ships outside the
     * MAX_OWNER_SIDE window anchored at the owner's median cell (lower median, independently per axis).
     */
    static boolean[] unplacedFlags(Object[] ships, int[] owners, float[] xs, float[] ys) {
        int n = ships.length;
        boolean[] unplaced = new boolean[n];
        Map<Integer, List<Integer>> byOwner = new HashMap<>();
        for (int i = 0; i < n; i++) {
            float x = xs[i], y = ys[i];
            if (ships[i] == null || owners[i] == Integer.MIN_VALUE || !Float.isFinite(x) || !Float.isFinite(y)
                    || Math.abs(x) > ThreatShipSnapshot.INDEX_LIMIT || Math.abs(y) > ThreatShipSnapshot.INDEX_LIMIT) {
                unplaced[i] = true;
                continue;
            }
            byOwner.computeIfAbsent(owners[i], key -> new ArrayList<>()).add(i);
        }
        for (List<Integer> group : byOwner.values()) {
            int minCx = Integer.MAX_VALUE, maxCx = Integer.MIN_VALUE, minCy = Integer.MAX_VALUE, maxCy = Integer.MIN_VALUE;
            for (int i : group) {
                int cx = cell((double) xs[i]), cy = cell((double) ys[i]);
                minCx = Math.min(minCx, cx);
                maxCx = Math.max(maxCx, cx);
                minCy = Math.min(minCy, cy);
                maxCy = Math.max(maxCy, cy);
            }
            int width = maxCx - minCx + 1, height = maxCy - minCy + 1;
            if (width <= ThreatShipSnapshot.MAX_OWNER_SIDE && height <= ThreatShipSnapshot.MAX_OWNER_SIDE) continue;
            int k = group.size();
            int[] cxs = new int[k], cys = new int[k];
            for (int j = 0; j < k; j++) {
                cxs[j] = cell((double) xs[group.get(j)]);
                cys[j] = cell((double) ys[group.get(j)]);
            }
            int medianCx = medianOf(cxs, k), medianCy = medianOf(cys, k);
            int half = ThreatShipSnapshot.MAX_OWNER_SIDE / 2;
            int coreMinCx = medianCx - half, coreMaxCx = coreMinCx + ThreatShipSnapshot.MAX_OWNER_SIDE - 1;
            int coreMinCy = medianCy - half, coreMaxCy = coreMinCy + ThreatShipSnapshot.MAX_OWNER_SIDE - 1;
            for (int j = 0; j < k; j++) {
                int cx = cxs[j], cy = cys[j];
                if (cx < coreMinCx || cx > coreMaxCx || cy < coreMinCy || cy > coreMaxCy) unplaced[group.get(j)] = true;
            }
        }
        return unplaced;
    }

    private static int medianOf(int[] values, int length) {
        int[] sorted = Arrays.copyOf(values, length);
        Arrays.sort(sorted);
        return sorted[(length - 1) / 2];
    }

    // ------------------------------------------------------------------ CSR boundary cases

    private static void csrBoundaryTest() {
        // 1) Owner 0: five core ships (negative and positive coordinates) plus one extreme outlier.
        //    Owner 1: negative coordinates only. Owner 2: NaN/Inf coordinates. Owner 3: two opposite extremes.
        Object[] ships = new Object[12];
        for (int i = 0; i < ships.length; i++) ships[i] = new Object();
        int[] owners = {0, 0, 0, 0, 0, 0, 1, 1, 2, 2, 3, 3};
        float[] xs = {-4000F, -1F, 0F, 3999F, 2000F, ThreatShipSnapshot.INDEX_LIMIT,
                0F, 2500F,
                Float.NaN, 0F,
                -ThreatShipSnapshot.INDEX_LIMIT, ThreatShipSnapshot.INDEX_LIMIT};
        float[] ys = {-1F, 4000F, 0F, 1.5F, -4000F, ThreatShipSnapshot.INDEX_LIMIT,
                0F, -2500F,
                0F, Float.POSITIVE_INFINITY,
                0F, 0F};
        ThreatShipSnapshot snap = ThreatShipSnapshot.buildForTest(ships, owners, xs, ys);
        boolean[] unplaced = unplacedFlags(ships, owners, xs, ys);
        ok(unplaced[5], "outlier ship 5 is demoted to unplaced by the median-anchored guard");
        for (int i = 0; i < 5; i++) ok(!unplaced[i], "core owner-0 ship " + i + " stays placed");
        ok(!unplaced[6] && !unplaced[7], "owner-1 negative-coordinate ships stay placed");
        ok(unplaced[8] && unplaced[9], "NaN / Infinity coordinates are unplaced");
        ok(!unplaced[10] && unplaced[11], "owner 3 anchor-side extreme stays placed, opposite extreme is demoted");

        float[] radii = {0F, 1F, 2000F, 5000F, 10000F, 100000F, ThreatShipSnapshot.MAX_RADIUS + 1F, Float.NaN, -1F,
                Float.POSITIVE_INFINITY};
        int[] ownOwners = {-1, 0, 1, 2, 3, 7};
        float[][] centers = {{0F, 0F}, {40000F, 0F}, {-40000F, 0F}, {10000F, -10000F}, {ThreatShipSnapshot.INDEX_LIMIT, 0F}};
        int outlierComparisons = 0;
        for (float[] c : centers) {
            for (float r : radii) {
                for (int own : ownOwners) {
                    for (boolean inc : new boolean[]{false, true}) {
                        List<Object> actual = ThreatShipSnapshot.querySnapshot(snap, new Center(c[0], c[1]), r, own, inc);
                        List<Object> expected = model(ships, owners, xs, ys, unplaced, c[0], c[1], r, own, inc);
                        compareLists(expected, actual, "outlier sweep c=(" + c[0] + "," + c[1] + ") r=" + r
                                + " own=" + own + " inc=" + inc);
                        outlierComparisons++;
                    }
                }
            }
        }
        // Unplaced ships are candidates for every rectangle, still in ordinal order and still owner-filtered.
        List<Object> near = ThreatShipSnapshot.querySnapshot(snap, new Center(0F, 0F), 0F, 7, false);
        int outlierSeen = 0;
        for (Object o : near) if (o == ships[5]) outlierSeen++;
        eq(outlierSeen, 1, "demoted outlier is returned by a tiny query at the origin");
        compareLists(model(ships, owners, xs, ys, unplaced, 0F, 0F, 0F, 7, false), near, "origin tiny query");

        // 2) 100 ships of one owner on a 91x91-cell grid: > LINEAR_SCAN_SHIPS so small rectangles use the
        //    CSR grid path; rectangles covering most of the grid use the linear owner scan. Both must match brute force.
        int m = 100;
        Object[] gridShips = new Object[m];
        int[] gridOwners = new int[m];
        float[] gridXs = new float[m], gridYs = new float[m];
        for (int i = 0; i < m; i++) {
            gridShips[i] = new Object();
            gridOwners[i] = 0;
            gridXs[i] = (i % 10) * 20000F;
            gridYs[i] = (i / 10) * 20000F;
        }
        ThreatShipSnapshot gridSnap = ThreatShipSnapshot.buildForTest(gridShips, gridOwners, gridXs, gridYs);
        boolean[] gridUnplaced = unplacedFlags(gridShips, gridOwners, gridXs, gridYs);
        int gridComparisons = 0;
        for (float[] c : new float[][]{{0F, 0F}, {90000F, 90000F}, {0F, 300000F}, {45000F, 45000F}}) {
            for (float r : new float[]{0F, 5000F, 20000F, 100000F}) {
                for (int own : new int[]{0, 1}) {
                    for (boolean inc : new boolean[]{false, true}) {
                        List<Object> actual = ThreatShipSnapshot.querySnapshot(gridSnap, new Center(c[0], c[1]), r, own, inc);
                        List<Object> expected = model(gridShips, gridOwners, gridXs, gridYs, gridUnplaced, c[0], c[1], r, own, inc);
                        compareLists(expected, actual, "grid/linear sweep c=(" + c[0] + "," + c[1] + ") r=" + r
                                + " own=" + own + " inc=" + inc);
                        gridComparisons++;
                    }
                }
            }
        }

        // 3) Stamp wraparound: force Integer.MAX_VALUE, query repeatedly with fresh stamps (including both
        //    grid and linear paths and owner filtering) and compare every result with the brute-force model.
        int wrapComparisons = 0;
        for (int k = 0; k < 8; k++) {
            if ((k & 1) == 0) ThreatShipSnapshot.setStampForTest(Integer.MAX_VALUE);
            List<Object> actual = ThreatShipSnapshot.querySnapshot(gridSnap, new Center(40000F, 40000F), 20000F, 0, false);
            compareLists(model(gridShips, gridOwners, gridXs, gridYs, gridUnplaced, 40000F, 40000F, 20000F, 0, false),
                    actual, "stamp wraparound grid iteration " + k);
            ThreatShipSnapshot.setStampForTest(Integer.MAX_VALUE);
            List<Object> outlier = ThreatShipSnapshot.querySnapshot(snap, new Center(0F, 0F), 0F, 0, false);
            compareLists(model(ships, owners, xs, ys, unplaced, 0F, 0F, 0F, 0, false), outlier,
                    "stamp wraparound linear iteration " + k);
            wrapComparisons += 2;
        }
        System.out.println("PASS Item1 CSR boundaries: outlier demotion (median window, outlier unplaced), negative coords, NaN/Inf, "
                + "owner filtering, grid-vs-linear paths, stamp wraparound; " + outlierComparisons + " outlier-sweep + "
                + gridComparisons + " grid/linear + " + wrapComparisons + " stamp-wrap comparisons");
    }

    // ------------------------------------------------------------------ gates / fallback

    private static void gateAndFallbackTest() throws Exception {
        byte[] baseB = simpleClass(BASE, "java/lang/Object");
        byte[] shipB = simpleClass(SHIP, BASE);
        byte[] stockB = fakeRepoBytes(REPO);
        byte[] otherB = fakeRepoBytes(OTHER_REPO);
        Map<String, byte[]> rows = new HashMap<>();
        rows.put(BASE, baseB);
        rows.put(SHIP, shipB);
        rows.put(REPO, stockB);
        rows.put(OTHER_REPO, otherB);
        ChildLoader world = new ChildLoader(rows);
        world.get(SHIP);
        Class<?> stockC = world.get(REPO);
        Class<?> otherC = world.get(OTHER_REPO);

        List<Object> known = new ArrayList<>(List.of(new Object(), new Object()));
        List<Object> knownOther = new ArrayList<>(List.of(new Object()));
        // Filled in for the mixed-class-list snapshot.
        Object stock = stockC.getConstructor(List.class).newInstance(known);
        Object other = otherC.getConstructor(List.class).newInstance(knownOther);
        Field stockCalls = stockC.getField("calls");
        Field otherCalls = otherC.getField("calls");

        Object[] ships = {new Object(), new Object()};
        int[] owners = {1, 2};
        float[] xs = {0F, 1999F};
        float[] ys = {0F, 0F};
        ThreatShipSnapshot snap = ThreatShipSnapshot.buildForTest(ships, owners, xs, ys);
        setSnapshotRepo(snap, stock);
        ThreatShipSnapshot.installForTest(snap);
        Center center = new Center(0F, 0F);

        try {
            WaveContext.clear();
            ok(ThreatShipSnapshot.tryQuery(stock,center,10000F,1,false)==null,"NONE miss");
            WaveContext.enter(WaveContext.WAVE2);
            ok(ThreatShipSnapshot.tryQuery(stock,center,10000F,1,false)==null,"WAVE2 miss");
            WaveContext.enter(WaveContext.WAVE1);
            for(float radius:new float[]{0F,10000F,ThreatShipSnapshot.MAX_RADIUS})for(boolean own:new boolean[]{false,true})
                compareLists(model(ships,owners,xs,ys,0F,0F,radius,1,own),
                        ThreatShipSnapshot.tryQuery(stock,center,radius,1,own),"WAVE1 exact candidates");
            ok(ThreatShipSnapshot.tryQuery(stock,null,10000F,1,false)==null,"null center");
            for(float radius:new float[]{Float.NaN,-5F,ThreatShipSnapshot.MAX_RADIUS+1F})
                ok(ThreatShipSnapshot.tryQuery(stock,center,radius,1,false)==null,"invalid radius "+radius);
            ok(ThreatShipSnapshot.tryQuery(stock,new Center(Float.NaN,0F),10000F,1,false)==null,"non-finite center");
            ok(ThreatShipSnapshot.tryQuery(null,center,10000F,1,false)==null,"null repo");
            ok(ThreatShipSnapshot.tryQuery(other,center,10000F,1,false)==null,"repo identity mismatch");
            ThreatShipSnapshot foreign=ThreatShipSnapshot.buildForTest(ships,owners,xs,ys);
            setSnapshotRepo(foreign,other);
            ThreatShipSnapshot.installForTest(foreign);
            ok(ThreatShipSnapshot.tryQuery(other,center,10000F,1,false)==null,"foreign repo type");
            ThreatShipSnapshot empty=ThreatShipSnapshot.buildForTest(new Object[0],new int[0],new float[0],new float[0]);
            setSnapshotRepo(empty,stock);
            ThreatShipSnapshot.installForTest(empty);
            ok(ThreatShipSnapshot.isEnabled(world),"installed repo loader");
            ok(ThreatShipSnapshot.tryQuery(stock,center,0F,1,false).isEmpty(),"empty hit is non-null");
            ThreatShipSnapshot.disableForTest();
            ok(ThreatShipSnapshot.tryQuery(stock,center,0F,1,false)==null,"disabled loader");
            ThreatShipSnapshot.installForTest(empty);
            ok(ThreatShipSnapshot.tryQuery(stock,center,0F,1,false).isEmpty(),"re-enabled empty hit");
            ThreatShipSnapshot.unpublish();
            ok(ThreatShipSnapshot.tryQuery(stock,center,0F,1,false)==null,"no current snapshot");
            eq(0,stockCalls.getInt(stock),"helper never calls stock getList on hit or miss");
            eq(0,otherCalls.getInt(other),"helper never calls foreign getList");
            p0Candidates(stock);
            System.out.println("PASS Item1 tryQuery: exact WAVE1 hits including empty; every invalid gate returns null; zero repo calls");
        } finally {
            WaveContext.clear();
            ThreatShipSnapshot.clearForTest();
        }
    }

    private static volatile Object escaped;
    public static final class NestedCenter {
        final Object repo;final Center center;List<Object> inner;
        NestedCenter(Object repo,Center center){this.repo=repo;this.center=center;}
        public Loc getLocation(){inner=ThreatShipSnapshot.tryQuery(repo,center,0,1,false);return center.getLocation();}
    }
    private static void p0Candidates(Object stock)throws Exception{
        int n=825;Object[] ships=new Object[n];int[] owners=new int[n];float[] x=new float[n],y=new float[n];
        for(int i=0;i<n;i++){ships[i]=new Object();owners[i]=i%2;}
        var snap=ThreatShipSnapshot.buildForTest(ships,owners,x,y);
        setSnapshotRepo(snap,stock);ThreatShipSnapshot.installForTest(snap);
        Center c=new Center(0,0);NestedCenter nested=new NestedCenter(stock,c);
        var held=ThreatShipSnapshot.tryQuery(stock,nested,0,1,true);var it=held.iterator();
        ok(it.next()==ships[0]&&nested.inner.size()==413,"reentrant center");
        for(int i=0;i<64;i++)ThreatShipSnapshot.tryQuery(stock,new Center(i*2000F,0),0,1,true);
        for(int i=1;i<n;i++)ok(it.next()==ships[i],"retained iterator across cache evictions");
        ok(!it.hasNext()&&held.get(5)==ships[5],"exhaustion preserves list");
        var empty1=ThreatShipSnapshot.tryQuery(stock,new Center(-60000,-60000),0,1,true);
        var empty2=ThreatShipSnapshot.tryQuery(stock,new Center(-80000,80000),0,1,true);
        ok(empty1.isEmpty()&&empty2.isEmpty(),"disjoint rectangles stay empty");
        empty1.add(ships[0]);ok(empty2.isEmpty()&&empty1.get(0)==ships[0],"private COW even for empty results");
        var liveView=ThreatShipSnapshot.tryQuery(stock,c,0,1,true);var liveIt=liveView.iterator();
        ok(liveIt.next()==ships[0],"bit cursor first");liveView.set(1,ships[3]);
        ok(liveIt.next()==ships[3],"iterator follows nonstructural COW set");liveIt.remove();
        ok(liveIt.next()==ships[2],"post-remove iterator cursor");
        var copy=ThreatShipSnapshot.tryQuery(stock,c,0,1,true);
        var second=ThreatShipSnapshot.tryQuery(stock,c,0,1,true);
        copy.set(0,null);var ci=copy.listIterator();ci.next();ci.remove();ci.add(null);
        copy.subList(1,20).clear();copy.clear();copy.add(ships[4]);
        ok(copy.size()==1&&second.get(0)==ships[0]&&second.size()==n&&held.size()==n,"mutable independent copies");
        var pool=java.util.concurrent.Executors.newFixedThreadPool(6);
        try{
            var work=new ArrayList<java.util.concurrent.Callable<Boolean>>();
            for(int t=0;t<6;t++)work.add(()->{
                WaveContext.enter(WaveContext.WAVE1);
                try{for(int i=0;i<1200;i++){
                    int k=i%2;var near=ThreatShipSnapshot.tryQuery(stock,c,0,k,false);
                    if(near.get(0)!=ships[1-k]||near.size()!=(k==0?412:413))return false;
                    if((i&63)==0)near.clear();
                }return true;}finally{WaveContext.clear();}
            });
            for(var r:pool.invokeAll(work))ok(r.get(),"six worker independent results");
        }finally{pool.shutdownNow();}
        var bean=(com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        for(int i=0;i<4000;i++)escaped=ThreatShipSnapshot.tryQuery(stock,c,0,0,true);
        int loops=12000;long before=bean.getCurrentThreadAllocatedBytes();
        for(int i=0;i<loops;i++)escaped=ThreatShipSnapshot.tryQuery(stock,c,0,0,true);
        double bytes=(bean.getCurrentThreadAllocatedBytes()-before)/(double)loops;
        System.out.printf(java.util.Locale.ROOT,"METRIC P0 threat repeated 825-hit query %.2f B/op%n",bytes);
        ok(bytes<256,"threat allocation guard");
        Center[] centers=new Center[64];for(int i=0;i<64;i++)centers[i]=new Center(i%8*2000,i/8*2000);
        for(int i=0;i<2000;i++)escaped=ThreatShipSnapshot.tryQuery(stock,centers[i&63],40000,0,false);
        before=bean.getCurrentThreadAllocatedBytes();
        for(int i=0;i<loops;i++){
            var side=ThreatShipSnapshot.tryQuery(stock,centers[i&63],40000,0,false);
            if(side.size()!=412||side.get(0)!=ships[1])throw new AssertionError("whole side row");
            escaped=side;
        }
        bytes=(bean.getCurrentThreadAllocatedBytes()-before)/(double)loops;
        System.out.printf(java.util.Locale.ROOT,"METRIC P0 threat rotating 64 rectangles, 412-hit owner row %.2f B/op%n",bytes);
        ok(bytes<256,"rotating whole-side allocation guard");
        // Even a query larger than the memoization limit must stay mutable and exact.
        var large=new Object[4097];Arrays.fill(large,ships[0]);
        snap=ThreatShipSnapshot.buildForTest(large,new int[4097],new float[4097],new float[4097]);
        setSnapshotRepo(snap,stock);ThreatShipSnapshot.installForTest(snap);
        var big=ThreatShipSnapshot.tryQuery(stock,c,0,0,true);ok(big instanceof ArrayList&&big.size()==4097,"large exact fallback");
        big.clear();ok(ThreatShipSnapshot.tryQuery(stock,c,0,0,true).size()==4097,"large fallback independent");
        // Random production memoized results vs the independent model, with
        // repeats, owner hash collisions, unplaced/null and partial rectangles.
        Random rnd=new Random(63961);
        for(int i=0;i<n;i++){
            owners[i]=i%3==0?0:i%3==1?4:8;
            if(i%101==0)ships[i]=null;
            x[i]=i%43==0?Float.NaN:(rnd.nextInt(20)-10)*2000F;
            y[i]=(rnd.nextInt(20)-10)*2000F;
        }
        snap=ThreatShipSnapshot.buildForTest(ships,owners,x,y);setSnapshotRepo(snap,stock);ThreatShipSnapshot.installForTest(snap);
        boolean[] unplaced=unplacedFlags(ships,owners,x,y);
        for(int i=0;i<900;i++){
            float cx=(rnd.nextInt(11)-5)*2000F,cy=(rnd.nextInt(11)-5)*2000F;
            float radius=i%5==0?40000F:(i%4)*2000F;int owner=(i%4)*4;boolean all=(i&1)!=0;
            var pos=new Center(cx,cy);var ref=model(ships,owners,x,y,unplaced,cx,cy,radius,owner,all);
            for(int rep=0;rep<2;rep++)compareLists(ref,ThreatShipSnapshot.tryQuery(stock,pos,radius,owner,all),"P0 production row/model");
        }
        escaped=null;
        System.out.println("PASS P0 threat: reentrant getter, interleaved/retained lists, mutations, evictions, six workers, oversized fallback, allocation budget");
    }
    private static final String CALLER="Fix4Caller";
    private static final class CallerLoader extends ClassLoader {
        CallerLoader(ClassLoader parent){super(parent);}
        Class<?> define(String internal,byte[] bytes){return defineClass(internal.replace('/','.'),bytes,0,bytes.length);}
    }

    /** Assemble the native site first, then use the same branch emitter as the production transformer. */
    private static java.lang.reflect.Method caller(CallerLoader loader,Class<?> repoClass)throws Exception{
        ClassNode n=new ClassNode();
        n.visit(V17,ACC_PUBLIC|ACC_SUPER,CALLER,null,"java/lang/Object",null);
        MethodNode m=new MethodNode(ACC_PUBLIC|ACC_STATIC,"scan","(L"+REPO+";Ljava/lang/Object;)Ljava/util/List;",null,null);
        n.methods.add(m);
        m.visitVarInsn(ALOAD,0);
        m.visitLdcInsn(org.objectweb.asm.Type.getObjectType(SHIP));
        var literal=m.instructions.getLast();
        m.visitMethodInsn(INVOKEVIRTUAL,REPO,"getList",ThreatShipSnapshotPatch.RLIST,false);
        var list=m.instructions.getLast();
        m.visitVarInsn(ASTORE,2);m.visitVarInsn(ALOAD,2);m.visitInsn(ARETURN);
        InsnList query=new InsnList();
        query.add(new VarInsnNode(ALOAD,1));query.add(new LdcInsnNode(5000F));
        query.add(new InsnNode(ICONST_1));query.add(new InsnNode(ICONST_1));
        query.add(new MethodInsnNode(INVOKESTATIC,ThreatShipSnapshotPatch.SNAPSHOT,"tryQuery",ThreatShipSnapshotPatch.QUERY,false));
        ThreatShipSnapshotPatch.guardVanillaSite(m,literal,list,query);
        var h=new Hierarchy(loader,n);
        var out=new NonLoadingClassWriter(h);n.accept(out);
        byte[] bytes=out.toByteArray();BytecodeChecks.verify(bytes,h);
        return loader.define(CALLER,bytes).getMethod("scan",repoClass,Object.class);
    }

    private static void assertNative(java.lang.reflect.Method caller,Object repo,Center center,List<Object> nativeList,String label)throws Exception{
        @SuppressWarnings("unchecked") List<Object> actual=(List<Object>)caller.invoke(null,repo,center);
        ok(actual==nativeList,label+": exact list object");
        compareLists(nativeList,actual,label);
    }

    private static void splitShipCallerTest()throws Exception{
        ClassNode repoNode=read(fakeRepoBytes(REPO));
        repoNode.visitField(ACC_PUBLIC,"key","Ljava/lang/Class;",null,null);
        repoNode.visitField(ACC_PUBLIC,"childList","Ljava/util/List;",null,null);
        repoNode.visitField(ACC_PUBLIC,"marker","Ljava/lang/RuntimeException;",null,null);
        var lookup=repoNode.methods.stream().filter(m->"getList".equals(m.name)).findFirst().orElseThrow();
        var prefix=new MethodNode();
        var healthy=new org.objectweb.asm.Label();
        var normal=new org.objectweb.asm.Label();
        prefix.visitVarInsn(ALOAD,0);prefix.visitFieldInsn(GETFIELD,REPO,"marker","Ljava/lang/RuntimeException;");
        prefix.visitInsn(DUP);prefix.visitJumpInsn(IFNULL,healthy);prefix.visitInsn(ATHROW);
        prefix.visitLabel(healthy);prefix.visitInsn(POP);
        prefix.visitVarInsn(ALOAD,1);prefix.visitVarInsn(ALOAD,0);prefix.visitFieldInsn(GETFIELD,REPO,"key","Ljava/lang/Class;");
        prefix.visitJumpInsn(IF_ACMPNE,normal);
        prefix.visitVarInsn(ALOAD,0);prefix.visitFieldInsn(GETFIELD,REPO,"childList","Ljava/util/List;");prefix.visitInsn(ARETURN);
        prefix.visitLabel(normal);
        lookup.instructions.insert(prefix.instructions);
        var w=new ClassWriter(ClassWriter.COMPUTE_FRAMES|ClassWriter.COMPUTE_MAXS);repoNode.accept(w);
        ChildLoader parent=new ChildLoader(Map.of(SHIP,simpleClass(SHIP,"java/lang/Object"),REPO,w.toByteArray()));
        CallerLoader child=new CallerLoader(parent);
        Class<?> parentShip=parent.get(SHIP), childShip=child.define(SHIP,simpleClass(SHIP,"java/lang/Object")), repoClass=parent.get(REPO);
        ok(childShip!=parentShip&&childShip.getName().equals(parentShip.getName())&&repoClass.getClassLoader()==parent,
                "same binary Ship name, distinct classes; repository is parent-defined");
        var scan=caller(child,repoClass);
        var parentList=new ArrayList<>(List.of(new Object()));
        var childList=new ArrayList<>(List.of(new Object()));
        Object repo=repoClass.getConstructor(List.class).newInstance(parentList);
        repoClass.getField("key").set(repo,childShip);repoClass.getField("childList").set(repo,childList);
        var center=new Center(0F,0F);
        ok(repoClass.getMethod("getList",Class.class).invoke(repo,parentShip)==parentList,"parent literal counterexample");
        ok(repoClass.getMethod("getList",Class.class).invoke(repo,childShip)==childList,"child literal counterexample");
        ok(scan.invoke(null,repo,center)==childList,"patched caller keeps child literal");
        RuntimeException marker=new IllegalStateException("unique marker");repoClass.getField("marker").set(repo,marker);
        try{scan.invoke(null,repo,center);throw new AssertionError("required marker exception");}
        catch(java.lang.reflect.InvocationTargetException thrown){ok(thrown.getCause()==marker,"identical marker propagated");}
        repoClass.getField("marker").set(repo,null);repoClass.getField("childList").set(repo,null);
        ok(scan.invoke(null,repo,center)==null,"literal getList null passes through unmodified");
        System.out.println("PASS Item1 verified split-loader caller: child Class key and list identity, exact exception instance and null");
    }

    /** A repo subtype in a child URL loader delegates Ship resolution to the parent fixture. */
    private static void childLoaderFallbackTest() throws Exception {
        ChildLoader parent = new ChildLoader(Map.of(
                BASE, simpleClass(BASE, "java/lang/Object"),
                SHIP, simpleClass(SHIP, BASE),
                REPO, fakeRepoBytes(REPO)));
        Class<?> shipClass = parent.get(SHIP);
        Class<?> repoClass = parent.get(REPO);
        String name = "Fix3DelegatingRepo";
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC | Opcodes.ACC_SUPER, name, null, REPO, null);
        var init = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "(Ljava/util/List;)V", null, null);
        init.visitCode();
        init.visitVarInsn(Opcodes.ALOAD, 0);
        init.visitVarInsn(Opcodes.ALOAD, 1);
        init.visitMethodInsn(Opcodes.INVOKESPECIAL, REPO, "<init>", "(Ljava/util/List;)V", false);
        init.visitInsn(Opcodes.RETURN);
        init.visitMaxs(2, 2);
        init.visitEnd();
        cw.visitEnd();
        Path directory = Files.createTempDirectory("ct-delegating-repo");
        Path body = directory.resolve(name + ".class");
        try {
            Files.write(body, cw.toByteArray());
            try (URLClassLoader child = new URLClassLoader(new URL[]{directory.toUri().toURL()}, parent)) {
                Class<?> subtype = Class.forName(name, true, child);
                ok(subtype.getSuperclass() == repoClass && subtype.getClassLoader() == child
                        && Class.forName(shipClass.getName(), false, child) == shipClass,
                        "child URL loader owns custom repo but delegates Ship to parent");
                Object first = shipClass.getConstructor().newInstance();
                Object second = shipClass.getConstructor().newInstance();
                Object repo = subtype.getConstructor(List.class).newInstance(new ArrayList<>(List.of(second, first, second)));
                @SuppressWarnings("unchecked")
                List<Object> nativeList = (List<Object>) subtype.getMethod("getList", Class.class).invoke(repo, shipClass);
                eq(nativeList.size(), 3, "fixture is nonempty and includes a duplicate");
                ThreatShipSnapshot snap = ThreatShipSnapshot.buildForTest(
                        new Object[]{first}, new int[]{1}, new float[]{0F}, new float[]{0F});
                setSnapshotRepo(snap, repo);
                ThreatShipSnapshot.installForTest(snap);
                ok(ThreatShipSnapshot.isEnabled(child), "fixture exercises fallback for an eligible child loader");
                var scan=caller(new CallerLoader(child),repoClass);
                Center center = new Center(0F, 0F);
                WaveContext.enter(WaveContext.WAVE1);
                assertNative(scan,repo,center,nativeList,"child repo WAVE1");
                WaveContext.clear(); // SAFE lane has no wave marker.
                assertNative(scan,repo,center,nativeList,"child repo SAFE");
                WaveContext.enter(WaveContext.WAVE2);
                assertNative(scan,repo,center,nativeList,"child repo WAVE2");
                WaveContext.enter(WaveContext.WAVE1);
                ThreatShipSnapshot.unpublish();
                assertNative(scan,repo,center,nativeList,"child repo invalidated");
                System.out.println("PASS Item1 child URLClassLoader: stock getList identity/order retained in WAVE1/SAFE/WAVE2/invalidated");
            }
        } finally {
            WaveContext.clear();
            ThreatShipSnapshot.resetForTest();
            Files.deleteIfExists(body);
            Files.deleteIfExists(directory);
        }
    }

    // A child-defined Ship subtype overrides the getter. If the transformer asks twice,
    // the exception escapes *before* tryQuery, including on a SAFE/no-snapshot miss.
    public static class OwnerProbe {
        public int calls;
        public final RuntimeException duplicate=new IllegalStateException("duplicate owner read");
        public int getOwner(){return -1;}
        public final int countedOwner(){if(++calls!=1)throw duplicate;return 7;}
        public Loc getLocation(){return new Center(0F,0F).getLocation();}
    }
    public static class OwnerRepo {
        public final List<Object> nativeList=new ArrayList<>(List.of(new Object()));
        public RuntimeException marker;
        public int calls;
        public List<Object> getList(Class<?> key){calls++;if(marker!=null)throw marker;return nativeList;}
    }
    private static byte[] fixtureBytes(ClassNode n){
        var w=new ClassWriter(ClassWriter.COMPUTE_MAXS|ClassWriter.COMPUTE_FRAMES);n.accept(w);return w.toByteArray();
    }
    private static void storedOwnerTest(VersionProfile profile)throws Exception{
        String oo=profile.isRc10()?OBJECT_AI:OO_OO, e=ThreatShipSnapshotPatch.ENGINE, ed="L"+e+";", rd="L"+REPO+";";
        String own=profile.isRc10()?ThreatShipSnapshotPatch.OO_OWN_RC10:ThreatShipSnapshotPatch.OO_OWN_RC8;
        String probe=OwnerProbe.class.getName().replace('.','/'), sub="Fix5CountingShip";
        var shipSub=read(simpleClass(sub,SHIP));
        var getter=shipSub.visitMethod(ACC_PUBLIC,"getOwner","()I",null,null);
        getter.visitVarInsn(ALOAD,0);getter.visitMethodInsn(INVOKEVIRTUAL,probe,"countedOwner","()I",false);getter.visitInsn(IRETURN);
        var engine=read(simpleClass(e,"java/lang/Object"));
        engine.visitField(ACC_PUBLIC|ACC_STATIC,"instance",ed,null,null);engine.visitField(ACC_PUBLIC|ACC_STATIC,"repo",rd,null,null);
        var singleton=engine.visitMethod(ACC_PUBLIC|ACC_STATIC,"getInstance","()"+ed,null,null);
        singleton.visitFieldInsn(GETSTATIC,e,"instance",ed);singleton.visitInsn(ARETURN);
        var objects=engine.visitMethod(ACC_PUBLIC,"getObjects","()"+rd,null,null);
        objects.visitFieldInsn(GETSTATIC,e,"repo",rd);objects.visitInsn(ARETURN);
        var carrier=read(simpleClass(oo,"java/lang/Object"));
        carrier.visitField(ACC_PUBLIC,own,SHIP_DESC,null,null);
        carrier.visitField(ACC_PUBLIC,"result","Ljava/util/List;",null,null);
        var scan=carrier.visitMethod(ACC_PUBLIC,"scan","(FFFL"+oo+"$o;)V",null,null);
        scan.visitMethodInsn(INVOKESTATIC,e,"getInstance","()"+ed,false);scan.visitVarInsn(ASTORE,5);
        scan.visitVarInsn(ALOAD,0);scan.visitFieldInsn(GETFIELD,oo,own,SHIP_DESC);
        scan.visitMethodInsn(INVOKEVIRTUAL,SHIP,"getOwner","()I",false);scan.visitVarInsn(ISTORE,6);
        scan.visitVarInsn(ALOAD,5);scan.visitMethodInsn(INVOKEVIRTUAL,e,"getObjects","()"+rd,false);
        scan.visitLdcInsn(org.objectweb.asm.Type.getObjectType(SHIP));
        scan.visitMethodInsn(INVOKEVIRTUAL,REPO,"getList",ThreatShipSnapshotPatch.RLIST,false);scan.visitVarInsn(ASTORE,7);
        scan.visitVarInsn(ALOAD,0);scan.visitVarInsn(ALOAD,7);scan.visitFieldInsn(PUTFIELD,oo,"result","Ljava/util/List;");scan.visitInsn(RETURN);

        byte[] original=fixtureBytes(carrier);
        var patch=new ThreatShipSnapshotPatch();
        var plan=patch.inspect(carrier);ok(plan.matched(),"owner fixture accepted by production inspect");
        // Negative gates: integer overwrite/increment, high half of a wide store, and a path skipping the definition.
        for(int k=0;k<4;k++){
            var bad=read(original);var m=byDesc(bad,"(FFFL"+oo+"$o;)V");
            var store=real(m).stream().filter(i->i.getOpcode()==ISTORE).findFirst().orElseThrow();
            var altered=new InsnList();
            if(k==0){altered.add(new InsnNode(ICONST_1));altered.add(new VarInsnNode(ISTORE,6));}
            if(k==1)altered.add(new IincInsnNode(6,1));
            if(k==2){altered.add(new InsnNode(LCONST_0));altered.add(new VarInsnNode(LSTORE,5));}
            if(k==3){var skip=new LabelNode();altered.add(skip);m.instructions.insert(new JumpInsnNode(GOTO,skip));}
            m.instructions.insert(store,altered);
            ok(!patch.inspect(bad).matched(),"unproven owner slot rejected: "+k);
        }
        patch.apply(carrier,plan);
        byte[] patched=fixtureBytes(carrier);
        var checked=BytecodeChecks.verify(original,patched,new Hierarchy(ClassLoader.getSystemClassLoader(),carrier));
        ok(patch.postVerify(read(original),checked),"production replacement verified against fixture original");
        var world=new ChildLoader(Map.of(oo,patched,oo+"$o",simpleClass(oo+"$o","java/lang/Object"),
                e,fixtureBytes(engine),SHIP,simpleClass(SHIP,probe),sub,fixtureBytes(shipSub),
                REPO,simpleClass(REPO,OwnerRepo.class.getName().replace('.','/'))));
        var ec=world.get(e);var repo=(OwnerRepo)world.get(REPO).getConstructor().newInstance();
        ec.getField("instance").set(null,ec.getConstructor().newInstance());ec.getField("repo").set(null,repo);
        var cc=world.get(oo);Object receiver=cc.getConstructor().newInstance();
        var caller=cc.getMethod("scan",float.class,float.class,float.class,world.get(oo+"$o"));
        var ship=(OwnerProbe)world.get(sub).getConstructor().newInstance();cc.getField(own).set(receiver,ship);
        var source=cc.getField("result");
        try{
            WaveContext.clear();ThreatShipSnapshot.resetForTest();
            caller.invoke(receiver,0F,0F,5000F,null);
            ok(ship.calls==1&&repo.calls==1&&source.get(receiver)==repo.nativeList,"SAFE: one owner read, original getList reference");
            ship.calls=0;repo.marker=new IllegalStateException("original getList exception");
            try{caller.invoke(receiver,0F,0F,5000F,null);throw new AssertionError("getList exception required");}
            catch(java.lang.reflect.InvocationTargetException ex){ok(ex.getCause()==repo.marker&&ex.getCause()!=ship.duplicate,
                    "original getList exception not preempted by a second owner read");}
            ok(ship.calls==1&&repo.calls==2,"throwing miss: once each");
            ship.calls=0;
            Object friend=new Object(),enemy=new Object(),other=new Object();
            var snap=ThreatShipSnapshot.buildForTest(new Object[]{friend,enemy,other},new int[]{7,8,9},
                    new float[]{0F,0F,0F},new float[]{0F,0F,0F});
            setSnapshotRepo(snap,repo);ThreatShipSnapshot.installForTest(snap);WaveContext.enter(WaveContext.WAVE1);
            caller.invoke(receiver,0F,0F,5000F,null);
            @SuppressWarnings("unchecked") List<Object> selected=(List<Object>)source.get(receiver);
            compareLists(List.of(enemy,other),selected,"WAVE1 excludes only stored owner 7");
            ok(ship.calls==1&&repo.calls==2,"WAVE1 hit: one getter, zero native fallback calls");
            System.out.println("PASS Item1 M06-R5 production apply: SAFE list identity/getList marker identity/WAVE1 stored-owner filter; getter calls=1/1/1; four drift negatives");
        }finally{WaveContext.clear();ThreatShipSnapshot.resetForTest();}
    }

    private static void cleanupTest() {
        ThreatShipSnapshot.installForTest(ThreatShipSnapshot.buildForTest(new Object[0], new int[0], new float[0], new float[0]));
        ok(ThreatShipSnapshot.isActive(), "installForTest makes snapshot active");
        ThreatShipSnapshot.unpublish();
        ok(!ThreatShipSnapshot.isActive(), "ThreatShipSnapshot.unpublish resets CURRENT/isActive");
        ThreatShipSnapshot.clearForTest();
        ok(!ThreatShipSnapshot.isActive(), "clearForTest leaves CURRENT null");

        MissileCandidateRegistry.beginBatch();
        Object wing = new Object();
        MissileCandidateRegistry.installForTest(MissileCandidateRegistry.buildForTest(wing, new Object(), new Object(),
                0F, 0F, 300F, 0F, 0F, 10F, new Object[0], new float[0], new float[0], new float[0]));
        ok(MissileCandidateRegistry.find(wing) != null, "installForTest publishes registry snapshot");
        long epoch = MissileCandidateRegistry.epoch();
        MissileCandidateRegistry.unpublish();
        ok(MissileCandidateRegistry.find(wing) == null, "MissileCandidateRegistry.unpublish clears snapshots");
        eq(MissileCandidateRegistry.epoch(), epoch, "unpublish keeps the epoch");
        MissileCandidateRegistry.beginBatch();
        ok(MissileCandidateRegistry.epoch() > epoch, "beginBatch advances the epoch");
        ok(MissileCandidateRegistry.find(wing) == null, "beginBatch clears snapshots");
        System.out.println("PASS Item1 cleanup: ThreatShipSnapshot.unpublish -> isActive=false; MissileCandidateRegistry.unpublish/beginBatch clear snapshots "
                + "(serial cleanup covered by FighterLaneFixture; pool-fail unpublish path not constructible offline)");
    }

    // ------------------------------------------------------------------ dual patch orders

    private static void dryRunOrders(ClassLoader loader, VersionProfile profile, boolean rc10) throws Exception {
        String ooClass = rc10 ? OBJECT_AI : OO_OO;
        String ooDesc = rc10 ? "(FFFLcom/fs/starfarer/combat/ai/Object$o;)V" : "(FFFLcom/fs/starfarer/combat/ai/ooOO$o;)V";
        List<String> names = List.of("snapshot", "fastloop", "nocopy");
        List<List<String>> orders = permutations(names);
        eq(orders.size(), 6, "6 permutations");
        Config config = new Config(new Properties());
        Map<String, CombatPatch> patches = new HashMap<>();
        patches.put("snapshot", new ThreatShipSnapshotPatch());
        patches.put("fastloop", new AiThreatEvalFastloopPatch());
        patches.put("nocopy", new AiIncomingThreatNoCopyPatch());
        for (CombatPatch p : patches.values()) ok(p.defaultEnabled(), p.id() + " must be default ON");
        eq(patches.get("snapshot").id(), "fighter-ai-leader-threat-snapshot", "snapshot patch id");
        eq(patches.get("fastloop").id(), "ai-threat-eval-fastloop", "fastloop patch id");
        eq(patches.get("nocopy").id(), "ai-incoming-threat-nocopy", "nocopy patch id");

        byte[] rawD = resource(D), rawOO = resource(ooClass);
        long tcD = tryCatchTotal(read(rawD)), tcOO = tryCatchTotal(read(rawOO));
        int[] orderCount = new int[6];
        for (List<String> order : orders) {
            // Each order starts disabled; mutation and postVerify do not constitute a commit.
            ThreatShipSnapshot.resetForTest();
            ok(!ThreatShipSnapshot.isEnabled(loader), "snapshot path disabled before patch apply, order " + order);
            // ---- target D
            ClassNode d = read(rawD);
            try (var scope = profile.enter()) {
                for (String name : order) {
                    CombatPatch p = patches.get(name);
                    if (!p.targetCandidateFilter(D)) continue;
                    MatchPlan plan = p.inspect(d);
                    ok(plan.matched(), p.id() + " inspect on fresh D (order " + order + ")");
                    plan = p.inspectDependencies(loader, d, plan);
                    ok(plan.matched(), p.id() + " inspectDependencies on fresh D (order " + order + ")");
                    p.apply(d, plan);
                    ok(p.postVerify(d), p.id() + " postVerify after apply on D (order " + order + ")");
                }
                verifyComposed(loader,rawD,d,order,patches);
                // D has both <init>(Ship, D$Oo) and the private threat evaluator with the same descriptor.
                MethodNode dNew = byPrivateDesc(d, D_NEW_DESC);
                eq(countField(dNew, D, "o00000"), 1, "D.new keeps exactly 1 owner-ship read (32 -> 1), order " + order);
                eq((int) d.methods.stream().filter(m -> m.desc.equals(D_STATIC_DESC)).count(), 1, "D static threat scan still present");
                eq((int) tryCatchTotal(d), (int) tcD, "D try/catch count unchanged, order " + order);
            }
            ok(!ThreatShipSnapshot.isEnabled(loader), "apply/postVerify alone must not enable the snapshot path, order " + order);
            patches.get("snapshot").onCommit(loader, D);
            ok(ThreatShipSnapshot.isEnabled(loader), "onCommit enables the committing loader, order " + order);
            try (URLClassLoader unrelated = new URLClassLoader(new URL[0], loader)) {
                ok(!ThreatShipSnapshot.isEnabled(unrelated), "unrelated loader must remain disabled, order " + order);
            }

            // ---- target ooOO / Object
            ClassNode oo = read(rawOO);
            try (var scope = profile.enter()) {
                for (String name : order) {
                    CombatPatch p = patches.get(name);
                    if (!p.targetCandidateFilter(ooClass)) continue;
                    MatchPlan plan = p.inspect(oo);
                    ok(plan.matched(), p.id() + " inspect on fresh " + ooClass + " (order " + order + ")");
                    plan = p.inspectDependencies(loader, oo, plan);
                    ok(plan.matched(), p.id() + " inspectDependencies on fresh " + ooClass + " (order " + order + ")");
                    p.apply(oo, plan);
                    ok(p.postVerify(oo), p.id() + " postVerify after apply on " + ooClass + " (order " + order + ")");
                }
                verifyComposed(loader,rawOO,oo,order,patches);
                MethodNode incoming = byDesc(oo, ooDesc);
                ok(incoming.tryCatchBlocks == null || incoming.tryCatchBlocks.isEmpty(), "4-arg incoming scan has 0 try/catch, order " + order);
                eq(countInvoke(incoming, SHIP, "getGroups", "()Ljava/util/List;"), 1, "getGroups==1, order " + order);
                eq(countInvoke(incoming, "com/fs/starfarer/combat/systems/WeaponGroup", "getWeapons", "()Ljava/util/List;"), 1,
                        "getWeapons==1, order " + order);
                eq(countInvokeAnyOwner(incoming, "getThreatAmount"), 1, "getThreatAmount==1, order " + order);
                eq(countTypeInsn(incoming, Opcodes.INSTANCEOF, "java/util/RandomAccess"), 2,
                        "patched-state INSTANCEOF RandomAccessLoop==2, order " + order);
                eq(countInvoke(incoming, "java/util/List", "get", "(I)Ljava/lang/Object;"), 2, "List.get==2, order " + order);
                eq(countInit(incoming, "java/util/ArrayList", "(Ljava/util/Collection;)V"), 2, "ArrayList(Collection)==2, order " + order);
                eq((int) tryCatchTotal(oo), (int) tcOO, "no try/catch added to " + ooClass + ", order " + order);
            }
            orderCount[orders.indexOf(order)]++;
        }
        for (int c : orderCount) eq(c, 1, "each order executed once");
        System.out.println("PASS Item1 dual-order dry-run: 6/6 orders on D and on " + ooClass + "; recomputed frames, BytecodeChecks.verify and composed postVerify pass; "
                + "D owner-ship reads=1, D static scan present, D tryCatch unchanged; incoming getGroups=1 getWeapons=1 getThreatAmount=1 "
                + "INSTANCEOF java/util/RandomAccess=2 List.get=2 ArrayList(Collection)=2 tryCatch=0 (class tryCatch unchanged); " + tcOO + " class handlers");
    }

    private static void verifyComposed(ClassLoader loader,byte[] raw,ClassNode edited,List<String> order,
            Map<String,CombatPatch> patches)throws Exception{
        var h=new Hierarchy(loader,edited);var w=new NonLoadingClassWriter(h);edited.accept(w);
        ClassNode checked=BytecodeChecks.verify(raw,w.toByteArray(),h);
        for(String name:order){
            CombatPatch p=patches.get(name);
            if(p.targetCandidateFilter(checked.name))
                ok(p.postVerify(checked),p.id()+" postVerify on composed, frame-verified "+checked.name+" "+order);
        }
        ok(patches.get("snapshot").postVerify(read(raw),checked),"original/final snapshot postVerify "+checked.name+" "+order);
    }

    private static MethodNode byDesc(ClassNode n, String desc) {
        List<MethodNode> hits = new ArrayList<>();
        for (MethodNode m : n.methods) if (m.desc.equals(desc)) hits.add(m);
        eq(hits.size(), 1, "unique method with desc " + desc + " in " + n.name);
        return hits.get(0);
    }

    private static MethodNode byPrivateDesc(ClassNode n, String desc) {
        List<MethodNode> hits = new ArrayList<>();
        for (MethodNode m : n.methods) {
            if (!m.desc.equals(desc)) continue;
            if ((m.access & (Opcodes.ACC_PRIVATE | Opcodes.ACC_STATIC | Opcodes.ACC_ABSTRACT | Opcodes.ACC_NATIVE))
                    != Opcodes.ACC_PRIVATE) continue;
            var a = real(m);
            if (!a.isEmpty() && a.get(0) instanceof org.objectweb.asm.tree.LdcInsnNode l
                    && "Computing ship threat".equals(l.cst)) hits.add(m);
        }
        eq(hits.size(), 1, "unique private threat evaluator with desc " + desc + " in " + n.name);
        return hits.get(0);
    }

    private static void compareLists(List<Object> expected, List<Object> actual, String label) {
        if (expected == null || actual == null) {
            if (expected == actual) return;
            throw new AssertionError(label + ": null mismatch expected=" + (expected == null ? "null" : expected.size())
                    + " actual=" + (actual == null ? "null" : actual.size()));
        }
        if (expected.size() != actual.size()) {
            throw new AssertionError(label + ": size expected=" + expected.size() + " actual=" + actual.size()
                    + " expectedHead=" + head(expected) + " actualHead=" + head(actual));
        }
        for (int i = 0; i < expected.size(); i++) {
            if (expected.get(i) != actual.get(i)) {
                throw new AssertionError(label + ": identity/order mismatch at index " + i + " expected=" + expected.get(i)
                        + " actual=" + actual.get(i));
            }
        }
    }

    private static String head(List<Object> list) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < Math.min(6, list.size()); i++) sb.append(i > 0 ? "," : "").append(System.identityHashCode(list.get(i)));
        return sb.append("]").toString();
    }
}
