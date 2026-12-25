package io.combatturbo.agent.ai;

import io.combatturbo.agent.*;
import java.io.InputStream;
import java.lang.reflect.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.ClassNode;

/**
 * Real-bytecode + vanilla-oracle differential verification for ListenerManagerFastBitsPatch
 * (RC8 com/fs/starfarer/combat/O, RC10 com/fs/starfarer/combat/while).
 * Covers normal mutators, P0 live-list escape via getListeners() + exact list identity,
 * P1 mutator exception & concurrent reader/writer stress, and P2 deserialized null fields.
 */
final class ListenerManagerFastBitsTests {
    static void run() throws Throwable {
        VersionProfile profile = VersionProfile.current();
        if (profile == VersionProfile.UNKNOWN) throw new AssertionError("unknown profile");
        String target = profile.isRc10() ? ListenerManagerFastBitsPatch.RC10 : ListenerManagerFastBitsPatch.RC8;
        byte[] raw;
        try (InputStream in = ListenerManagerFastBitsTests.class.getClassLoader().getResourceAsStream(target + ".class")) {
            if (in == null) throw new AssertionError("missing game class " + target);
            raw = in.readAllBytes();
        }
        ClassNode cn = new ClassNode();
        new ClassReader(raw).accept(cn, ClassReader.EXPAND_FRAMES);
        var patch = new ListenerManagerFastBitsPatch();
        check(patch.defaultEnabled(), "defaultEnabled must be true after promotion");
        check(patch.targetCandidateFilter(target), "filter rejected " + target);
        MatchPlan plan = patch.inspect(cn);
        check(plan.matched(), "inspect failed: " + plan.reason());
        patch.apply(cn, plan);
        check(patch.postVerify(cn), "postVerify failed");

        byte[] out = Wave4StackTests.serializeAndVerifyNoLoad(raw, cn, ListenerManagerFastBitsTests.class.getClassLoader());
        ClassNode cn2 = new ClassNode();
        new ClassReader(out).accept(cn2, ClassReader.EXPAND_FRAMES);
        check(!patch.inspect(cn2).matched(), "second inspect must miss already-patched class");

        String dotName = target.replace('/', '.');
        Class<?> vanillaClass = defineIsolated(dotName, raw);
        Class<?> patchedClass = defineIsolated(dotName, out);

        ClassLoader parentCl = ListenerManagerFastBitsTests.class.getClassLoader();
        Class<?> wRange = Class.forName("com.fs.starfarer.api.combat.listeners.WeaponRangeModifier", false, parentCl);
        Class<?> wBase = Class.forName("com.fs.starfarer.api.combat.listeners.WeaponBaseRangeModifier", false, parentCl);

        // 1. Differential state-machine test (normal, duplicate, dual-interface, 2-same-class remove one)
        Object vMgr = vanillaClass.getDeclaredConstructor().newInstance();
        Object pMgr = patchedClass.getDeclaredConstructor().newInstance();
        Object r1 = proxy(parentCl, wRange);
        Object r2 = proxy(parentCl, wRange);
        Object b1 = proxy(parentCl, wBase);
        Object both = proxy(parentCl, wRange, wBase);
        Object other = new StringBuilder("custom");

        assertAgree(vMgr, pMgr, wRange, wBase, StringBuilder.class, "fresh empty");
        invoke(vMgr, pMgr, "addListener", Object.class, other);
        assertAgree(vMgr, pMgr, wRange, wBase, StringBuilder.class, "other only");
        assertAgree(vMgr, pMgr, wRange, wBase, StringBuilder.class, "other cached");

        invoke(vMgr, pMgr, "addListener", Object.class, r1);
        invoke(vMgr, pMgr, "addListener", Object.class, r1); // duplicate
        invoke(vMgr, pMgr, "addListener", Object.class, r2);
        assertAgree(vMgr, pMgr, wRange, wBase, StringBuilder.class, "two range");
        invoke(vMgr, pMgr, "removeListener", Object.class, r1);
        assertAgree(vMgr, pMgr, wRange, wBase, StringBuilder.class, "one range remains");
        invoke(vMgr, pMgr, "removeListener", Object.class, r2);
        assertAgree(vMgr, pMgr, wRange, wBase, StringBuilder.class, "range empty");

        invoke(vMgr, pMgr, "addListener", Object.class, both);
        assertAgree(vMgr, pMgr, wRange, wBase, StringBuilder.class, "dual-interface");
        invoke(vMgr, pMgr, "removeListenerOfClass", Class.class, wRange);
        assertAgree(vMgr, pMgr, wRange, wBase, StringBuilder.class, "dual removed by range");

        invoke(vMgr, pMgr, "addListener", Object.class, b1);
        invoke(vMgr, pMgr, "removeListener", Object.class, other);
        invoke(vMgr, pMgr, "removeListener", Object.class, b1);
        assertAgree(vMgr, pMgr, wRange, wBase, StringBuilder.class, "back to empty");

        // 2. P0 live-list escape regression (matches J2 Probe.java + retained list + exact identity)
        Object vEsc = vanillaClass.getDeclaredConstructor().newInstance();
        Object pEsc = patchedClass.getDeclaredConstructor().newInstance();
        assertAgree(vEsc, pEsc, wRange, wBase, StringBuilder.class, "escape pre-warm empty");
        @SuppressWarnings("unchecked")
        List<Object> vList = (List<Object>) vanillaClass.getMethod("getListeners", Class.class).invoke(vEsc, wRange);
        @SuppressWarnings("unchecked")
        List<Object> pList = (List<Object>) patchedClass.getMethod("getListeners", Class.class).invoke(pEsc, wRange);
        Object pListAgain = patchedClass.getMethod("getListeners", Class.class).invoke(pEsc, wRange);
        check(pList == pListAgain, "getListeners must return identical live List instance");
        vList.add(r1);
        pList.add(r1);
        assertAgree(vEsc, pEsc, wRange, wBase, StringBuilder.class, "P0 live-list aliasAdd");
        check((boolean) patchedClass.getMethod("hasListenerOfClass", Class.class).invoke(pEsc, wRange),
            "aliasAdd must be true");
        vList.clear();
        pList.clear();
        assertAgree(vEsc, pEsc, wRange, wBase, StringBuilder.class, "P0 live-list clear");
        invoke(vEsc, pEsc, "addListener", Object.class, r1);
        assertAgree(vEsc, pEsc, wRange, wBase, StringBuilder.class, "P0 normalAdd after escape");
        Iterator<Object> vi = vList.iterator(); vi.next(); vi.remove();
        Iterator<Object> pi = pList.iterator(); pi.next(); pi.remove();
        assertAgree(vEsc, pEsc, wRange, wBase, StringBuilder.class, "P0 retained iterator.remove");
        check(!(boolean) patchedClass.getMethod("hasListenerOfClass", Class.class).invoke(pEsc, wRange),
            "iteratorRemove must be false");

        // 3. P2 deserialized non-empty manager (transient cached List fields null -> re-fetches live bucket!)
        Object pDeser = patchedClass.getDeclaredConstructor().newInstance();
        patchedClass.getMethod("addListener", Object.class).invoke(pDeser, r1);
        Field rf = patchedClass.getDeclaredField(ListenerManagerFastBitsPatch.RANGE_FIELD);
        rf.setAccessible(true);
        rf.set(pDeser, null);
        check((boolean) patchedClass.getMethod("hasListenerOfClass", Class.class).invoke(pDeser, wRange),
            "P2 deserialized null rangeList must fetch live bucket and return true");

        // 4. P1 mutator exception + reentrant query
        Object pEx = patchedClass.getDeclaredConstructor().newInstance();
        Method pHas = patchedClass.getMethod("hasListenerOfClass", Class.class);
        Method pAdd = patchedClass.getMethod("addListener", Object.class);
        check(!(boolean) pHas.invoke(pEx, wRange), "pre-ex false");
        Object throwingListener = new Object() {
            @Override public int hashCode() {
                try { pHas.invoke(pEx, wRange); } catch (Throwable ignored) {}
                throw new IllegalStateException("boom in hashCode");
            }
        };
        boolean threw = false;
        try {
            pAdd.invoke(pEx, throwingListener);
        } catch (InvocationTargetException e) {
            threw = e.getCause() instanceof IllegalStateException;
        }
        check(threw, "expected IllegalStateException from mutator");
        pAdd.invoke(pEx, r1);
        check((boolean) pHas.invoke(pEx, wRange), "post-exception add must be visible");

        // 5. P1 concurrent reader-vs-writer stress: no stale state after writer settles
        Object pConc = patchedClass.getDeclaredConstructor().newInstance();
        Method pRem = patchedClass.getMethod("removeListener", Object.class);
        // Warm rangeList/baseList once before concurrent stress (mirrors vanilla post-prewarm wave)
        check(!(boolean) pHas.invoke(pConc, wRange), "pre-conc range");
        check(!(boolean) pHas.invoke(pConc, wBase), "pre-conc base");
        AtomicBoolean stop = new AtomicBoolean(false);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<?>> readers = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                readers.add(pool.submit(() -> {
                    while (!stop.get()) {
                        try {
                            pHas.invoke(pConc, wRange);
                            pHas.invoke(pConc, wBase);
                        } catch (Throwable ignored) {}
                    }
                }));
            }
            for (int i = 0; i < 400; i++) {
                pAdd.invoke(pConc, r1);
                if ((i & 1) == 0) pRem.invoke(pConc, r1);
            }
            stop.set(true);
            for (var f : readers) f.get();
        } finally {
            pool.shutdownNow();
        }
        check((boolean) pHas.invoke(pConc, wRange), "P1 post-stress settled state must be true");
        pRem.invoke(pConc, r1);
        check(!(boolean) pHas.invoke(pConc, wRange), "P1 post-stress remove must be false");

        System.out.println("PASS ListenerManagerFastBits (" + profile + " " + target + "): live-list pointer cache + vanilla-oracle diff + P0/P1/P2");
    }

    private static Class<?> defineIsolated(String dotName, byte[] bytes) throws ClassNotFoundException {
        ClassLoader cl = new ClassLoader(ListenerManagerFastBitsTests.class.getClassLoader()) {
            @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
                if (dotName.equals(name)) {
                    Class<?> c = findLoadedClass(name);
                    if (c == null) c = defineClass(name, bytes, 0, bytes.length);
                    if (resolve) resolveClass(c);
                    return c;
                }
                return super.loadClass(name, resolve);
            }
        };
        return cl.loadClass(dotName);
    }

    private static Object proxy(ClassLoader cl, Class<?>... ifaces) {
        return Proxy.newProxyInstance(cl, ifaces, (p, m, a) -> switch (m.getName()) {
            case "hashCode" -> System.identityHashCode(p);
            case "equals" -> p == a[0];
            case "toString" -> "mockListener";
            default -> 0f;
        });
    }

    private static void invoke(Object vMgr, Object pMgr, String name, Class<?> param, Object arg) throws Exception {
        vMgr.getClass().getMethod(name, param).invoke(vMgr, arg);
        pMgr.getClass().getMethod(name, param).invoke(pMgr, arg);
    }

    private static void assertAgree(Object vMgr, Object pMgr, Class<?> wRange, Class<?> wBase, Class<?> other, String label) throws Exception {
        Method vh = vMgr.getClass().getMethod("hasListenerOfClass", Class.class);
        Method ph = pMgr.getClass().getMethod("hasListenerOfClass", Class.class);
        for (Class<?> c : new Class<?>[]{wRange, wBase, other, null}) {
            boolean vr = (boolean) vh.invoke(vMgr, c);
            boolean pr = (boolean) ph.invoke(pMgr, c);
            check(vr == pr, label + " mismatch for " + c + ": vanilla=" + vr + " patched=" + pr);
        }
    }

    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError("ListenerManagerFastBitsTests failed: " + why);
    }
}
