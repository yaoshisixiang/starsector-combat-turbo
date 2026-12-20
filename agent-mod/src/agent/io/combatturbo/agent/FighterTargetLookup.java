package io.combatturbo.agent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * Membership lookup behind the fighter target wing fast path.
 *
 * Only the stock ObjectRepository (same class name, class loader and CodeSource
 * as the repository instance, classifier field holding exactly the vanilla
 * FastIterationClassifier from the same origin) takes the O(1) HashSet path.
 * Every other repository, missing classifier, reflection failure or unexpected
 * exception falls back to the original getList(Ship.class).contains(ship)
 * semantics; if even that fails the lookup returns false and never throws.
 */
public final class FighterTargetLookup {
    static final String REPO = "com.fs.util.container.repo.ObjectRepository";
    static final String CLASSIFIER = "com.fs.util.container.repo.FastIterationClassifier";
    static final String SHIP = "com.fs.starfarer.combat.entities.Ship";
    private static final String CONTAINS_DESC = "(Ljava/lang/Object;)Z";
    private static final String GET_LIST_DESC = "(Ljava/lang/Class;)Ljava/util/List;";
    private static final Map<Object, Meta> CACHE = Collections.synchronizedMap(new WeakHashMap<>());
    private static final ClassValue<RepoClass> REPO_CLASSES = new ClassValue<>() {
        @Override
        protected RepoClass computeValue(Class<?> type) {
            return RepoClass.resolve(type);
        }
    };
    private static volatile LastCache LAST;
    private static final LongAdder PRIMES = new LongAdder();
    private static final LongAdder STOCK_HITS = new LongAdder();
    private static final LongAdder FALLBACKS = new LongAdder();

    private FighterTargetLookup() {}

    private static final class LastCache {
        final WeakReference<Object> repo;
        final Meta meta;

        LastCache(Object repo, Meta meta) {
            this.repo = new WeakReference<>(repo);
            this.meta = meta;
        }

        boolean matches(Object candidate) {
            return repo.get() == candidate;
        }
    }

    /**
     * Per repository class reflection result: method handles adapted to plain
     * Object/Class signatures so the stock path invokes them with invokeExact:
     * contains returns boolean and getList discards its result (void). Shared
     * across all repository instances of that class.
     */
    private static final class RepoClass {
        static final RepoClass EMPTY = new RepoClass(null, null, null, null);
        final Method getList;
        final MethodHandle containsHandle;
        final MethodHandle getListHandle;
        final Class<?> ship;

        RepoClass(Method getList, MethodHandle containsHandle, MethodHandle getListHandle, Class<?> ship) {
            this.getList = getList;
            this.containsHandle = containsHandle;
            this.getListHandle = getListHandle;
            this.ship = ship;
        }

        static RepoClass resolve(Class<?> rc) {
            if (!REPO.equals(rc.getName())) return EMPTY;
            try {
                Class<?> ship = shipClass(rc);
                Method getList = publicMethod(rc, "getList", Class.class, GET_LIST_DESC);
                Method contains = publicMethod(rc, "contains", Object.class, CONTAINS_DESC);
                MethodHandle getListHandle = getList == null ? null : handle(getList,
                    MethodType.methodType(void.class, Object.class, Class.class));
                MethodHandle containsHandle = contains == null ? null : handle(contains,
                    MethodType.methodType(boolean.class, Object.class, Object.class));
                return new RepoClass(getList, containsHandle, getListHandle, ship);
            } catch (Throwable failure) {
                return EMPTY;
            }
        }

        private static MethodHandle handle(Method method, MethodType type) {
            try {
                return MethodHandles.publicLookup().unreflect(method).asType(type);
            } catch (Throwable failure) {
                return null;
            }
        }
    }

    private static final class Meta {
        final boolean stock;
        final RepoClass repoClass;
        volatile boolean primed;

        Meta(boolean stock, RepoClass repoClass) {
            this.stock = stock;
            this.repoClass = repoClass;
        }
    }

    /**
     * @return true when ship is a member of repo, using the vanilla
     * getList(Ship.class).contains(ship) membership rule.
     */
    public static boolean contains(Object repo, Object ship) {
        if (repo == null || ship == null) return false;
        try {
            Meta meta = meta(repo);
            if (meta.stock) return stockContains(repo, ship, meta);
            return fallback(repo, ship, meta);
        } catch (Throwable failure) {
            forget(repo);
            return fallback(repo, ship, null);
        }
    }

    private static Meta meta(Object repo) {
        LastCache last = LAST;
        if (last != null && last.matches(repo)) return last.meta;
        synchronized (CACHE) {
            Meta m = null;
            try {
                m = CACHE.get(repo);
            } catch (Throwable ignored) {
                // Broken custom equals/hashCode: resolve without caching.
            }
            if (m != null) {
                LAST = new LastCache(repo, m);
                return m;
            }
            m = resolve(repo);
            try {
                CACHE.put(repo, m);
            } catch (Throwable ignored) {
                // Broken custom equals/hashCode: the resolved metadata is still usable.
            }
            LAST = new LastCache(repo, m);
            return m;
        }
    }

    private static void forget(Object repo) {
        try {
            synchronized (CACHE) {
                CACHE.remove(repo);
            }
            LastCache last = LAST;
            if (last != null && last.matches(repo)) LAST = null;
        } catch (Throwable ignored) {
            // Best effort only; contains still fails open.
        }
    }

    /** Drop the strong meta shortcut so the last repository is not pinned between battles. */
    public static void clearLastCache() {
        LAST = null;
    }

    public static long primeCount() {
        return PRIMES.sum();
    }

    public static long stockHitCount() {
        return STOCK_HITS.sum();
    }

    public static long fallbackCount() {
        return FALLBACKS.sum();
    }

    public static void resetCountersForTest() {
        PRIMES.reset();
        STOCK_HITS.reset();
        FALLBACKS.reset();
    }

    public static String statsLine() {
        return "FighterTargetLookup telemetry: primes=" + PRIMES.sum()
            + ", stockHits=" + STOCK_HITS.sum() + ", fallbacks=" + FALLBACKS.sum();
    }

    private static Meta resolve(Object repo) {
        try {
            Class<?> rc = repo.getClass();
            RepoClass repoClass = REPO_CLASSES.get(rc);
            boolean stock = repoClass.containsHandle != null && repoClass.getListHandle != null
                && repoClass.ship != null
                && stockClassifier(readClassifier(rc, repo), rc);
            return new Meta(stock, repoClass);
        } catch (Throwable failure) {
            return new Meta(false, RepoClass.EMPTY);
        }
    }

    private static boolean stockContains(Object repo, Object ship, Meta meta) throws Throwable {
        if (!meta.primed) {
            synchronized (meta) {
                if (!meta.primed) {
                    // The stock getList creates the Ship.class list key lazily; do it
                    // once per repository instance before any caller relies on it.
                    Class<?> shipClass = meta.repoClass.ship;
                    // Statement context gives invokeExact a void return descriptor.
                    meta.repoClass.getListHandle.invokeExact(repo, shipClass);
                    PRIMES.increment();
                    meta.primed = true;
                }
            }
        }
        boolean present = (boolean) meta.repoClass.containsHandle.invokeExact(repo, ship);
        STOCK_HITS.increment();
        return present;
    }

    private static boolean fallback(Object repo, Object ship, Meta meta) {
        FALLBACKS.increment();
        try {
            Class<?> rc = repo.getClass();
            RepoClass repoClass = meta != null ? meta.repoClass : null;
            Method getList = repoClass != null ? repoClass.getList : null;
            Class<?> shipClass = repoClass != null ? repoClass.ship : null;
            if (getList == null) getList = publicMethod(rc, "getList", Class.class, GET_LIST_DESC);
            if (shipClass == null) shipClass = shipClass(rc);
            if (getList == null || shipClass == null) return false;
            try {
                getList.trySetAccessible();
            } catch (Throwable ignored) {
                // invoke() below reports the access problem and contains fails open.
            }
            Object list = getList.invoke(repo, shipClass);
            return list instanceof List<?> l && l.contains(ship);
        } catch (Throwable failure) {
            return false;
        }
    }

    private static Object readClassifier(Class<?> rc, Object repo) throws Exception {
        for (Class<?> c = rc; c != null && c != Object.class; c = c.getSuperclass()) {
            Field f;
            try {
                f = c.getDeclaredField("classifier");
            } catch (NoSuchFieldException missing) {
                continue;
            }
            if (!f.trySetAccessible()) return null;
            return f.get(repo);
        }
        return null;
    }

    private static boolean stockClassifier(Object classifier, Class<?> repoClass) {
        if (classifier == null) return false;
        Class<?> cc = classifier.getClass();
        if (!CLASSIFIER.equals(cc.getName())) return false;
        return sameOrigin(cc, repoClass);
    }

    private static boolean sameOrigin(Class<?> a, Class<?> b) {
        if (a == b) return true;
        if (a.getClassLoader() != b.getClassLoader()) return false;
        try {
            var sa = a.getProtectionDomain().getCodeSource();
            var sb = b.getProtectionDomain().getCodeSource();
            if (sa == null || sb == null) return sa == sb;
            var la = sa.getLocation();
            var lb = sb.getLocation();
            return la == null ? lb == null : la.equals(lb);
        } catch (Throwable failure) {
            return false;
        }
    }

    private static Class<?> shipClass(Class<?> rc) throws ClassNotFoundException {
        ClassLoader loader = rc.getClassLoader();
        return loader == null ? Class.forName(SHIP) : Class.forName(SHIP, false, loader);
    }

    private static Method publicMethod(Class<?> c, String name, Class<?> param, String desc) {
        try {
            Method m = c.getMethod(name, param);
            if (!MethodType.methodType(m.getReturnType(), m.getParameterTypes())
                    .toMethodDescriptorString().equals(desc)) return null;
            if (java.lang.reflect.Modifier.isStatic(m.getModifiers())) return null;
            return m;
        } catch (Throwable failure) {
            return null;
        }
    }
}
