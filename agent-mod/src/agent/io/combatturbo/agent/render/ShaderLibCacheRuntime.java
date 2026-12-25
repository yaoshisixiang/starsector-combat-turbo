package io.combatturbo.agent.render;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiPredicate;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Zero-allocation bounded open-addressing caches and same-frame visible-ship list reuse
 * for GraphicsLib ShaderLib, TextureData, and LightShader.
 * Strictly isolated from game, LWJGL, GraphicsLib, and ASM constant-pool references.
 */
public final class ShaderLibCacheRuntime {
    public static final Object CACHE_MISS = new Object();

    private static final Object NULL_SENTINEL = new Object();
    private static final int TABLE_SIZE = 16384;
    private static final int TABLE_MASK = TABLE_SIZE - 1;
    private static final int MAX_PROBE = 32;
    private static final int MAX_FRAME = 0x7FFFF;
    private static final String WPN_TEX_OVD_KEY = "SL_wpnTexOvd";

    // Weapon texture open-addressing table
    private static final Object[] WPN_KEYS = new Object[TABLE_SIZE];
    private static final int[] WPN_PACKED = new int[TABLE_SIZE];
    private static final Object[] WPN_OVD_IDS = new Object[TABLE_SIZE];
    private static final Object[] WPN_VALUES = new Object[TABLE_SIZE];
    private static final Object[] WPN_SPRITES = new Object[TABLE_SIZE];
    private static final byte[] WPN_STATES = new byte[TABLE_SIZE];
    private static int wpnCount;

    // TextureData open-addressing table
    private static final String[] TD_KEYS = new String[TABLE_SIZE];
    private static final int[] TD_MAP_ORDS = new int[TABLE_SIZE];
    private static final int[] TD_TYPE_ORDS = new int[TABLE_SIZE];
    private static final int[] TD_FRAMES = new int[TABLE_SIZE];
    private static final byte[] TD_HAS_OBJ = new byte[TABLE_SIZE];
    private static final Object[] TD_VALUES = new Object[TABLE_SIZE];
    private static final Object[] TD_SPRITES = new Object[TABLE_SIZE];
    private static final byte[] TD_STATES = new byte[TABLE_SIZE];
    private static int tdCount;

    // Active combat/settings coherence state
    private static WeakReference<Object> activeEngineRef = new WeakReference<>(null);
    private static int activeSettingsMask;
    private static boolean hasActiveSettingsMask;

    // LightShader same-frame visible-ship reuse state
    private static boolean inLightPass;
    private static boolean passValid;
    private static Object passEngine;
    private static int passVpLLXBits;
    private static int passVpLLYBits;
    private static int passVpWBits;
    private static int passVpHBits;
    private static int passRawShipsSize;
    private static List<Object> cachedVisibleShips;

    // Test seams
    private static volatile Supplier<Object> engineSupplierForTests;
    private static volatile IntSupplier settingsMaskSupplierForTests;
    private static volatile BiPredicate<Object, Float> onScreenPredicateForTests;

    // Reflection caches (lazily resolved via ClassValue or joined names)
    private static volatile boolean globalLookupDone;
    private static volatile Method globalGetCombatEngine;
    private static volatile boolean settingsLookupDone;
    private static volatile Method tdIsLoadMaterial;
    private static volatile Method tdIsLoadNormal;
    private static volatile Method tdIsLoadSurface;
    private static volatile Method glsAutoGenNormals;
    private static volatile boolean combatUtilsLookupDone;
    private static volatile Method combatUtilsIsVisible;

    private static final ClassValue<EntryAccess> ENTRY_CACHE = new ClassValue<>() {
        @Override
        protected EntryAccess computeValue(Class<?> type) {
            return new EntryAccess(type);
        }
    };

    private static final ClassValue<EngineAccess> ENGINE_CACHE = new ClassValue<>() {
        @Override
        protected EngineAccess computeValue(Class<?> type) {
            return new EngineAccess(type);
        }
    };

    private static final ClassValue<ViewportAccess> VIEWPORT_CACHE = new ClassValue<>() {
        @Override
        protected ViewportAccess computeValue(Class<?> type) {
            return new ViewportAccess(type);
        }
    };

    private static final ClassValue<ShipAccess> SHIP_CACHE = new ClassValue<>() {
        @Override
        protected ShipAccess computeValue(Class<?> type) {
            return new ShipAccess(type);
        }
    };

    // Telemetry counters
    private static final AtomicLong WEAPON_HITS = new AtomicLong();
    private static final AtomicLong WEAPON_MISSES = new AtomicLong();
    private static final AtomicLong TEX_DATA_HITS = new AtomicLong();
    private static final AtomicLong TEX_DATA_MISSES = new AtomicLong();
    private static final AtomicLong VISIBLE_LIST_REUSES = new AtomicLong();
    private static final AtomicLong INVALIDATIONS = new AtomicLong();

    private ShaderLibCacheRuntime() {
    }

    public static boolean isCacheMiss(Object v) {
        return v == CACHE_MISS;
    }

    public static Object unwrap(Object v) {
        return (v == NULL_SENTINEL) ? null : v;
    }

    public static synchronized Object lookupWeaponTexture(Object weapon, Object texType, Object objType, int frame) {
        if (weapon == null || frame < 0 || frame > MAX_FRAME) {
            WEAPON_MISSES.incrementAndGet();
            return CACHE_MISS;
        }
        int texOrd = enumOrdinal(texType);
        int objOrd = enumOrdinal(objType);
        if (texOrd < 0 || objOrd < 0 || texOrd > 7 || objOrd > 63) {
            WEAPON_MISSES.incrementAndGet();
            return CACHE_MISS;
        }

        Object engine = resolveEngine();
        checkCoherence(engine);
        int packed = ((texOrd & 0x7) << 25) | ((objOrd & 0x3F) << 19) | (frame & MAX_FRAME);
        Object curOvd = resolveWeaponOverride(engine, weapon);

        int idx = mixHash(System.identityHashCode(weapon) ^ (packed * 0x9E3779B1)) & TABLE_MASK;
        for (int probe = 0; probe < MAX_PROBE; probe++) {
            int slot = (idx + probe) & TABLE_MASK;
            byte st = WPN_STATES[slot];
            if (st == 0) {
                break;
            }
            if (st == 2) {
                continue;
            }
            if (WPN_KEYS[slot] == weapon && WPN_PACKED[slot] == packed) {
                if (!Objects.equals(WPN_OVD_IDS[slot], curOvd)) {
                    clearWeaponSlot(slot);
                    WEAPON_MISSES.incrementAndGet();
                    return CACHE_MISS;
                }
                Object val = WPN_VALUES[slot];
                if (val == NULL_SENTINEL) {
                    WEAPON_HITS.incrementAndGet();
                    return NULL_SENTINEL;
                }
                if (isEntryValid(val, WPN_SPRITES[slot])) {
                    WEAPON_HITS.incrementAndGet();
                    return val;
                }
                clearWeaponSlot(slot);
                WEAPON_MISSES.incrementAndGet();
                return CACHE_MISS;
            }
        }
        WEAPON_MISSES.incrementAndGet();
        return CACHE_MISS;
    }

    public static synchronized void storeWeaponTexture(
            Object entry, Object weapon, Object texType, Object objType, int frame) {
        if (weapon == null || frame < 0 || frame > MAX_FRAME) {
            return;
        }
        int texOrd = enumOrdinal(texType);
        int objOrd = enumOrdinal(objType);
        if (texOrd < 0 || objOrd < 0 || texOrd > 7 || objOrd > 63) {
            return;
        }

        Object sprite = null;
        Object toStore;
        if (entry == null) {
            toStore = NULL_SENTINEL;
        } else {
            sprite = readValidEntrySprite(entry);
            if (sprite == null) {
                return;
            }
            toStore = entry;
        }

        Object engine = resolveEngine();
        checkCoherence(engine);
        int packed = ((texOrd & 0x7) << 25) | ((objOrd & 0x3F) << 19) | (frame & MAX_FRAME);
        Object curOvd = resolveWeaponOverride(engine, weapon);

        if (wpnCount >= (TABLE_SIZE * 3) / 4) {
            clearWeaponTable();
        }

        int idx = mixHash(System.identityHashCode(weapon) ^ (packed * 0x9E3779B1)) & TABLE_MASK;
        int firstEmpty = -1;
        for (int probe = 0; probe < MAX_PROBE; probe++) {
            int slot = (idx + probe) & TABLE_MASK;
            byte st = WPN_STATES[slot];
            if (st == 0) {
                if (firstEmpty < 0) {
                    firstEmpty = slot;
                }
                break;
            }
            if (st == 2) {
                if (firstEmpty < 0) {
                    firstEmpty = slot;
                }
                continue;
            }
            if (WPN_KEYS[slot] == weapon && WPN_PACKED[slot] == packed) {
                WPN_OVD_IDS[slot] = curOvd;
                WPN_VALUES[slot] = toStore;
                WPN_SPRITES[slot] = sprite;
                return;
            }
        }
        int target = (firstEmpty >= 0) ? firstEmpty : idx;
        if (WPN_STATES[target] == 0) {
            wpnCount++;
        }
        WPN_KEYS[target] = weapon;
        WPN_PACKED[target] = packed;
        WPN_OVD_IDS[target] = curOvd;
        WPN_VALUES[target] = toStore;
        WPN_SPRITES[target] = sprite;
        WPN_STATES[target] = 1;
    }

    public static synchronized Object lookupTextureData(
            String key, Object map, Object type, int frame, Object object, boolean unloadedOk) {
        if (unloadedOk || key == null) {
            TEX_DATA_MISSES.incrementAndGet();
            return CACHE_MISS;
        }
        int mapOrd = enumOrdinal(map);
        int typeOrd = enumOrdinal(type);
        byte hasObj = (object != null) ? (byte) 1 : (byte) 0;

        Object engine = resolveEngine();
        checkCoherence(engine);

        int h = key.hashCode() ^ (mapOrd * 0x9E3779B1) ^ (typeOrd * 0x85EBCA6B) ^ (frame * 0xC2B2AE35) ^ hasObj;
        int idx = mixHash(h) & TABLE_MASK;
        for (int probe = 0; probe < MAX_PROBE; probe++) {
            int slot = (idx + probe) & TABLE_MASK;
            byte st = TD_STATES[slot];
            if (st == 0) {
                break;
            }
            if (st == 2) {
                continue;
            }
            if (TD_MAP_ORDS[slot] == mapOrd
                    && TD_TYPE_ORDS[slot] == typeOrd
                    && TD_FRAMES[slot] == frame
                    && TD_HAS_OBJ[slot] == hasObj
                    && key.equals(TD_KEYS[slot])) {
                Object val = TD_VALUES[slot];
                if (val == NULL_SENTINEL) {
                    TEX_DATA_HITS.incrementAndGet();
                    return NULL_SENTINEL;
                }
                if (isEntryValid(val, TD_SPRITES[slot])) {
                    TEX_DATA_HITS.incrementAndGet();
                    return val;
                }
                clearTdSlot(slot);
                TEX_DATA_MISSES.incrementAndGet();
                return CACHE_MISS;
            }
        }
        TEX_DATA_MISSES.incrementAndGet();
        return CACHE_MISS;
    }

    public static synchronized void storeTextureData(
            Object entry, String key, Object map, Object type, int frame, Object object, boolean unloadedOk) {
        if (unloadedOk || key == null) {
            return;
        }
        Object sprite = null;
        Object toStore;
        if (entry == null) {
            toStore = NULL_SENTINEL;
        } else {
            sprite = readValidEntrySprite(entry);
            if (sprite == null) {
                return;
            }
            toStore = entry;
        }

        Object engine = resolveEngine();
        checkCoherence(engine);

        int mapOrd = enumOrdinal(map);
        int typeOrd = enumOrdinal(type);
        byte hasObj = (object != null) ? (byte) 1 : (byte) 0;

        if (tdCount >= (TABLE_SIZE * 3) / 4) {
            clearTdTable();
        }

        int h = key.hashCode() ^ (mapOrd * 0x9E3779B1) ^ (typeOrd * 0x85EBCA6B) ^ (frame * 0xC2B2AE35) ^ hasObj;
        int idx = mixHash(h) & TABLE_MASK;
        int firstEmpty = -1;
        for (int probe = 0; probe < MAX_PROBE; probe++) {
            int slot = (idx + probe) & TABLE_MASK;
            byte st = TD_STATES[slot];
            if (st == 0) {
                if (firstEmpty < 0) {
                    firstEmpty = slot;
                }
                break;
            }
            if (st == 2) {
                if (firstEmpty < 0) {
                    firstEmpty = slot;
                }
                continue;
            }
            if (TD_MAP_ORDS[slot] == mapOrd
                    && TD_TYPE_ORDS[slot] == typeOrd
                    && TD_FRAMES[slot] == frame
                    && TD_HAS_OBJ[slot] == hasObj
                    && key.equals(TD_KEYS[slot])) {
                TD_VALUES[slot] = toStore;
                TD_SPRITES[slot] = sprite;
                return;
            }
        }
        int target = (firstEmpty >= 0) ? firstEmpty : idx;
        if (TD_STATES[target] == 0) {
            tdCount++;
        }
        TD_KEYS[target] = key;
        TD_MAP_ORDS[target] = mapOrd;
        TD_TYPE_ORDS[target] = typeOrd;
        TD_FRAMES[target] = frame;
        TD_HAS_OBJ[target] = hasObj;
        TD_VALUES[target] = toStore;
        TD_SPRITES[target] = sprite;
        TD_STATES[target] = 1;
    }

    public static synchronized void invalidateAll() {
        clearWeaponTable();
        clearTdTable();
        INVALIDATIONS.incrementAndGet();
    }

    public static synchronized void beginLightPass(Object lightShader, Object viewport) {
        inLightPass = true;
        passValid = false;
        passEngine = null;
        cachedVisibleShips = null;
    }

    public static synchronized void endLightPass() {
        inLightPass = false;
        passValid = false;
        passEngine = null;
        cachedVisibleShips = null;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    public static synchronized List<?> prepareVisibleShips(
            List<?> ships, Comparator<?> cmp, Object viewport, int pass) {
        if (ships == null) {
            return null;
        }
        Object engine = resolveEngine();
        int rawSize = ships.size();

        if (pass == 1 && inLightPass && passValid && cachedVisibleShips != null
                && engine == passEngine
                && rawSize == passRawShipsSize
                && viewportMatches(viewport)) {
            VISIBLE_LIST_REUSES.incrementAndGet();
            return cachedVisibleShips;
        }

        if (cmp != null && rawSize > 1) {
            Collections.sort((List) ships, (Comparator) cmp);
        }

        if (viewport == null || rawSize == 0) {
            cachedVisibleShips = null;
            passValid = false;
            return ships;
        }

        ViewportAccess vpa = VIEWPORT_CACHE.get(viewport.getClass());
        if (!vpa.valid) {
            passValid = false;
            return ships;
        }

        int llxBits;
        int llyBits;
        int vwBits;
        int vhBits;
        try {
            float llx = ((Number) vpa.getLLX.invoke(viewport)).floatValue();
            float lly = ((Number) vpa.getLLY.invoke(viewport)).floatValue();
            float vw = ((Number) vpa.getVisibleWidth.invoke(viewport)).floatValue();
            float vh = ((Number) vpa.getVisibleHeight.invoke(viewport)).floatValue();
            if (!Float.isFinite(llx) || !Float.isFinite(lly)
                    || !Float.isFinite(vw) || !Float.isFinite(vh)) {
                passValid = false;
                return ships;
            }
            llxBits = Float.floatToRawIntBits(llx);
            llyBits = Float.floatToRawIntBits(lly);
            vwBits = Float.floatToRawIntBits(vw);
            vhBits = Float.floatToRawIntBits(vh);
        } catch (Throwable t) {
            passValid = false;
            return ships;
        }

        ArrayList<Object> filtered = new ArrayList<>(Math.min(rawSize, 256));
        for (int i = 0; i < rawSize; i++) {
            Object ship = ships.get(i);
            if (ship == null) {
                continue;
            }
            if (shouldIncludeShip(ship, viewport, vpa)) {
                filtered.add(ship);
            }
        }
        List<Object> snapshot = Collections.unmodifiableList(filtered);
        if (inLightPass) {
            cachedVisibleShips = snapshot;
            passEngine = engine;
            passVpLLXBits = llxBits;
            passVpLLYBits = llyBits;
            passVpWBits = vwBits;
            passVpHBits = vhBits;
            passRawShipsSize = rawSize;
            passValid = true;
        } else {
            cachedVisibleShips = null;
            passValid = false;
        }
        return snapshot;
    }

    public static void setEngineSupplierForTests(Supplier<Object> supplier) {
        engineSupplierForTests = supplier;
    }

    public static void setSettingsMaskSupplierForTests(IntSupplier supplier) {
        settingsMaskSupplierForTests = supplier;
    }

    public static void setOnScreenPredicateForTests(BiPredicate<Object, Float> predicate) {
        onScreenPredicateForTests = predicate;
    }

    public static synchronized void onCombatEnd() {
        clearWeaponTable();
        clearTdTable();
        activeEngineRef = new WeakReference<>(null);
        hasActiveSettingsMask = false;
        endLightPass();
        INVALIDATIONS.incrementAndGet();
    }

    public static synchronized void resetForTests() {
        clearWeaponTable();
        clearTdTable();
        activeEngineRef = new WeakReference<>(null);
        activeSettingsMask = 0;
        hasActiveSettingsMask = false;
        endLightPass();
        engineSupplierForTests = null;
        settingsMaskSupplierForTests = null;
        onScreenPredicateForTests = null;
        globalLookupDone = false;
        globalGetCombatEngine = null;
        settingsLookupDone = false;
        tdIsLoadMaterial = null;
        tdIsLoadNormal = null;
        tdIsLoadSurface = null;
        glsAutoGenNormals = null;
        combatUtilsLookupDone = false;
        combatUtilsIsVisible = null;
        WEAPON_HITS.set(0L);
        WEAPON_MISSES.set(0L);
        TEX_DATA_HITS.set(0L);
        TEX_DATA_MISSES.set(0L);
        VISIBLE_LIST_REUSES.set(0L);
        INVALIDATIONS.set(0L);
    }

    public static long weaponHits() {
        return WEAPON_HITS.get();
    }

    public static long weaponMisses() {
        return WEAPON_MISSES.get();
    }

    public static long texDataHits() {
        return TEX_DATA_HITS.get();
    }

    public static long texDataMisses() {
        return TEX_DATA_MISSES.get();
    }

    public static long visibleListReuses() {
        return VISIBLE_LIST_REUSES.get();
    }

    public static long invalidations() {
        return INVALIDATIONS.get();
    }

    // ---- Coherence & helpers ----

    private static void checkCoherence(Object engine) {
        Object prevEngine = activeEngineRef.get();
        if (engine != prevEngine) {
            if (prevEngine != null || engine != null) {
                clearWeaponTable();
                clearTdTable();
                passValid = false;
                passEngine = null;
                cachedVisibleShips = null;
                INVALIDATIONS.incrementAndGet();
                activeEngineRef = new WeakReference<>(engine);
            }
        }
        int mask = resolveSettingsMask();
        if (!hasActiveSettingsMask) {
            activeSettingsMask = mask;
            hasActiveSettingsMask = true;
        } else if (mask != activeSettingsMask) {
            activeSettingsMask = mask;
            clearWeaponTable();
            clearTdTable();
            INVALIDATIONS.incrementAndGet();
        }
    }

    private static void clearWeaponTable() {
        Arrays.fill(WPN_KEYS, null);
        Arrays.fill(WPN_OVD_IDS, null);
        Arrays.fill(WPN_VALUES, null);
        Arrays.fill(WPN_SPRITES, null);
        Arrays.fill(WPN_STATES, (byte) 0);
        wpnCount = 0;
    }

    private static void clearWeaponSlot(int slot) {
        if (WPN_STATES[slot] == 1) {
            WPN_KEYS[slot] = null;
            WPN_OVD_IDS[slot] = null;
            WPN_VALUES[slot] = null;
            WPN_SPRITES[slot] = null;
            WPN_STATES[slot] = 2;
        }
    }

    private static void clearTdTable() {
        Arrays.fill(TD_KEYS, null);
        Arrays.fill(TD_VALUES, null);
        Arrays.fill(TD_SPRITES, null);
        Arrays.fill(TD_STATES, (byte) 0);
        tdCount = 0;
    }

    private static void clearTdSlot(int slot) {
        if (TD_STATES[slot] == 1) {
            TD_KEYS[slot] = null;
            TD_VALUES[slot] = null;
            TD_SPRITES[slot] = null;
            TD_STATES[slot] = 2;
        }
    }

    private static int mixHash(int h) {
        h ^= (h >>> 16);
        h *= 0x7FEB352D;
        h ^= (h >>> 15);
        h *= 0x846CA68B;
        h ^= (h >>> 16);
        return h;
    }

    private static int enumOrdinal(Object o) {
        if (o instanceof Enum<?> e) {
            return e.ordinal();
        }
        return -1;
    }

    private static Object resolveEngine() {
        Supplier<Object> supplier = engineSupplierForTests;
        if (supplier != null) {
            return supplier.get();
        }
        try {
            if (!globalLookupDone) {
                String className = String.join(".", "com", "fs", "starfarer", "api", "Global");
                ClassLoader cl = Thread.currentThread().getContextClassLoader();
                Class<?> g = (cl != null) ? Class.forName(className, false, cl) : Class.forName(className);
                Method m = g.getMethod("getCombatEngine");
                globalGetCombatEngine = m;
                globalLookupDone = true;
            }
            Method m = globalGetCombatEngine;
            return (m != null) ? m.invoke(null) : null;
        } catch (Throwable t) {
            globalLookupDone = true;
            return null;
        }
    }

    private static int resolveSettingsMask() {
        IntSupplier supplier = settingsMaskSupplierForTests;
        if (supplier != null) {
            return supplier.getAsInt();
        }
        try {
            if (!settingsLookupDone) {
                ClassLoader cl = Thread.currentThread().getContextClassLoader();
                String tdName = String.join(".", "org", "dark", "shaders", "util", "TextureData");
                String glsName = String.join(".", "org", "dark", "shaders", "util", "GraphicsLibSettings");
                try {
                    Class<?> td = (cl != null) ? Class.forName(tdName, false, cl) : Class.forName(tdName);
                    tdIsLoadMaterial = td.getMethod("isLoadMaterial");
                    tdIsLoadNormal = td.getMethod("isLoadNormal");
                    tdIsLoadSurface = td.getMethod("isLoadSurface");
                } catch (Throwable ignored) {
                }
                try {
                    Class<?> gls = (cl != null) ? Class.forName(glsName, false, cl) : Class.forName(glsName);
                    glsAutoGenNormals = gls.getMethod("autoGenNormals");
                } catch (Throwable ignored) {
                }
                settingsLookupDone = true;
            }
            int mask = 0;
            if (invokeBoolStatic(tdIsLoadMaterial)) mask |= 1;
            if (invokeBoolStatic(tdIsLoadNormal)) mask |= 2;
            if (invokeBoolStatic(tdIsLoadSurface)) mask |= 4;
            if (invokeBoolStatic(glsAutoGenNormals)) mask |= 8;
            return mask;
        } catch (Throwable t) {
            settingsLookupDone = true;
            return 0;
        }
    }

    private static boolean invokeBoolStatic(Method m) {
        if (m == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(m.invoke(null));
        } catch (Throwable t) {
            return false;
        }
    }

    private static Object resolveWeaponOverride(Object engine, Object weapon) {
        if (engine == null || weapon == null) {
            return null;
        }
        try {
            EngineAccess ea = ENGINE_CACHE.get(engine.getClass());
            if (ea.getCustomData == null) {
                return null;
            }
            Object raw = ea.getCustomData.invoke(engine);
            if (!(raw instanceof Map<?, ?> customData)) {
                return null;
            }
            Object ovdRaw = customData.get(WPN_TEX_OVD_KEY);
            if (!(ovdRaw instanceof Map<?, ?> ovdMap) || ovdMap.isEmpty()) {
                return null;
            }
            return ovdMap.get(weapon);
        } catch (Throwable t) {
            return null;
        }
    }

    private static Object readValidEntrySprite(Object entry) {
        try {
            EntryAccess ea = ENTRY_CACHE.get(entry.getClass());
            if (!ea.valid) {
                return null;
            }
            boolean loaded = ea.readLoaded(entry);
            if (!loaded) {
                return null;
            }
            return ea.readSprite(entry);
        } catch (Throwable t) {
            return null;
        }
    }

    private static boolean isEntryValid(Object entry, Object expectedSprite) {
        if (entry == null || expectedSprite == null) {
            return false;
        }
        Object curSprite = readValidEntrySprite(entry);
        return curSprite != null && curSprite == expectedSprite;
    }

    private static boolean viewportMatches(Object vp) {
        if (vp == null) {
            return false;
        }
        ViewportAccess vpa = VIEWPORT_CACHE.get(vp.getClass());
        if (!vpa.valid) {
            return false;
        }
        try {
            float llx = ((Number) vpa.getLLX.invoke(vp)).floatValue();
            float lly = ((Number) vpa.getLLY.invoke(vp)).floatValue();
            float vw = ((Number) vpa.getVisibleWidth.invoke(vp)).floatValue();
            float vh = ((Number) vpa.getVisibleHeight.invoke(vp)).floatValue();
            return Float.floatToRawIntBits(llx) == passVpLLXBits
                    && Float.floatToRawIntBits(lly) == passVpLLYBits
                    && Float.floatToRawIntBits(vw) == passVpWBits
                    && Float.floatToRawIntBits(vh) == passVpHBits;
        } catch (Throwable t) {
            return false;
        }
    }

    private static boolean shouldIncludeShip(Object ship, Object viewport, ViewportAccess vpa) {
        try {
            ShipAccess sa = SHIP_CACHE.get(ship.getClass());
            if (sa.isDoNotRender != null && Boolean.TRUE.equals(sa.isDoNotRender.invoke(ship))) {
                return false;
            }
            if (sa.hasDoNotRenderKey != null && Boolean.TRUE.equals(sa.hasDoNotRenderKey.invoke(ship))) {
                return false;
            }
            BiPredicate<Object, Float> pred = onScreenPredicateForTests;
            if (pred != null) {
                float radius = (sa.getCollisionRadius != null)
                        ? ((Number) sa.getCollisionRadius.invoke(ship)).floatValue()
                        : 0.0f;
                return pred.test(ship, radius);
            }
            if (!combatUtilsLookupDone) {
                String className = String.join(".", "org", "lazywizard", "lazylib", "combat", "CombatUtils");
                ClassLoader cl = Thread.currentThread().getContextClassLoader();
                try {
                    Class<?> cu = (cl != null) ? Class.forName(className, false, cl) : Class.forName(className);
                    for (Method m : cu.getMethods()) {
                        if ("isVisible".equals(m.getName()) && m.getParameterCount() == 1) {
                            combatUtilsIsVisible = m;
                            break;
                        }
                    }
                } catch (Throwable ignored) {
                }
                combatUtilsLookupDone = true;
            }
            if (combatUtilsIsVisible != null) {
                return Boolean.TRUE.equals(combatUtilsIsVisible.invoke(null, ship));
            }
            return true;
        } catch (Throwable t) {
            return true;
        }
    }

    private static Field findFieldHierarchy(Class<?> cls, String name) {
        Class<?> cur = cls;
        while (cur != null && cur != Object.class) {
            try {
                Field f = cur.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {
                cur = cur.getSuperclass();
            }
        }
        return null;
    }

    private static Method findNoArgMethod(Class<?> cls, String name) {
        try {
            Method m = cls.getMethod(name);
            m.setAccessible(true);
            return m;
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    private static final class EntryAccess {
        final Field loadedField;
        final Method isLoadedMethod;
        final Field spriteField;
        final Method getSpriteMethod;
        final boolean valid;

        EntryAccess(Class<?> owner) {
            this.loadedField = findFieldHierarchy(owner, "loaded");
            this.isLoadedMethod = (loadedField == null) ? findNoArgMethod(owner, "isLoaded") : null;
            this.spriteField = findFieldHierarchy(owner, "sprite");
            this.getSpriteMethod = (spriteField == null) ? findNoArgMethod(owner, "getSprite") : null;
            this.valid = (loadedField != null || isLoadedMethod != null)
                    && (spriteField != null || getSpriteMethod != null);
        }

        boolean readLoaded(Object entry) throws Throwable {
            if (loadedField != null) {
                return loadedField.getBoolean(entry);
            }
            return Boolean.TRUE.equals(isLoadedMethod.invoke(entry));
        }

        Object readSprite(Object entry) throws Throwable {
            if (spriteField != null) {
                return spriteField.get(entry);
            }
            return getSpriteMethod.invoke(entry);
        }
    }

    private static final class EngineAccess {
        final Method getCustomData;

        EngineAccess(Class<?> owner) {
            this.getCustomData = findNoArgMethod(owner, "getCustomData");
        }
    }

    private static final class ViewportAccess {
        final Method getLLX;
        final Method getLLY;
        final Method getVisibleWidth;
        final Method getVisibleHeight;
        final boolean valid;

        ViewportAccess(Class<?> owner) {
            this.getLLX = findNoArgMethod(owner, "getLLX");
            this.getLLY = findNoArgMethod(owner, "getLLY");
            this.getVisibleWidth = findNoArgMethod(owner, "getVisibleWidth");
            this.getVisibleHeight = findNoArgMethod(owner, "getVisibleHeight");
            this.valid = (getLLX != null && getLLY != null && getVisibleWidth != null && getVisibleHeight != null);
        }
    }

    private static final class ShipAccess {
        final Method isDoNotRender;
        final Method hasDoNotRenderKey;
        final Method getCollisionRadius;

        ShipAccess(Class<?> owner) {
            this.isDoNotRender = findNoArgMethod(owner, "isDoNotRender");
            this.hasDoNotRenderKey = findNoArgMethod(owner, "hasDoNotRenderKey");
            this.getCollisionRadius = findNoArgMethod(owner, "getCollisionRadius");
        }
    }
}
