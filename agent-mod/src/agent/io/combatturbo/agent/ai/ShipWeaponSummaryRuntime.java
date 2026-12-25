package io.combatturbo.agent.ai;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.VarHandle;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.LongAdder;

/**
 * Window-scoped, lock-free, conservative enemy weapon-range summary runtime for
 * breaking out of the weapon group loop in {@code D.new} (RC8) / {@code D.Ò00000} (RC10).
 *
 * <p>Constant-pool hygiene: ZERO references to {@code com/fs/}, {@code org/lwjgl/},
 * {@code org/objectweb/asm/}, or {@code fixture/}. All game object access uses
 * {@code Object}, primitives, and lazily configured reflection / {@code MethodHandle} /
 * {@code VarHandle} handles.
 *
 * <p>Lifecycle: {@link #build(List)} builds a snapshot without publishing it, {@link #activate(Snapshot)}
 * publishes it for a proven read-only window, and {@link #clearActive()} invalidates it. Outside an
 * activated window every query misses (returns false) so the unmodified vanilla loop runs.
 *
 * <p>Trust boundary: the configured classes must be the exact game classes loaded by the system
 * classloader. Ships must be instances of the exact configured Ship class (subclasses are sentinels).
 * Weapon objects must be instances of the exact configured game weapon interface (RC8 o00O /
 * RC10 Q), come from the same loader/code source, and for the stock interfaces be one of the
 * reviewed concrete stock implementations; mod-defined or unknown implementations are sentinels.
 * Any non-vanilla range listener forces a sentinel: {@link #build(List)} reads
 * {@code Weapon.getRange()} at snapshot time, before the wave's frozen listener view is active, so
 * a stateful listener's value cannot be proven equal to the frozen value. Any reflection/layout
 * failure fails closed.
 */
public final class ShipWeaponSummaryRuntime {
    public static final String ENABLE_PROP = "combatturbo.patch.ai-ship-weapon-summary";
    public static final float SENTINEL_NEVER_SKIP = Float.POSITIVE_INFINITY;
    private static final float FIGHTER_BASE_BONUS = 150.0f;
    private static final float FIGHTER_FRONT_EXTRA = 250.0f;
    private static final float RANGE_MULT_BASE = 1.05f;
    private static final float SAFETY_PAD_MIN = 1.0f;

    private static final byte FLAG_SENTINEL = 1;
    private static final byte FLAG_HAS_NONBEAM = 2;
    private static final byte FLAG_HAS_BEAM = 4;
    private static final byte FLAG_AMBIGUOUS_FRONT = 8;
    private static final byte FLAG_FIGHTER = 16;

    /** Opt-in flag; default false. */
    private static final boolean DEFAULT_ENABLED = Boolean.getBoolean(ENABLE_PROP);
    private static volatile boolean enabledOverride = DEFAULT_ENABLED;

    /** Active snapshot; written only by activate()/clearActive() on the owner thread. */
    private static volatile Snapshot activeSnapshot;

    private static volatile boolean configured;
    private static volatile Class<?> configuredShipClass;
    private static volatile Class<?> configuredGroupClass;
    private static volatile Class<?> configuredWeaponClass;
    private static volatile Class<?> configuredOutClass;
    private static volatile Set<String> stockRangeListenerNames = Set.of();
    private static volatile Class<?> rangeModifierInterface;
    private static volatile Class<?> baseRangeModifierInterface;
    private static volatile ShipAccess CONFIG_SHIP;
    private static volatile GroupAccess CONFIG_GROUP;
    private static volatile WeaponAccess CONFIG_WEAPON;
    private static volatile OutLayout CONFIG_OUT;
    // Lazy configuration spec: transform-time dependency checks must not load obfuscated
    // game classes (strict offline -Xverify:all rejects their dotted member names). The
    // exact classes are loaded and verified at first snapshot build inside a real battle.
    private static volatile ClassLoader lazyLoader;
    private static volatile String lazyShipName, lazyGroupName, lazyWeaponName, lazyOutName;
    private static volatile Set<String> lazyStockNames = Set.of();
    private static volatile Class<?> lazyRangeIface, lazyBaseIface;
    private static volatile boolean lazyFailed;

    // Optional lightweight diagnostics (zero allocation on hot path).
    private static final LongAdder STAT_CHECKED = new LongAdder();
    private static final LongAdder STAT_SKIPPED = new LongAdder();
    private static final LongAdder STAT_SENTINEL = new LongAdder();
    private static final LongAdder STAT_MISS = new LongAdder();
    private static final LongAdder STAT_NON_FINITE = new LongAdder();
    private static final LongAdder STAT_BUILDS = new LongAdder();

    private static final Snapshot EMPTY = new Snapshot(16);

    private ShipWeaponSummaryRuntime() {}

    /**
     * Configures the exact game classes/layouts used by the summary. Returns false (and clears the
     * active snapshot / disables all future builds) when anything cannot be proven exact.
     * The caller (ShipWeaponSummaryPatch.inspectDependencies) turns a false result into MatchPlan.miss.
     */
    public static boolean configure(
            Class<?> exactShipClass,
            Class<?> exactWeaponGroupClass,
            Class<?> exactWeaponClass,
            Class<?> exactOutClass,
            Set<String> stockListenerDotNames,
            Class<?> weaponRangeModInterface,
            Class<?> weaponBaseRangeModInterface) {
        boolean ok = false;
        try {
            if (exactShipClass != null && exactWeaponGroupClass != null && exactWeaponClass != null
                    && exactOutClass != null && weaponRangeModInterface != null
                    && weaponBaseRangeModInterface != null && stockListenerDotNames != null
                    && stockListenerDotNames.size() == 3
                    && !exactShipClass.isInterface() && !exactWeaponGroupClass.isInterface()
                    && !exactOutClass.isInterface()) {
                boolean namesOk = true;
                for (String n : stockListenerDotNames) {
                    if (n == null || n.isEmpty() || n.indexOf('/') >= 0) namesOk = false;
                }
                ClassLoader system = ClassLoader.getSystemClassLoader();
                Class<?>[] all = {
                        exactShipClass, exactWeaponGroupClass, exactWeaponClass, exactOutClass,
                        weaponRangeModInterface, weaponBaseRangeModInterface};
                if (namesOk) {
                    for (Class<?> c : all) {
                        if (c.getClassLoader() != system || c.getClassLoader() != exactShipClass.getClassLoader()) {
                            namesOk = false;
                        }
                    }
                }
                if (namesOk) {
                    ShipAccess sa = buildShipAccess(exactShipClass, exactWeaponGroupClass);
                    GroupAccess ga = buildGroupAccess(exactWeaponGroupClass);
                    WeaponAccess wa = buildWeaponAccess(exactWeaponClass);
                    OutLayout ol = resolveOutLayout(exactOutClass);
                    if (sa != null && ga != null && wa != null && ol != null) {
                        configuredShipClass = exactShipClass;
                        configuredGroupClass = exactWeaponGroupClass;
                        configuredWeaponClass = exactWeaponClass;
                        configuredOutClass = exactOutClass;
                        stockRangeListenerNames = Set.copyOf(stockListenerDotNames);
                        rangeModifierInterface = weaponRangeModInterface;
                        baseRangeModifierInterface = weaponBaseRangeModInterface;
                        CONFIG_SHIP = sa;
                        CONFIG_GROUP = ga;
                        CONFIG_WEAPON = wa;
                        CONFIG_OUT = ol;
                        configured = true;
                        lazyLoader = null;
                        lazyShipName = lazyGroupName = lazyWeaponName = lazyOutName = null;
                        lazyStockNames = Set.of();
                        lazyRangeIface = lazyBaseIface = null;
                        lazyFailed = false;
                        ok = true;
                    }
                }
            }
        } catch (Throwable ignored) {
            ok = false;
        }
        if (!ok) {
            configured = false;
            activeSnapshot = null;
            configuredShipClass = null;
            configuredGroupClass = null;
            configuredWeaponClass = null;
            configuredOutClass = null;
            stockRangeListenerNames = Set.of();
            rangeModifierInterface = null;
            baseRangeModifierInterface = null;
            CONFIG_SHIP = null;
            CONFIG_GROUP = null;
            CONFIG_WEAPON = null;
            CONFIG_OUT = null;
            lazyLoader = null;
            lazyShipName = lazyGroupName = lazyWeaponName = lazyOutName = null;
            lazyStockNames = Set.of();
            lazyRangeIface = lazyBaseIface = null;
        }
        return ok;
    }

    /**
     * Registers the exact class names to resolve lazily at first build. Returns false
     * (disabling the summary) when the loader/interface/name shape is invalid.
     */
    public static boolean configureLazy(
            ClassLoader loader,
            String shipInternalName,
            String groupInternalName,
            String weaponInternalName,
            String outInternalName,
            Set<String> stockListenerDotNames,
            Class<?> weaponRangeModInterface,
            Class<?> weaponBaseRangeModInterface) {
        boolean ok = false;
        try {
            ClassLoader system = ClassLoader.getSystemClassLoader();
            boolean namesOk = shipInternalName != null && !shipInternalName.isEmpty()
                    && groupInternalName != null && !groupInternalName.isEmpty()
                    && weaponInternalName != null && !weaponInternalName.isEmpty()
                    && outInternalName != null && !outInternalName.isEmpty()
                    && stockListenerDotNames != null && stockListenerDotNames.size() == 3;
            if (namesOk) {
                for (String n : stockListenerDotNames) {
                    if (n == null || n.isEmpty() || n.indexOf('/') >= 0) namesOk = false;
                }
            }
            if (loader == system && namesOk
                    && weaponRangeModInterface != null && weaponBaseRangeModInterface != null
                    && weaponRangeModInterface.isInterface() && weaponBaseRangeModInterface.isInterface()
                    && weaponRangeModInterface.getClassLoader() == system
                    && weaponBaseRangeModInterface.getClassLoader() == system) {
                lazyLoader = loader;
                lazyShipName = shipInternalName;
                lazyGroupName = groupInternalName;
                lazyWeaponName = weaponInternalName;
                lazyOutName = outInternalName;
                lazyStockNames = Set.copyOf(stockListenerDotNames);
                lazyRangeIface = weaponRangeModInterface;
                lazyBaseIface = weaponBaseRangeModInterface;
                lazyFailed = false;
                configured = false;
                activeSnapshot = null;
                ok = true;
            }
        } catch (Throwable ignored) {
            ok = false;
        }
        if (!ok) {
            configured = false;
            activeSnapshot = null;
            lazyLoader = null;
            lazyShipName = lazyGroupName = lazyWeaponName = lazyOutName = null;
            lazyStockNames = Set.of();
            lazyRangeIface = lazyBaseIface = null;
        }
        return ok;
    }

    private static Class<?> loadExactLazy(String internalName, ClassLoader loader) throws ClassNotFoundException {
        Class<?> c = Class.forName(internalName.replace('/', '.'), false, loader);
        if (c.getClassLoader() != loader) {
            throw new ClassNotFoundException("loader mismatch: " + internalName);
        }
        return c;
    }

    private static boolean ensureLazyConfigured() {
        if (configured) return true;
        if (lazyFailed || lazyLoader == null) return false;
        synchronized (ShipWeaponSummaryRuntime.class) {
            if (configured) return true;
            ClassLoader loader = lazyLoader;
            String shipName = lazyShipName, groupName = lazyGroupName;
            String weaponName = lazyWeaponName, outName = lazyOutName;
            Set<String> stock = lazyStockNames;
            Class<?> ri = lazyRangeIface, bi = lazyBaseIface;
            if (lazyFailed || loader == null) return false;
            try {
                Class<?> ship = loadExactLazy(shipName, loader);
                Class<?> group = loadExactLazy(groupName, loader);
                Class<?> weapon = loadExactLazy(weaponName, loader);
                Class<?> out = loadExactLazy(outName, loader);
                boolean ok = configure(ship, group, weapon, out, stock, ri, bi);
                if (!ok) {
                    lazyFailed = true;
                    return false;
                }
                return true;
            } catch (Throwable failure) {
                configured = false;
                lazyFailed = true;
                lazyLoader = null;
                lazyShipName = lazyGroupName = lazyWeaponName = lazyOutName = null;
                lazyStockNames = Set.of();
                lazyRangeIface = lazyBaseIface = null;
                return false;
            }
        }
    }

    public static boolean isEnabled() {
        return enabledOverride;
    }

    /** Host enable hook: set true only after the patch owns the transformed D guard. */
    public static void setEnabled(boolean enabled) {
        enabledOverride = enabled;
    }

    public static void setEnabledForTests(boolean enabled) {
        setEnabled(enabled);
    }

    public static void resetStats() {
        STAT_CHECKED.reset();
        STAT_SKIPPED.reset();
        STAT_SENTINEL.reset();
        STAT_MISS.reset();
        STAT_NON_FINITE.reset();
        STAT_BUILDS.reset();
    }

    public static long statChecked() { return STAT_CHECKED.sum(); }
    public static long statSkipped() { return STAT_SKIPPED.sum(); }
    public static long statSentinel() { return STAT_SENTINEL.sum(); }
    public static long statMiss() { return STAT_MISS.sum(); }
    public static long statNonFinite() { return STAT_NON_FINITE.sum(); }
    public static long statBuilds() { return STAT_BUILDS.sum(); }
    public static String statsLine() {
        return "enabled=" + enabledOverride + " configured=" + configured
                + " builds=" + STAT_BUILDS.sum() + " checked=" + STAT_CHECKED.sum()
                + " skipped=" + STAT_SKIPPED.sum() + " sentinel=" + STAT_SENTINEL.sum()
                + " miss=" + STAT_MISS.sum() + " nonFinite=" + STAT_NON_FINITE.sum();
    }

    /** Activates a snapshot for the current proven read-only window. {@code null} clears it. */
    public static void activate(Snapshot snapshot) {
        activeSnapshot = snapshot;
    }

    /** Invalidates the active snapshot; every subsequent query misses (vanilla loop). */
    public static void clearActive() {
        activeSnapshot = null;
    }

    /** Alias kept for any stale cleanup call sites. */
    public static void clear() {
        activeSnapshot = null;
    }

    /** Alias kept for any stale cleanup call sites. */
    public static void unpublish() {
        activeSnapshot = null;
    }

    /** Test/convenience helper: build and activate a snapshot; never used by production wiring. */
    public static void publish(List<?> ships) {
        activate(build(ships));
    }

    /**
     * Immutable open-addressing identity-hash snapshot.
     * Built on the owner thread and never mutated after publication.
     */
    public static final class Snapshot {
        final Object[] ships;
        final byte[] flags;
        final float[] minPosNonBeamRaw;
        final float[] maxNonBeamBase;
        final float[] maxNonBeamFront;
        final float[] maxBeamBase;
        final float[] maxBeamFront;
        final float[] repNonBeamBase;
        final float[] repNonBeamFront;
        final float[] repNonBeamFrontRaw;
        final float[] repBeamBase;
        final float[] repBeamFront;
        final int mask;

        Snapshot(int capacity) {
            int cap = 16;
            int want = capacity < 16 ? 16 : capacity;
            while (cap < want && cap < (1 << 30)) cap <<= 1;
            this.ships = new Object[cap];
            this.flags = new byte[cap];
            this.minPosNonBeamRaw = new float[cap];
            this.maxNonBeamBase = new float[cap];
            this.maxNonBeamFront = new float[cap];
            this.maxBeamBase = new float[cap];
            this.maxBeamFront = new float[cap];
            this.repNonBeamBase = new float[cap];
            this.repNonBeamFront = new float[cap];
            this.repNonBeamFrontRaw = new float[cap];
            this.repBeamBase = new float[cap];
            this.repBeamFront = new float[cap];
            this.mask = cap - 1;
        }

        private int slot(Object ship) {
            int i = mix(System.identityHashCode(ship)) & mask;
            while (ships[i] != null && ships[i] != ship) {
                i = (i + 1) & mask;
            }
            return i;
        }

        void putSentinel(Object ship) {
            int i = slot(ship);
            ships[i] = ship;
            flags[i] = FLAG_SENTINEL;
            float s = SENTINEL_NEVER_SKIP;
            minPosNonBeamRaw[i] = s;
            maxNonBeamBase[i] = s;
            maxNonBeamFront[i] = s;
            maxBeamBase[i] = s;
            maxBeamFront[i] = s;
            repNonBeamBase[i] = 0f;
            repNonBeamFront[i] = 0f;
            repNonBeamFrontRaw[i] = 0f;
            repBeamBase[i] = 0f;
            repBeamFront[i] = 0f;
        }

        void put(
                Object ship,
                byte flags,
                float minPosNonBeamRaw,
                float maxNonBeamBase,
                float maxNonBeamFront,
                float maxBeamBase,
                float maxBeamFront,
                float repNonBeamBase,
                float repNonBeamFront,
                float repNonBeamFrontRaw,
                float repBeamBase,
                float repBeamFront) {
            int i = slot(ship);
            ships[i] = ship;
            this.flags[i] = flags;
            this.minPosNonBeamRaw[i] = minPosNonBeamRaw;
            this.maxNonBeamBase[i] = maxNonBeamBase;
            this.maxNonBeamFront[i] = maxNonBeamFront;
            this.maxBeamBase[i] = maxBeamBase;
            this.maxBeamFront[i] = maxBeamFront;
            this.repNonBeamBase[i] = repNonBeamBase;
            this.repNonBeamFront[i] = repNonBeamFront;
            this.repNonBeamFrontRaw[i] = repNonBeamFrontRaw;
            this.repBeamBase[i] = repBeamBase;
            this.repBeamFront[i] = repBeamFront;
        }

        int find(Object ship) {
            int i = mix(System.identityHashCode(ship)) & mask;
            while (true) {
                Object cur = ships[i];
                if (cur == ship) return i;
                if (cur == null) return -1;
                i = (i + 1) & mask;
            }
        }
    }

    private static int mix(int h) {
        return h ^ (h >>> 16);
    }

    // ------------------------------------------------------------------ accessors

    private static final class OutLayout {
        final VarHandle maxRange;
        final VarHandle beamMaxRange;

        OutLayout(VarHandle maxRange, VarHandle beamMaxRange) {
            this.maxRange = maxRange;
            this.beamMaxRange = beamMaxRange;
        }
    }

    private static final class ShipAccess {
        final MethodHandle getWeaponGroup;
        final MethodHandle isHulk;
        final MethodHandle isFighter;
        final MethodHandle getListenerManager;

        ShipAccess(MethodHandle getWeaponGroup, MethodHandle isHulk, MethodHandle isFighter,
                MethodHandle getListenerManager) {
            this.getWeaponGroup = getWeaponGroup;
            this.isHulk = isHulk;
            this.isFighter = isFighter;
            this.getListenerManager = getListenerManager;
        }
    }

    private static final class GroupAccess {
        final VarHandle weapons;

        GroupAccess(VarHandle weapons) {
            this.weapons = weapons;
        }
    }

    private static final class WeaponAccess {
        final MethodHandle getRange;
        final MethodHandle getProjectileFadeRange;
        final MethodHandle isBeam;
        final MethodHandle getType;
        final MethodHandle hasAIHint;
        final Object typeMissile;
        final Object hintDoNotAim;
        final Object hintGuidedPoor;
        final Object hintBomb;

        WeaponAccess(MethodHandle getRange, MethodHandle getProjectileFadeRange, MethodHandle isBeam,
                MethodHandle getType, MethodHandle hasAIHint, Object typeMissile,
                Object hintDoNotAim, Object hintGuidedPoor, Object hintBomb) {
            this.getRange = getRange;
            this.getProjectileFadeRange = getProjectileFadeRange;
            this.isBeam = isBeam;
            this.getType = getType;
            this.hasAIHint = hasAIHint;
            this.typeMissile = typeMissile;
            this.hintDoNotAim = hintDoNotAim;
            this.hintGuidedPoor = hintGuidedPoor;
            this.hintBomb = hintBomb;
        }
    }

    private static OutLayout resolveOutLayout(Class<?> outCls) {
        try {
            MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(outCls, MethodHandles.lookup());
            VarHandle max = lookup.findVarHandle(outCls, "o00000", float.class);
            VarHandle beam = lookup.findVarHandle(outCls, "\u00d400000", float.class);
            return new OutLayout(max, beam);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static ShipAccess buildShipAccess(Class<?> shipClass, Class<?> groupClass) {
        try {
            Method getGroup = shipClass.getMethod("getWeaponGroup", int.class);
            if (getGroup.getReturnType() != groupClass) return null;
            Method hulk = shipClass.getMethod("isHulk");
            if (hulk.getReturnType() != boolean.class) return null;
            Method fighter = shipClass.getMethod("isFighter");
            if (fighter.getReturnType() != boolean.class) return null;
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            MethodHandle g = lookup.unreflect(getGroup);
            MethodHandle h = lookup.unreflect(hulk);
            MethodHandle f = lookup.unreflect(fighter);
            MethodHandle lm = null;
            try {
                Method getLm = shipClass.getMethod("getListenerManager");
                lm = lookup.unreflect(getLm);
            } catch (Throwable ignored) {
                lm = null; // Missing getListenerManager stays conservative at build time.
            }
            return new ShipAccess(g, h, f, lm);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static GroupAccess buildGroupAccess(Class<?> groupClass) {
        try {
            Field field = findField(groupClass, "weapons");
            if (field == null || !List.class.isAssignableFrom(field.getType())) return null;
            MethodHandles.Lookup lookup = MethodHandles.privateLookupIn(field.getDeclaringClass(), MethodHandles.lookup());
            VarHandle vh = lookup.findVarHandle(field.getDeclaringClass(), "weapons", field.getType());
            return new GroupAccess(vh);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static WeaponAccess buildWeaponAccess(Class<?> weaponClass) {
        try {
            Method range = weaponClass.getMethod("getRange");
            if (range.getReturnType() != float.class) return null;
            Method fade = weaponClass.getMethod("getProjectileFadeRange");
            if (fade.getReturnType() != float.class) return null;
            Method beam = weaponClass.getMethod("isBeam");
            if (beam.getReturnType() != boolean.class) return null;
            Method type = weaponClass.getMethod("getType");
            Class<?> typeEnum = type.getReturnType();
            if (!typeEnum.isEnum()) return null;
            Object missile = findEnum(typeEnum, "MISSILE");
            if (missile == null) return null;
            Method hint = null;
            Class<?> hintEnum = null;
            for (Method m : weaponClass.getMethods()) {
                if (m.getName().equals("hasAIHint") && m.getParameterCount() == 1
                        && m.getReturnType() == boolean.class
                        && m.getParameterTypes()[0].isEnum()) {
                    hint = m;
                    hintEnum = m.getParameterTypes()[0];
                    break;
                }
            }
            if (hint == null) return null;
            Object doNotAim = findEnum(hintEnum, "DO_NOT_AIM");
            Object guidedPoor = findEnum(hintEnum, "GUIDED_POOR");
            Object bomb = findEnum(hintEnum, "BOMB");
            if (doNotAim == null || guidedPoor == null || bomb == null) return null;
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            return new WeaponAccess(
                    lookup.unreflect(range),
                    lookup.unreflect(fade),
                    lookup.unreflect(beam),
                    lookup.unreflect(type),
                    lookup.unreflect(hint),
                    missile, doNotAim, guidedPoor, bomb);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Field findField(Class<?> cls, String name) {
        for (Class<?> c = cls; c != null && c != Object.class; c = c.getSuperclass()) {
            try {
                return c.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {}
        }
        return null;
    }

    private static Object findEnum(Class<?> enumCls, String name) {
        Object[] constants = enumCls.getEnumConstants();
        if (constants == null) return null;
        for (Object c : constants) {
            if (((Enum<?>) c).name().equals(name)) return c;
        }
        return null;
    }

    private static final class ListenerLookup {
        final MethodHandle getListeners;

        ListenerLookup(MethodHandle getListeners) {
            this.getListeners = getListeners;
        }
    }

    private static final ClassValue<ListenerLookup> LISTENER_LOOKUP = new ClassValue<>() {
        @Override
        protected ListenerLookup computeValue(Class<?> cls) {
            try {
                MethodHandle mh = MethodHandles.publicLookup().findVirtual(
                        cls, "getListeners", MethodType.methodType(List.class, Class.class));
                return new ListenerLookup(mh);
            } catch (Throwable ignored) {
                return null;
            }
        }
    };

    private static boolean sameGameSource(Class<?> a, Class<?> b) {
        try {
            if (a == null || b == null) return false;
            ClassLoader la = a.getClassLoader();
            if (la == null || la != b.getClassLoader()) return false;
            ProtectionDomain pa = a.getProtectionDomain();
            ProtectionDomain pb = b.getProtectionDomain();
            if (pa == null || pb == null) return false;
            CodeSource sa = pa.getCodeSource();
            CodeSource sb = pb.getCodeSource();
            return sa != null && sa.equals(sb);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Conservative check: true when the listener manager is absent/unreadable, a bucket cannot be
     * parsed, or any listener is not one of the three stock names from the same loader/source.
     */
    private static boolean hasNonVanillaRangeListener(Object ship, ShipAccess sa) {
        if (sa.getListenerManager == null) return true;
        Object lm;
        try {
            lm = sa.getListenerManager.invoke(ship);
        } catch (Throwable t) {
            return true;
        }
        if (lm == null) return false;
        Class<?> rIface = rangeModifierInterface;
        Class<?> bIface = baseRangeModifierInterface;
        Class<?> shipClass = configuredShipClass;
        if (rIface == null || bIface == null || shipClass == null) return true;
        // Unknown listener-manager implementation: do not call its methods.
        if (!sameGameSource(lm.getClass(), shipClass)) return true;
        ListenerLookup lookup = LISTENER_LOOKUP.get(lm.getClass());
        if (lookup == null) return true;
        Set<String> stock = stockRangeListenerNames;
        if (hasForeignInBucket(lm, lookup.getListeners, rIface, rIface, stock)) return true;
        if (hasForeignInBucket(lm, lookup.getListeners, bIface, bIface, stock)) return true;
        return false;
    }

    private static boolean hasForeignInBucket(
            Object lm, MethodHandle getListeners, Class<?> iface, Class<?> anchor, Set<String> stock) {
        List<?> list;
        try {
            list = (List<?>) getListeners.invoke(lm, iface);
        } catch (Throwable t) {
            return true;
        }
        if (list == null) return true;
        if (list.isEmpty()) return false;
        for (int i = 0, n = list.size(); i < n; i++) {
            Object listener = list.get(i);
            if (listener == null) return true;
            Class<?> lc = listener.getClass();
            if (!stock.contains(lc.getName()) || !sameGameSource(lc, anchor)) return true;
        }
        return false;
    }

    private static boolean exactWeapon(Object weapon) {
        Class<?> k = configuredWeaponClass;
        if (k == null) return false;
        Class<?> c = weapon.getClass();
        if (k.isInterface()) {
            if (!k.isInstance(weapon) || !sameGameSource(c, k)) return false;
            String interfaceName = k.getName();
            if (interfaceName.equals(DualLaneGate.WEAPON8)) {
                return DualLaneGate.STOCK_WEAPONS8.contains(c.getName());
            }
            if (interfaceName.equals(DualLaneGate.WEAPON10)) {
                return DualLaneGate.STOCK_WEAPONS10.contains(c.getName());
            }
            // Unknown stock game interfaces fail closed; non-stock (unit-test fixture)
            // interfaces keep the same-loader/code-source contract.
            return !interfaceName.startsWith("com.fs.starfarer.");
        }
        return c == k;
    }

    private static boolean within2Ulp(float a, float b) {
        if (!(a > 0.0f) || !(b > 0.0f)) return false;
        int ia = Float.floatToRawIntBits(a);
        int ib = Float.floatToRawIntBits(b);
        int d = ia - ib;
        return d >= -2 && d <= 2;
    }

    // ------------------------------------------------------------------ build

    /**
     * Builds a fresh snapshot from exactly the supplied ship list without publishing it.
     * Never throws. Returns an empty snapshot for null input, disabled/unconfigured state,
     * or any unexpected failure.
     */
    public static Snapshot build(List<?> ships) {
        try {
            return build0(ships);
        } catch (Throwable ignored) {
            return EMPTY;
        }
    }

    private static Snapshot build0(List<?> ships) {
        if (ships == null) return EMPTY;
        if (!enabledOverride) return EMPTY;
        if (!configured && !ensureLazyConfigured()) return EMPTY;
        int n = ships.size();
        if (n == 0) return EMPTY;
        Class<?> shipClass = configuredShipClass;
        GroupAccess ga = CONFIG_GROUP;
        WeaponAccess wa = CONFIG_WEAPON;
        ShipAccess sa = CONFIG_SHIP;
        Class<?> groupClass = configuredGroupClass;
        if (shipClass == null || sa == null || ga == null || wa == null || groupClass == null) return EMPTY;
        STAT_BUILDS.increment();
        int want = n > (1 << 27) ? (1 << 28) : n * 2;
        Snapshot snap = new Snapshot(want);
        for (int i = 0; i < n; i++) {
            Object ship = ships.get(i);
            if (ship == null) continue;
            try {
                if (ship.getClass() != shipClass) {
                    snap.putSentinel(ship);
                    continue;
                }
                if ((boolean) sa.isHulk.invoke(ship)) continue;
                // Non-vanilla listeners are always sentinels: the summary reads getRange() before the
                // wave's frozen listener view is active, so its value cannot be proven equal to the
                // frozen value for stateful listeners. (Stricter than "may include when frozen".)
                if (hasNonVanillaRangeListener(ship, sa)) {
                    snap.putSentinel(ship);
                    continue;
                }
                boolean fighter = (boolean) sa.isFighter.invoke(ship);

                boolean sentinel = false;
                boolean hasNonBeam = false;
                boolean hasBeam = false;
                boolean ambiguousFront = false;
                float minRaw = Float.POSITIVE_INFINITY;
                float maxNonBeamBase = 0.0f;
                float maxNonBeamFront = 0.0f;
                float maxBeamBase = 0.0f;
                float maxBeamFront = 0.0f;
                float repNonBeamBase = 0.0f;
                float repNonBeamFront = 0.0f;
                float repNonBeamFrontRaw = 0.0f;
                float repBeamBase = 0.0f;
                float repBeamFront = 0.0f;

                for (int g = 0; g < 7 && !sentinel; g++) {
                    Object wg;
                    try {
                        wg = sa.getWeaponGroup.invoke(ship, g);
                    } catch (Throwable t) {
                        sentinel = true;
                        break;
                    }
                    if (wg == null) continue;
                    if (wg.getClass() != groupClass) {
                        sentinel = true;
                        break;
                    }
                    Object weaponsObj;
                    try {
                        weaponsObj = ga.weapons.get(wg);
                    } catch (Throwable t) {
                        sentinel = true;
                        break;
                    }
                    if (!(weaponsObj instanceof List<?>)) {
                        sentinel = true;
                        break;
                    }
                    List<?> weapons = (List<?>) weaponsObj;
                    for (int wi = 0, wn = weapons.size(); wi < wn; wi++) {
                        Object w = weapons.get(wi);
                        if (w == null || !exactWeapon(w)) {
                            sentinel = true;
                            break;
                        }
                        float raw;
                        boolean beam;
                        Object wType;
                        boolean doNotAim;
                        boolean guidedPoor;
                        boolean bomb;
                        float fade;
                        try {
                            raw = (float) wa.getRange.invoke(w);
                            beam = (boolean) wa.isBeam.invoke(w);
                            wType = (Object) wa.getType.invoke(w);
                            doNotAim = (boolean) wa.hasAIHint.invoke(w, wa.hintDoNotAim);
                            guidedPoor = (boolean) wa.hasAIHint.invoke(w, wa.hintGuidedPoor);
                            bomb = (boolean) wa.hasAIHint.invoke(w, wa.hintBomb);
                            fade = (float) wa.getProjectileFadeRange.invoke(w);
                        } catch (Throwable t) {
                            sentinel = true;
                            break;
                        }
                        if (!Float.isFinite(raw) || raw <= 0.0f) {
                            sentinel = true;
                            break;
                        }
                        if (!Float.isFinite(fade) || fade < 0.0f) {
                            sentinel = true;
                            break;
                        }
                        boolean isMissile = wa.typeMissile != null && wType == wa.typeMissile;
                        boolean suppress = guidedPoor || doNotAim;

                        float base = raw;
                        float frontBase = raw;
                        if (fighter) {
                            base += FIGHTER_BASE_BONUS;
                            frontBase += FIGHTER_BASE_BONUS;
                            frontBase += FIGHTER_FRONT_EXTRA;
                        }
                        if (!beam && (!isMissile || !suppress)) {
                            base += fade;
                            frontBase += fade;
                        }
                        if (!Float.isFinite(base) || !Float.isFinite(frontBase)) {
                            sentinel = true;
                            break;
                        }

                        if (beam) {
                            hasBeam = true;
                            if (base > maxBeamBase) maxBeamBase = base;
                            if (frontBase > maxBeamFront) maxBeamFront = frontBase;
                        } else {
                            hasNonBeam = true;
                            if (raw < minRaw) minRaw = raw;
                            if (base > maxNonBeamBase) maxNonBeamBase = base;
                            if (frontBase > maxNonBeamFront) maxNonBeamFront = frontBase;
                        }

                        boolean reportable = (!isMissile || !suppress) && !bomb;
                        if (reportable) {
                            if (beam) {
                                if (base > repBeamBase) repBeamBase = base;
                                if (frontBase > repBeamFront) repBeamFront = frontBase;
                            } else {
                                if (base > repNonBeamBase) repNonBeamBase = base;
                                if (repNonBeamFront == 0.0f) {
                                    repNonBeamFront = frontBase;
                                    repNonBeamFrontRaw = raw;
                                } else if (frontBase > repNonBeamFront) {
                                    if (within2Ulp(repNonBeamFront, frontBase) && repNonBeamFrontRaw != raw) {
                                        ambiguousFront = true;
                                    }
                                    repNonBeamFront = frontBase;
                                    repNonBeamFrontRaw = raw;
                                } else if (within2Ulp(frontBase, repNonBeamFront) && raw != repNonBeamFrontRaw) {
                                    ambiguousFront = true;
                                }
                            }
                        }
                    }
                }

                if (sentinel) {
                    snap.putSentinel(ship);
                } else {
                    byte flags = 0;
                    if (hasNonBeam) flags |= FLAG_HAS_NONBEAM;
                    if (hasBeam) flags |= FLAG_HAS_BEAM;
                    if (ambiguousFront) flags |= FLAG_AMBIGUOUS_FRONT;
                    if (fighter) flags |= FLAG_FIGHTER;
                    snap.put(ship, flags, minRaw, maxNonBeamBase, maxNonBeamFront, maxBeamBase, maxBeamFront,
                            repNonBeamBase, repNonBeamFront, repNonBeamFrontRaw, repBeamBase, repBeamFront);
                }
            } catch (Throwable t) {
                snap.putSentinel(ship);
            }
        }
        return snap;
    }

    // ------------------------------------------------------------------ hot path

    /**
     * Lock-free hot-path query invoked right before the weapon group loop in
     * {@code D.new} (RC8) / {@code D.Ò00000} (RC10).
     *
     * <p>Returns {@code true} ONLY inside an activated window when it is proven that NO weapon on
     * {@code enemy} can pass {@code !(dist > var26 + rSum)} in stock code, and the exact stock
     * reportedMax/reportedBeamMax updates have been written to {@code out}. Any doubt returns false
     * (the vanilla loop runs).
     */
    public static boolean shouldSkipAndApplyReported(
            Object enemy,
            Object out,
            float dist,
            float rSum,
            float closingSpeed,
            boolean selfHasFrontShield) {
        try {
            return shouldSkip0(enemy, out, dist, rSum, closingSpeed, selfHasFrontShield);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean shouldSkip0(
            Object enemy, Object out, float dist, float rSum, float closingSpeed, boolean front) {
        if (!enabledOverride || enemy == null || out == null) return false;
        if (!Float.isFinite(dist) || !Float.isFinite(rSum) || !Float.isFinite(closingSpeed)) {
            STAT_NON_FINITE.increment();
            return false;
        }
        STAT_CHECKED.increment();
        Snapshot snap = activeSnapshot;
        if (snap == null) {
            STAT_MISS.increment();
            return false;
        }
        int idx = snap.find(enemy);
        if (idx < 0) {
            STAT_MISS.increment();
            return false;
        }
        byte flags = snap.flags[idx];
        if ((flags & FLAG_SENTINEL) != 0) {
            STAT_SENTINEL.increment();
            return false;
        }
        Class<?> outClass = configuredOutClass;
        if (outClass == null || out.getClass() != outClass) {
            STAT_MISS.increment();
            return false;
        }

        boolean hasNonBeam = (flags & FLAG_HAS_NONBEAM) != 0;
        boolean hasBeam = (flags & FLAG_HAS_BEAM) != 0;
        float worst = 0.0f;

        if (hasNonBeam) {
            float maxNB = front ? snap.maxNonBeamFront[idx] : snap.maxNonBeamBase[idx];
            if (!Float.isFinite(maxNB)) {
                STAT_NON_FINITE.increment();
                return false;
            }
            if (front && closingSpeed > 0.0f) {
                float minRaw = snap.minPosNonBeamRaw[idx];
                if (!Float.isFinite(minRaw) || minRaw <= 0.0f) {
                    STAT_NON_FINITE.increment();
                    return false;
                }
                float twoClosing = 2.0f * closingSpeed;
                if (!Float.isFinite(twoClosing)) {
                    STAT_NON_FINITE.increment();
                    return false;
                }
                float worstRatio = twoClosing / minRaw;
                if (!Float.isFinite(worstRatio)) {
                    STAT_NON_FINITE.increment();
                    return false;
                }
                float worstScale = RANGE_MULT_BASE + worstRatio;
                if (!Float.isFinite(worstScale)) {
                    STAT_NON_FINITE.increment();
                    return false;
                }
                float scaled = maxNB * worstScale;
                if (!Float.isFinite(scaled)) {
                    STAT_NON_FINITE.increment();
                    return false;
                }
                worst = scaled;
            } else {
                float scaled = maxNB * RANGE_MULT_BASE;
                if (!Float.isFinite(scaled)) {
                    STAT_NON_FINITE.increment();
                    return false;
                }
                worst = scaled;
            }
        }

        if (hasBeam) {
            float maxB = front ? snap.maxBeamFront[idx] : snap.maxBeamBase[idx];
            if (!Float.isFinite(maxB)) {
                STAT_NON_FINITE.increment();
                return false;
            }
            if (maxB > worst) worst = maxB;
        }

        if (!Float.isFinite(worst)) {
            STAT_NON_FINITE.increment();
            return false;
        }
        float thresh = worst + rSum;
        if (!Float.isFinite(thresh)) {
            STAT_NON_FINITE.increment();
            return false;
        }
        float pad = SAFETY_PAD_MIN + 16.0f * Math.ulp(worst);
        if (!Float.isFinite(pad)) {
            STAT_NON_FINITE.increment();
            return false;
        }
        float padded = thresh + pad;
        if (!Float.isFinite(padded)) {
            STAT_NON_FINITE.increment();
            return false;
        }
        if (!(dist > padded)) {
            return false;
        }

        // Reproduce D.java:675-683 exactly. Reported updates happen BEFORE the distance check in
        // the stock loop, so a skip must write the same maximum the completed loop would have.
        if (front && closingSpeed > 0.0f) {
            if ((flags & FLAG_AMBIGUOUS_FRONT) != 0) return false;
            // Pull-back fighters omit the closing-speed term for the whole ship (D.java:610-617).
            // We do not prove that state here; fall back to vanilla for fighters with a reportable
            // non-beam weapon in this branch.
            if ((flags & FLAG_FIGHTER) != 0 && snap.repNonBeamFront[idx] > 0.0f) return false;
        }

        float repBeam = front
                ? snap.repBeamFront[idx]
                : snap.repBeamBase[idx];
        if (!Float.isFinite(repBeam)) return false;

        float repOther = 0.0f;
        if (!front || closingSpeed <= 0.0f) {
            float nb = front ? snap.repNonBeamFront[idx] : snap.repNonBeamBase[idx];
            if (!Float.isFinite(nb)) return false;
            if (nb > 0.0f) {
                float scaled = nb * RANGE_MULT_BASE;
                if (!Float.isFinite(scaled)) return false;
                repOther = scaled / RANGE_MULT_BASE;
                if (!Float.isFinite(repOther)) return false;
            }
        } else {
            float nb = snap.repNonBeamFront[idx];
            if (!Float.isFinite(nb)) return false;
            if (nb > 0.0f) {
                float rawRange = snap.repNonBeamFrontRaw[idx];
                if (!Float.isFinite(rawRange) || rawRange <= 0.0f) return false;
                float twoClosing = 2.0f * closingSpeed;
                if (!Float.isFinite(twoClosing)) return false;
                float ratio = twoClosing / rawRange;
                if (!Float.isFinite(ratio)) return false;
                float v27 = RANGE_MULT_BASE + ratio;
                if (!Float.isFinite(v27)) return false;
                float scaled = nb * v27;
                if (!Float.isFinite(scaled)) return false;
                repOther = scaled / v27;
                if (!Float.isFinite(repOther)) return false;
            }
        }

        float repMax = repBeam > repOther ? repBeam : repOther;
        if (!Float.isFinite(repMax)) return false;

        OutLayout layout = CONFIG_OUT;
        if (layout == null) return false;
        float curMax = (float) layout.maxRange.get(out);
        if (repMax > curMax) {
            layout.maxRange.set(out, repMax);
        }
        float curBeam = (float) layout.beamMaxRange.get(out);
        if (repBeam > curBeam) {
            layout.beamMaxRange.set(out, repBeam);
        }
        STAT_SKIPPED.increment();
        return true;
    }

    /**
     * Pure bound-query helper for differential verification and diagnostics (no side effects).
     * Returns the padded conservative threshold (without rSum) or SENTINEL_NEVER_SKIP on any miss
     * or non-finite intermediate.
     */
    public static float queryConservativeBound(Object enemy, float closingSpeed, boolean selfHasFrontShield) {
        try {
            if (!enabledOverride) return SENTINEL_NEVER_SKIP;
            Snapshot snap = activeSnapshot;
            if (snap == null || enemy == null) return SENTINEL_NEVER_SKIP;
            int idx = snap.find(enemy);
            if (idx < 0) return SENTINEL_NEVER_SKIP;
            byte flags = snap.flags[idx];
            if ((flags & FLAG_SENTINEL) != 0) return SENTINEL_NEVER_SKIP;
            if (!Float.isFinite(closingSpeed)) return SENTINEL_NEVER_SKIP;
            boolean front = selfHasFrontShield;
            boolean hasNonBeam = (flags & FLAG_HAS_NONBEAM) != 0;
            boolean hasBeam = (flags & FLAG_HAS_BEAM) != 0;
            float worst = 0.0f;
            if (hasNonBeam) {
                float maxNB = front ? snap.maxNonBeamFront[idx] : snap.maxNonBeamBase[idx];
                if (!Float.isFinite(maxNB)) return SENTINEL_NEVER_SKIP;
                if (front && closingSpeed > 0.0f) {
                    float minRaw = snap.minPosNonBeamRaw[idx];
                    if (!Float.isFinite(minRaw) || minRaw <= 0.0f) return SENTINEL_NEVER_SKIP;
                    float twoClosing = 2.0f * closingSpeed;
                    if (!Float.isFinite(twoClosing)) return SENTINEL_NEVER_SKIP;
                    float worstRatio = twoClosing / minRaw;
                    if (!Float.isFinite(worstRatio)) return SENTINEL_NEVER_SKIP;
                    float worstScale = RANGE_MULT_BASE + worstRatio;
                    if (!Float.isFinite(worstScale)) return SENTINEL_NEVER_SKIP;
                    float scaled = maxNB * worstScale;
                    if (!Float.isFinite(scaled)) return SENTINEL_NEVER_SKIP;
                    worst = scaled;
                } else {
                    float scaled = maxNB * RANGE_MULT_BASE;
                    if (!Float.isFinite(scaled)) return SENTINEL_NEVER_SKIP;
                    worst = scaled;
                }
            }
            if (hasBeam) {
                float maxB = front ? snap.maxBeamFront[idx] : snap.maxBeamBase[idx];
                if (!Float.isFinite(maxB)) return SENTINEL_NEVER_SKIP;
                if (maxB > worst) worst = maxB;
            }
            if (!Float.isFinite(worst)) return SENTINEL_NEVER_SKIP;
            float pad = SAFETY_PAD_MIN + 16.0f * Math.ulp(worst);
            if (!Float.isFinite(pad)) return SENTINEL_NEVER_SKIP;
            float padded = worst + pad;
            if (!Float.isFinite(padded)) return SENTINEL_NEVER_SKIP;
            return padded;
        } catch (Throwable ignored) {
            return SENTINEL_NEVER_SKIP;
        }
    }
}
