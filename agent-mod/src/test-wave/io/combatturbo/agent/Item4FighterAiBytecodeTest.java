package io.combatturbo.agent;

import static io.combatturbo.agent.TrackBTestSupport.*;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Random;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;

/**
 * Item 4 offline verification: FighterAI.isValidTarget / M.fighterNeedsRefit bytecode contract on the live
 * game jar of the current slot, plus a randomized stock ObjectRepository membership equivalence check.
 * args[0] = starsector-core directory, args[1] = expected profile (RC8|RC10).
 */
public final class Item4FighterAiBytecodeTest {
    private static final String LOOKUP = "io/combatturbo/agent/FighterTargetLookup";

    public static void main(String[] args) throws Exception {
        ok(args.length >= 2, "usage: Item4FighterAiBytecodeTest <coreDir> <RC8|RC10>");
        ClassLoader loader = ClassLoader.getSystemClassLoader();
        String profile = VersionProfile.detect(loader).name();
        eq(profile, args[1], "VersionProfile.detect(system loader) must match expected slot");

        Config config = new Config(new Properties());
        FighterAiTargetWingFastpathPatch patch = new FighterAiTargetWingFastpathPatch();
        ok(patch.defaultEnabled(), "fighter-ai-target-wing-fastpath must be default ON");
        eq(patch.id(), "fighter-ai-target-wing-fastpath", "patch id");
        PatchEngine engine = new PatchEngine(config, List.of(patch), false);

        byte[] rawFighter = resource(FIGHTER);
        byte[] rawM = resource(M);
        byte[] outFighter = engine.transform(loader, FIGHTER, null, null, rawFighter);
        byte[] outM = engine.transform(loader, M, null, null, rawM);
        ok(outFighter != null, "FighterAI must be transformed by " + patch.id());
        ok(outM != null, "M must be transformed by " + patch.id());

        // Idempotency: a second pass returns no new bytes and inspect() now misses.
        ok(engine.transform(loader, FIGHTER, null, null, outFighter) == null,
                "second transform of FighterAI must be a no-op (ownership marker)");
        ok(engine.transform(loader, M, null, null, outM) == null,
                "second transform of M must be a no-op (ownership marker)");
        ok(!patch.inspect(read(outFighter)).matched(), "inspect() on patched FighterAI must miss");
        ok(!patch.inspect(read(outM)).matched(), "inspect() on patched M must miss");
        ok(patch.inspect(read(rawFighter)).matched(), "inspect() on stock FighterAI must hit (control)");

        ClassNode beforeFighter = read(rawFighter), afterFighter = read(outFighter);
        ClassNode beforeM = read(rawM), afterM = read(outM);

        // Class shape untouched.
        for (String label : List.of("FighterAI", "M")) {
            ClassNode b = label.equals("FighterAI") ? beforeFighter : beforeM;
            ClassNode a = label.equals("FighterAI") ? afterFighter : afterM;
            eq(a.methods.size(), b.methods.size(), label + " method count unchanged");
            eq(a.fields.size(), b.fields.size(), label + " field count unchanged");
            eq(tryCatchTotal(a), tryCatchTotal(b), label + " try/catch count unchanged");
            eq(a.access, b.access, label + " class access unchanged");
            eq(a.superName, b.superName, label + " superclass unchanged");
        }

        // isValidTarget contract.
        MethodNode beforeTarget = beforeMethod(beforeFighter, "isValidTarget");
        MethodNode afterTarget = afterMethod(afterFighter, "isValidTarget");
        eq(countInvoke(afterTarget, REPO, "getList"), 0, "isValidTarget: ObjectRepository.getList must be gone");
        eq(countInvoke(afterTarget, "java/util/List", "contains"), 0, "isValidTarget: List.contains must be gone");
        eq(countInvoke(afterTarget, LOOKUP, "contains", "(Ljava/lang/Object;Ljava/lang/Object;)Z"), 1,
                "isValidTarget: exactly one FighterTargetLookup.contains(Object,Object) call");
        eq(countInvoke(afterTarget, LOOKUP, "contains"), 1, "isValidTarget: no other FighterTargetLookup.contains overloads");
        eq(countInvoke(afterTarget, SHIP, "isHulk"), 1, "isValidTarget: Ship.isHulk kept");
        eq(countInvokeAnyOwner(afterTarget, "isExpired"), 1, "isValidTarget: non-Ship isExpired branch kept");
        eq(countTypeInsn(afterTarget, org.objectweb.asm.Opcodes.INSTANCEOF, SHIP), 1,
                "isValidTarget: instanceof Ship branch kept");
        eq(countTypeInsn(afterTarget, org.objectweb.asm.Opcodes.CHECKCAST, SHIP), 1,
                "isValidTarget: checkcast Ship branch kept");

        List<AbstractInsnNode> realTarget = real(afterTarget);
        int nullChecks = 0;
        for (int i = 0; i + 1 < realTarget.size(); i++) {
            if (realTarget.get(i) instanceof VarInsnNode v && v.getOpcode() == org.objectweb.asm.Opcodes.ALOAD && v.var == 2
                    && realTarget.get(i + 1) instanceof JumpInsnNode j
                    && j.getOpcode() == org.objectweb.asm.Opcodes.IFNULL) nullChecks++;
        }
        eq(nullChecks, 1, "isValidTarget: local-2 null check (aload_2; ifnull) kept");
        eq(countInvoke(afterTarget, REPO, "contains"), 0, "isValidTarget: direct ObjectRepository.contains not used");
        System.out.println("PASS Item4 " + profile + " FighterAI.isValidTarget: getList=0 List.contains=0 lookup.contains=1 "
                + "isHulk=1 isExpired=1 instanceof/checkcast Ship=1/1 aload_2;ifnull=1");

        // M.fighterNeedsRefit contract: getWingMembers -> getMembers, .size() untouched.
        MethodNode beforeRefit = method(beforeM, "fighterNeedsRefit", null);
        MethodNode afterRefit = method(afterM, "fighterNeedsRefit", beforeRefit.desc);
        eq(countInvoke(afterRefit, M, "getWingMembers"), 0, "fighterNeedsRefit: getWingMembers must be gone");
        eq(countInvoke(afterRefit, M, "getMembers"), 1, "fighterNeedsRefit: exactly one getMembers call");
        List<AbstractInsnNode> realRefit = real(afterRefit);
        boolean sizeFollows = false;
        for (int i = 0; i + 1 < realRefit.size(); i++) {
            if (realRefit.get(i) instanceof MethodInsnNode mi && mi.owner.equals(M) && mi.name.equals("getMembers")
                    && realRefit.get(i + 1) instanceof MethodInsnNode n
                    && n.owner.equals("java/util/List") && n.name.equals("size") && n.desc.equals("()I")) sizeFollows = true;
        }
        ok(sizeFollows, "fighterNeedsRefit: getMembers must be followed immediately by List.size()");
        eq(real(afterRefit).size(), real(beforeRefit).size(),
                "fighterNeedsRefit: real instruction count unchanged (getWingMembers -> getMembers is a 1:1 node replacement)");

        // Public M.getWingMembers keeps new ArrayList(getMembers()).
        MethodNode gwmBefore = method(beforeM, "getWingMembers", null);
        MethodNode gwmAfter = method(afterM, "getWingMembers", gwmBefore.desc);
        ok(signatures(gwmAfter).equals(signatures(gwmBefore)), "M.getWingMembers bytecode must be untouched");
        ok(countTypeInsn(gwmAfter, org.objectweb.asm.Opcodes.NEW, "java/util/ArrayList") == 1,
                "getWingMembers still constructs ArrayList");
        eq(countInit(gwmAfter, "java/util/ArrayList", "(Ljava/util/Collection;)V"), 1,
                "getWingMembers still calls ArrayList(Collection)");
        eq(countInvoke(gwmAfter, M, "getMembers"), 1, "getWingMembers still calls getMembers");
        eq(countOpcode(gwmAfter, org.objectweb.asm.Opcodes.ARETURN), 1, "getWingMembers returns a List");
        System.out.println("PASS Item4 " + profile + " M.fighterNeedsRefit: getWingMembers=0 getMembers=1 size() follows; "
                + "M.getWingMembers unchanged (new ArrayList(getMembers()) intact); class counts + tryCatch unchanged; second pass no-op");

        repositoryEquivalence(profile);
    }

    private static MethodNode beforeMethod(ClassNode n, String name) {
        return uniqueMethod(n, name);
    }

    private static MethodNode afterMethod(ClassNode n, String name) {
        return uniqueMethod(n, name);
    }

    // ---------------------------------------------------------------- ObjectRepository world

    @SuppressWarnings("unchecked")
    private static void repositoryEquivalence(String profile) throws Exception {
        int seed = 0x51F7E2;
        Random rnd = new Random(seed);
        ChildLoader world = syntheticWorld();
        Class<?> shipC = world.get(SHIP);
        Class<?> baseC = world.get(BASE);
        int nShip = 48, nBase = 24, poolSize = nShip + nBase;

        Object[] pool = new Object[poolSize];
        for (int i = 0; i < nShip; i++) pool[i] = shipC.getConstructor().newInstance();
        for (int i = 0; i < nBase; i++) pool[nShip + i] = baseC.getConstructor().newInstance();

        // Real fs.common classes, defined by the same child loader as the synthetic Ship/BaseEntity.
        // The game's own Ship class cannot be loaded on JDK 21 (dotted member names), and
        // ObjectRepository resolves Ship.class through its own loader; both sides must agree.
        ok(resource("com/fs/util/container/repo/ObjectRepository") != null, "real ObjectRepository bytes from fs.common");
        Class<?> repoC = world.get("com/fs/util/container/repo/ObjectRepository");
        ok(repoC.getClassLoader() == world, "ObjectRepository is the fs.common class, defined by the synthetic world loader");
        Object repo = repoC.getConstructor().newInstance();
        Method add = repoC.getMethod("add", Object.class);
        Method remove = repoC.getMethod("remove", Object.class);
        Method contains = repoC.getMethod("contains", Object.class);
        Method getList = repoC.getMethod("getList", Class.class);

        boolean[] member = new boolean[poolSize];
        long comparisons = 0, shipLookups = 0, baseLookups = 0, steps = 0;
        for (int step = 0; step < 260; step++) {
            steps++;
            int k = rnd.nextInt(poolSize);
            if (rnd.nextBoolean()) {
                boolean added = (Boolean) add.invoke(repo, pool[k]);
                eq(added, !member[k], "add() return must report prior membership (step " + step + ", obj " + k + ")");
                member[k] = true;
            } else {
                boolean removed = (Boolean) remove.invoke(repo, pool[k]);
                eq(removed, member[k], "remove() return must report prior membership (step " + step + ", obj " + k + ")");
                member[k] = false;
            }
            List<?> ships = (List<?>) getList.invoke(repo, shipC);
            List<?> bases = (List<?>) getList.invoke(repo, baseC);
            int shipCount = 0, baseCount = 0;
            for (int i = 0; i < poolSize; i++) if (member[i]) { if (i < nShip) shipCount++; else baseCount++; }
            eq(ships.size(), shipCount, "getList(Ship.class).size (step " + step + ")");
            // FastIterationClassifier lists an object under its class, every superclass and every
            // interface, so getList(BaseEntity.class) holds Ships too (they subclass BaseEntity).
            eq(bases.size(), shipCount + baseCount, "getList(BaseEntity.class).size includes Ship subclasses (step " + step + ")");
            for (int i = 0; i < poolSize; i++) {
                boolean inRepo = (Boolean) contains.invoke(repo, pool[i]);
                eq(inRepo, member[i], "repo.contains(obj " + i + ") (step " + step + ")");
                if (i < nShip) {
                    boolean listed = ships.contains(pool[i]);
                    eq(listed, member[i], "getList(Ship.class).contains(ship " + i + ") (step " + step + ")");
                    eq(bases.contains(pool[i]), member[i], "getList(BaseEntity.class).contains(ship " + i + ") (step " + step + ")");
                    eq(inRepo, listed, "contains == getList(Ship.class).contains for Ship " + i + " (step " + step + ")");
                    shipLookups++;
                } else {
                    eq(bases.contains(pool[i]), member[i], "getList(BaseEntity.class).contains(base) (step " + step + ")");
                    ok(!ships.contains(pool[i]), "getList(Ship.class) must never contain a plain BaseEntity (step " + step + ")");
                    baseLookups++;
                }
                comparisons++;
            }
            // Fresh object identity probing: contains(x) must be false for a never-added object of either type.
            Object neverShip = shipC.getConstructor().newInstance();
            eq(contains.invoke(repo, neverShip), false, "never-added Ship is not contained");
            eq(ships.contains(neverShip), false, "never-added Ship is not listed");
        }

        // Real ObjectRepository is the stock FastIterationClassifier instance.
        Class<?> classifierC = world.get("com.fs.util.container.repo.Classifier");
        Object stockClassifier = repoC.getConstructor().newInstance();
        ok(stockClassifier != null, "control: stock ObjectRepository constructible");
        // After the random walk the repo still exposes stock semantics; validate the repository predicate on an
        // arbitrary fresh object and on membership using the real class with FastIterationClassifier.
        // (No getter for classifier; structural check is that default ctor + behavior above hold.)

        // Custom classifier: classifies nothing, so contains() and getList(Ship.class).contains() diverge.
        Object emptyClassifier = Proxy.newProxyInstance(world,
                new Class<?>[]{classifierC}, new InvocationHandler() {
                    @Override
                    public Object invoke(Object proxy, Method method, Object[] a) {
                        switch (method.getName()) {
                            case "classify": return List.of();
                            case "toString": return "emptyTestClassifier";
                            case "hashCode": return 1;
                            case "equals": return proxy == (a == null ? null : a[0]);
                            default: return null;
                        }
                    }
                });
        Object customRepo = repoC.getConstructor(classifierC).newInstance(emptyClassifier);
        Object shipA = shipC.getConstructor().newInstance();
        ok((Boolean) add.invoke(customRepo, shipA), "custom-classifier repo add");
        boolean customContains = (Boolean) contains.invoke(customRepo, shipA);
        boolean customListed = ((List<?>) getList.invoke(customRepo, shipC)).contains(shipA);
        ok(customContains && !customListed, "custom classifier must make contains()=true while getList(Ship.class).contains()=false");
        FighterTargetLookup.clearLastCache();
        FighterTargetLookup.resetCountersForTest();
        boolean lookupCustom = FighterTargetLookup.contains(customRepo, shipA);
        eq(lookupCustom, customListed, "FighterTargetLookup.contains must fall back to getList(Ship.class).contains with a custom classifier");

        eq(FighterTargetLookup.fallbackCount(), 1L, "custom classifier uses the fallback exactly once");
        eq(FighterTargetLookup.primeCount(), 0L, "custom classifier is never primed");
        eq(FighterTargetLookup.stockHitCount(), 0L, "custom classifier never hits the stock handle");
        FighterTargetLookup.resetCountersForTest();

        // Stock repository: FighterTargetLookup.contains must agree with the original List.contains on Ship objects,
        // including after removals (membership tracked by the random walk above).
        Object stockRepo2 = repoC.getConstructor().newInstance();
        add.invoke(stockRepo2, shipA);
        ok(FighterTargetLookup.contains(stockRepo2, shipA), "stock repo lookup true for present Ship");
        eq(FighterTargetLookup.primeCount(), 1L, "fresh stock receiver primes on its first lookup");
        eq(FighterTargetLookup.stockHitCount(), 1L, "first stock lookup uses containsHandle");
        eq(FighterTargetLookup.fallbackCount(), 0L, "first stock lookup never falls back");
        var lastField = FighterTargetLookup.class.getDeclaredField("LAST");
        ok(lastField.trySetAccessible(), "inspect last cache in offline fixture");
        Object last = lastField.get(null);
        var repoField = last.getClass().getDeclaredField("repo");
        ok(repoField.trySetAccessible(), "inspect the last receiver reference");
        ok(repoField.get(last) instanceof java.lang.ref.WeakReference<?> reference && reference.get() == stockRepo2,
                "LAST references the stock receiver weakly");
        var metaField = last.getClass().getDeclaredField("meta");
        ok(metaField.trySetAccessible(), "inspect stock metadata in offline fixture");
        Object meta = metaField.get(last);
        var primedField = meta.getClass().getDeclaredField("primed");
        ok(primedField.trySetAccessible() && primedField.getBoolean(meta), "prime flag is set after getListHandle succeeds");
        remove.invoke(stockRepo2, shipA);
        ok(!FighterTargetLookup.contains(stockRepo2, shipA), "stock repo lookup false after remove");
        Object shipB = shipC.getConstructor().newInstance();
        ok(!FighterTargetLookup.contains(stockRepo2, shipB), "stock repo lookup false for never-added Ship");
        FighterTargetLookup.clearLastCache();
        ok(lastField.get(null) == null, "clearLastCache clears the receiver shortcut");
        ok(!FighterTargetLookup.contains(stockRepo2, shipB), "stock lookup remains correct after clearing the shortcut");
        eq(FighterTargetLookup.primeCount(), 1L, "later lookups do not repeat priming");
        eq(FighterTargetLookup.stockHitCount(), 4L, "every stock lookup uses containsHandle");
        eq(FighterTargetLookup.fallbackCount(), 0L, "all stock lookups avoid fallback");
        System.out.println("PASS Item4 stock handle: " + FighterTargetLookup.statsLine());
        FighterTargetLookup.clearLastCache();
        System.out.println("PASS Item4 " + profile + " ObjectRepository randomized: seed=0x" + Integer.toHexString(seed)
                + " " + steps + " add/remove steps, pool=" + nShip + " Ship + " + nBase + " BaseEntity, "
                + comparisons + " membership comparisons, " + shipLookups + " Ship checks, " + baseLookups
                + " BaseEntity checks; stock contains()==getList(Ship.class).contains() on every Ship; custom classifier forces fallback");
    }
}
