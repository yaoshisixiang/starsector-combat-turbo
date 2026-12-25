package io.combatturbo.agent.probe;

import io.combatturbo.agent.TurboRuntime;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * Strictly read-only, lock-free/low-allocation runtime for the 4-in-1 Next-Gen diagnostic probe.
 *
 * <p>Constant-pool invariant (enforced by Wave3DistAudit): NEVER reference com/fs/, org/lwjgl/,
 * org/objectweb/asm/, or fixture/ symbolically from this class. All game/mod access uses cached
 * reflection resolved lazily per actual Class object.
 */
public final class NextGenProbeRuntime {
    public static final int P2_METHOD_COUNT = 54;
    public static final int P2_LOS_ID = 7;
    public static final int P4_SHADER_COUNT = 6;
    public static final String MARKER = "=== NEXTGEN_PROBE_SUMMARY ===";

    private static final int ERROR_LIMIT = 16;
    private static final int MAX_RANGE_WEAPONS_PER_FRAME = 64;
    private static final int RANGE_SAMPLE_RING_CAP = 4096;
    private static final int CLASS_TABLE_CAP = 64;
    private static final int LOS_MAX_DISTINCT = 1 << 18;
    private static final int LOS_MAX_SLOTS = 1 << 19;
    private static final int LOS_OBJ_MAX_SLOTS = 1 << 16;
    private static final int MAX_CONTRAIL_TRAILS = 4096;
    private static final int MAX_CONTRAIL_POINTS = 512;
    private static final int SHIP_VIS_MAX_SLOTS = 8192;
    private static final int WEAPON_HIST_LEN = 66; // 0..64 exact, 65 = 65+

    private static final String[] SHADER_NAMES = {
        "LightShader.drawLights",
        "LightShader.drawNormalMaps",
        "LightShader.drawSurfaceMaps",
        "ShaderLib.renderForeground",
        "ShaderLib.getWeaponTexture",
        "TextureData.getTextureDataWithAutoGen"
    };

    private static final String[] VANILLA_RANGE_LISTENERS = {
        "com.fs.starfarer.api.impl.hullmods.BallisticRangefinder$RangefinderRangeModifier",
        "com.fs.starfarer.api.impl.hullmods.EnergyBoltCoherer$EnergyBoltCohererRangeModifier",
        "com.fs.starfarer.api.impl.hullmods.HighScatterAmp$HighScatterAmpRangeMod",
        "com.fs.starfarer.api.impl.combat.threat.FragmentVolleySystemScript"
    };

    private static final String[] WAVE4_RANGE_WHITELIST = {
        "com.fs.starfarer.api.impl.hullmods.BallisticRangefinder$RangefinderRangeModifier",
        "com.fs.starfarer.api.impl.hullmods.EnergyBoltCoherer$EnergyBoltCohererRangeModifier",
        "com.fs.starfarer.api.impl.hullmods.HighScatterAmp$HighScatterAmpRangeMod"
    };

    private static final String[] STOCK_AI_CLASSES = {
        "com.fs.starfarer.combat.ai.BasicShipAI",
        "com.fs.starfarer.combat.ai.FighterAI",
        "com.fs.starfarer.combat.ai.system.drones.DroneAI"
    };

    // Runtime configuration
    private static volatile int sampleEvery = normalizeSampleEvery(Integer.getInteger("combatturbo.probe.nextgen.sampleEvery", 16));
    private static volatile int sampleMask = sampleEvery - 1;
    private static volatile boolean rangeTimeEnabled = parseBoolProp("combatturbo.probe.nextgen.rangeTime", false);
    private static volatile String outPath = System.getProperty("combatturbo.probe.nextgen.out", "");
    private static volatile long maxFrames = Math.max(1L, Long.getLong("combatturbo.probe.nextgen.maxFrames", 1500L));

    // Lifecycle / fault isolation
    private static final AtomicBoolean hookRegistered = new AtomicBoolean(false);
    private static final AtomicBoolean maxFramesFlushed = new AtomicBoolean(false);
    private static volatile long lastFlushedFrame = -1L;
    private static volatile boolean lastFlushedTripped = false;
    private static final AtomicInteger errorCount = new AtomicInteger(0);
    private static volatile boolean tripped = false;
    private static volatile String lastError = "";
    private static volatile boolean rc10Detected = false;
    private static volatile boolean p2MultiThreadSeen = false;
    private static volatile long activeThreadId = -1L;

    // Frame anchor (Probe 2 CombatEngine.advance)
    private static final AtomicLong frameIdGen = new AtomicLong(0L);
    private static volatile long frameId = 0L;

    // ======================== Probe 1 State ========================
    private static final LongAdder p1TotalFrames = new LongAdder();
    private static final LongAdder p1SampledFrames = new LongAdder();
    private static final LongAdder p1TotalShipsSum = new LongAdder();
    private static final LongAdder p1SubclassShipsSum = new LongAdder();
    private static final LongAdder p1ForeignLmShipsSum = new LongAdder();
    private static final LongAdder p1NonVanillaRangeShipsSum = new LongAdder();
    private static final AtomicLong p1NonVanillaRangeShipsPeak = new AtomicLong(0L);
    private static final LongAdder p1NonVanillaRangeWeaponsSum = new LongAdder();
    private static final AtomicLong p1NonVanillaRangeWeaponsPeak = new AtomicLong(0L);
    private static final LongAdder p1NonWave4RangeShipsSum = new LongAdder();
    private static final AtomicLong p1NonWave4RangeShipsPeak = new AtomicLong(0L);
    private static final LongAdder p1NonWave4RangeWeaponsSum = new LongAdder();
    private static final AtomicLong p1NonWave4RangeWeaponsPeak = new AtomicLong(0L);
    private static final LongAdder p1NonStockAiShipsSum = new LongAdder();
    private static final LongAdder p1NullAiShipsSum = new LongAdder();
    private static final LongAdder p1DroneNullAiShipsSum = new LongAdder();
    private static final LongAdder p1FlagsSampledShips = new LongAdder();
    private static final LongAdder p1FlagsEntriesSum = new LongAdder();
    private static final LongAdder p1FlagsEnumImplShips = new LongAdder();
    private static final LongAdder p1FlagsSnapNanosSum = new LongAdder();
    private static final AtomicLong p1FlagsSnapNanosMax = new AtomicLong(0L);
    private static final LongAdder p1NonVanillaScriptShipsSum = new LongAdder();
    private static final AtomicLong p1NonVanillaScriptShipsPeak = new AtomicLong(0L);
    private static final LongAdder p1RangeTimedWeapons = new LongAdder();
    private static final LongAdder p1RangeTimedNanosSum = new LongAdder();
    private static final AtomicLong p1RangeTimedNanosMax = new AtomicLong(0L);
    private static final long[] p1RangeRing = new long[RANGE_SAMPLE_RING_CAP];
    private static final AtomicInteger p1RangeRingIdx = new AtomicInteger(0);
    private static final AtomicInteger p1RangeRingCount = new AtomicInteger(0);
    private static final ThreadLocal<Boolean> p1RangeReentry = ThreadLocal.withInitial(() -> Boolean.FALSE);

    private static final ClassCountTable p1ListenerClasses = new ClassCountTable(CLASS_TABLE_CAP);
    private static final ClassCountTable p1AiClasses = new ClassCountTable(CLASS_TABLE_CAP);
    private static final ClassCountTable p1ScriptClasses = new ClassCountTable(CLASS_TABLE_CAP);

    // ======================== Probe 2 State ========================
    private static final String[] p2MethodLabels = new String[P2_METHOD_COUNT];
    private static final ConcurrentLinkedQueue<P2Tl> p2AllTls = new ConcurrentLinkedQueue<>();
    private static final ThreadLocal<P2Tl> p2Tl = ThreadLocal.withInitial(() -> {
        P2Tl s = new P2Tl();
        p2AllTls.add(s);
        return s;
    });
    private static final LongAdder p2HulkRebuilds = new LongAdder();
    private static final LongAdder p2HulkScanCount = new LongAdder();
    private static final LongAdder p2HulkScanLenSum = new LongAdder();
    private static final AtomicLong p2HulkScanLenMax = new AtomicLong(0L);

    private static final ConcurrentLinkedQueue<LosTl> p2LosAllTls = new ConcurrentLinkedQueue<>();
    private static final ThreadLocal<LosTl> p2LosTl = ThreadLocal.withInitial(() -> {
        LosTl s = new LosTl();
        p2LosAllTls.add(s);
        return s;
    });

    // ======================== Probe 3 State ========================
    private static final ConcurrentLinkedQueue<P3Tl> p3AllTls = new ConcurrentLinkedQueue<>();
    private static final ThreadLocal<P3Tl> p3Tl = ThreadLocal.withInitial(() -> {
        P3Tl s = new P3Tl();
        p3AllTls.add(s);
        return s;
    });
    private static final LongAdder p3AdvanceFrames = new LongAdder();
    private static final LongAdder p3SampledShipFrames = new LongAdder();
    private static final LongAdder p3AliveShipsSum = new LongAdder();
    private static final LongAdder p3ActiveWeaponsSum = new LongAdder();
    private static final AtomicLong p3WeaponsPerShipPeak = new AtomicLong(0L);
    private static final LongAdder[] p3WeaponHist = newAdderArray(WEAPON_HIST_LEN);

    // ======================== Probe 4 State ========================
    private static final ConcurrentLinkedQueue<P4Tl> p4AllTls = new ConcurrentLinkedQueue<>();
    private static final ThreadLocal<P4Tl> p4Tl = ThreadLocal.withInitial(() -> {
        P4Tl s = new P4Tl();
        p4AllTls.add(s);
        return s;
    });
    private static final LongAdder p4ContrailFrames = new LongAdder();
    private static final LongAdder p4ContrailSampledFrames = new LongAdder();
    private static final LongAdder p4ContrailTrailsSum = new LongAdder();
    private static final LongAdder p4ContrailTestedTrails = new LongAdder();
    private static final LongAdder p4ContrailOffscreenTrails = new LongAdder();
    private static final LongAdder p4ContrailVerticesSum = new LongAdder();
    private static final LongAdder p4ContrailCappedFrames = new LongAdder();

    private static final LongAdder p4ShipCulledAll = new LongAdder();
    private static final LongAdder p4ShipVisibleAll = new LongAdder();
    private static final LongAdder p4ShipCulledFf = new LongAdder();
    private static final LongAdder p4ShipVisibleFf = new LongAdder();
    private static final LongAdder p4ShipEnteredFf = new LongAdder();
    private static final LongAdder p4ShipExitedFf = new LongAdder();
    private static volatile Object ffLayerRef = null;
    private static final ShipVisTracker p4ShipVis = new ShipVisTracker();

    // Reflection caches
    private static final ClassValue<ReflectionCache> GAME_CACHE = new ClassValue<>() {
        @Override
        protected ReflectionCache computeValue(Class<?> type) {
            return ReflectionCache.resolve(type);
        }
    };
    private static final ClassValue<Field> AI_FLAGS_FIELD = new ClassValue<>() {
        @Override
        protected Field computeValue(Class<?> type) {
            return findFieldUp(type, "aiFlags");
        }
    };
    private static final ClassValue<Field> AI_SYSTEM_FIELD = new ClassValue<>() {
        @Override
        protected Field computeValue(Class<?> type) {
            return findFieldUp(type, "systemAI");
        }
    };
    private static final ClassValue<Field> WRAPPER_SCRIPT_FIELD = new ClassValue<>() {
        @Override
        protected Field computeValue(Class<?> type) {
            return findFieldUp(type, "\u00f5\u00f5O000");
        }
    };
    private static final ClassValue<Method> WEAPON_GET_RANGE = new ClassValue<>() {
        @Override
        protected Method computeValue(Class<?> type) {
            return findNoArgMethod(type, "getRange");
        }
    };
    private static final ClassValue<Method> SYSTEM_GET_SPEC = new ClassValue<>() {
        @Override
        protected Method computeValue(Class<?> type) {
            return findNoArgMethod(type, "getSpecAPI");
        }
    };
    private static final ClassValue<Method> SPEC_GET_AI_SCRIPT_NAME = new ClassValue<>() {
        @Override
        protected Method computeValue(Class<?> type) {
            return findNoArgMethod(type, "getAIScriptClassName");
        }
    };
    private static final ClassValue<Field> CONTRAIL_MAP_FIELD = new ClassValue<>() {
        @Override
        protected Field computeValue(Class<?> type) {
            return findFieldUp(type, "\u00d200000");
        }
    };
    private static final ClassValue<ContrailTrailCache> TRAIL_CACHE = new ClassValue<>() {
        @Override
        protected ContrailTrailCache computeValue(Class<?> type) {
            return ContrailTrailCache.resolve(type);
        }
    };
    private static final ClassValue<ContrailPointCache> POINT_CACHE = new ClassValue<>() {
        @Override
        protected ContrailPointCache computeValue(Class<?> type) {
            return ContrailPointCache.resolve(type);
        }
    };
    private static final ClassValue<Vector2fFields> VEC_FIELDS = new ClassValue<>() {
        @Override
        protected Vector2fFields computeValue(Class<?> type) {
            return Vector2fFields.resolve(type);
        }
    };
    private static final ClassValue<ViewportAccess> VIEWPORT_ACCESS = new ClassValue<>() {
        @Override
        protected ViewportAccess computeValue(Class<?> type) {
            return ViewportAccess.resolve(type);
        }
    };
    private static final ClassValue<Field> FLAGS_MAP_FIELD = new ClassValue<>() {
        @Override
        protected Field computeValue(Class<?> type) {
            return findFieldUp(type, "flags");
        }
    };
    private static final ClassValue<Field> ENUM_FLAG_COUNT_FIELD = new ClassValue<>() {
        @Override
        protected Field computeValue(Class<?> type) {
            if ("io.combatturbo.agent.ai.EnumFlagSlots".equals(type.getName())) {
                return findFieldUp(type, "activeCount");
            }
            return null;
        }
    };
    private static final ClassValue<Method> ENGINE_GET_VIEWPORT = new ClassValue<>() {
        @Override
        protected Method computeValue(Class<?> type) {
            return findNoArgMethod(type, "getViewport");
        }
    };
    private static volatile Method combatEngineGetInstance;
    private static volatile boolean combatEngineLookupDone;
    private static volatile Class<?> cachedContrailEngineClass;

    private NextGenProbeRuntime() {}

    private static boolean parseBoolProp(String key, boolean def) {
        String v = System.getProperty(key);
        if (v == null || v.isBlank()) return def;
        return Boolean.parseBoolean(v.trim());
    }

    private static int normalizeSampleEvery(int raw) {
        if (raw <= 1) return 1;
        int p = 1;
        while (p < raw && p < (1 << 20)) p <<= 1;
        return p;
    }

    private static LongAdder[] newAdderArray(int len) {
        LongAdder[] a = new LongAdder[len];
        for (int i = 0; i < len; i++) a[i] = new LongAdder();
        return a;
    }

    private static void ensureHook() {
        if (hookRegistered.compareAndSet(false, true)) {
            try {
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    try {
                        if (hasAnyData()) flushReport();
                    } catch (Throwable ignored) {}
                }, "combatturbo-nextgen-probe-flush"));
            } catch (Throwable ignored) {}
        }
    }

    private static void recordError(Throwable t) {
        int n = errorCount.incrementAndGet();
        lastError = t == null ? "null" : t.getClass().getSimpleName() + ": " + String.valueOf(t.getMessage());
        if (n >= ERROR_LIMIT) tripped = true;
    }

    private static boolean isSampleFrame(long frameSeq, int phaseBase) {
        int mask = sampleMask;
        if (mask <= 0) return true;
        int phase = phaseBase & mask;
        return ((frameSeq - 1L) & mask) == phase;
    }

    private static void updateMax(AtomicLong max, long val) {
        long cur;
        while (val > (cur = max.get())) {
            if (max.compareAndSet(cur, val)) return;
        }
    }

    private static boolean hasAnyData() {
        if (frameId > 0 || p1TotalFrames.sum() > 0 || p3AdvanceFrames.sum() > 0 || p4ContrailFrames.sum() > 0 || p4ShipCulledAll.sum() > 0 || p4ShipVisibleAll.sum() > 0) {
            return true;
        }
        for (P2Tl tl : p2AllTls) {
            for (long c : tl.calls) if (c > 0) return true;
        }
        for (P4Tl tl : p4AllTls) {
            for (long c : tl.calls) if (c > 0) return true;
        }
        return false;
    }

    /** Called by NextGenProbePatch at transform time to record exact RC8/RC10 method labels. */
    public static void registerP2Method(int id, int idx, String name, String desc) {
        if (id >= 0 && id < P2_METHOD_COUNT) {
            p2MethodLabels[id] = "idx" + idx + ":" + name + desc;
        }
    }

    private static void recordP2Thread() {
        long tid = Thread.currentThread().getId();
        long prev = activeThreadId;
        if (prev < 0L) activeThreadId = tid;
        else if (prev != tid) p2MultiThreadSeen = true;
    }

    // ======================== Frame Boundary (Probe 2) ========================
    public static void onFrame() {
        if (tripped) return;
        try {
            ensureHook();
            long f = frameIdGen.incrementAndGet();
            frameId = f;
            recordP2Thread();
            if (f >= maxFrames && maxFramesFlushed.compareAndSet(false, true)) {
                flushReport();
            }
        } catch (Throwable t) {
            recordError(t);
        }
    }

    public static void onCombatEnd() {
        try {
            if (hasAnyData() || tripped) flushReport();
            clearTransientObjectRefs();
        } catch (Throwable t) {
            recordError(t);
        }
    }

    private static void clearTransientObjectRefs() {
        for (LosTl tl : p2LosAllTls) {
            tl.clearRefs();
        }
        p4ShipVis.clear();
    }

    // ======================== Probe 1: Wave-Front ========================
    public static void onWaveFront(Object engine, List<?> entities) {
        if (tripped || entities == null) return;
        try {
            ensureHook();
            p1TotalFrames.increment();
            long f = p1TotalFrames.sum();
            if (!isSampleFrame(f, 4)) return;
            p1SampledFrames.increment();
            if (entities.isEmpty()) return;

            ReflectionCache rc = null;
            for (int i = 0, n = entities.size(); i < n; i++) {
                Object e = entities.get(i);
                if (e != null && e.getClass().getName().equals("com.fs.starfarer.combat.entities.Ship")) {
                    rc = GAME_CACHE.get(e.getClass());
                    break;
                }
            }
            if (rc == null || !rc.ready) return;
            rc10Detected = rc.rc10;

            long ships = 0, subclassShips = 0, foreignLm = 0;
            long nonVanShips = 0, nonVanWeapons = 0;
            long nonW4Ships = 0, nonW4Weapons = 0;
            long nonStockAi = 0, nullAi = 0, droneNullAi = 0;
            long flagsShips = 0, flagsEntries = 0, flagsEnum = 0, flagsNanos = 0;
            long nonVanScripts = 0;
            int rangeTested = 0;
            boolean doRangeTime = rangeTimeEnabled && !Boolean.TRUE.equals(p1RangeReentry.get());

            for (int i = 0, n = entities.size(); i < n; i++) {
                Object e = entities.get(i);
                if (e == null) continue;
                Class<?> ec = e.getClass();
                if (ec != rc.shipClass) {
                    if (rc.shipClass.isAssignableFrom(ec)) subclassShips++;
                    continue;
                }
                ships++;

                // 1. Weapon count via direct fields Ship.groups -> WeaponGroup.weapons (zero allocation)
                int shipWeapons = 0;
                List<?> groups = readListField(rc.shipGroups, e);
                if (groups != null) {
                    for (int g = 0, gn = groups.size(); g < gn; g++) {
                        Object grp = groups.get(g);
                        if (grp == null) continue;
                        List<?> wList = readListField(rc.groupWeapons, grp);
                        if (wList != null) shipWeapons += wList.size();
                    }
                }

                // 2. Strictly read-only listener inspection via Ship.listenerManager -> repo -> lists.get(iface)
                boolean hasNonVanRange = false;
                boolean hasNonW4Range = false;
                Object lm = readObjField(rc.shipListenerManager, e);
                if (lm != null) {
                    if (lm.getClass() != rc.lmClass) {
                        foreignLm++;
                    } else {
                        Object repo = readObjField(rc.lmRepo, lm);
                        if (repo != null && repo.getClass() == rc.repoClass) {
                            Map<?, ?> lists = readMapField(rc.repoLists, repo);
                            if (lists != null) {
                                int[] flags = inspectRangeList(lists.get(rc.weaponRangeIface));
                                int[] bflags = inspectRangeList(lists.get(rc.weaponBaseRangeIface));
                                hasNonVanRange = (flags[0] | bflags[0]) != 0;
                                hasNonW4Range = (flags[1] | bflags[1]) != 0;
                            }
                        }
                    }
                }
                if (hasNonVanRange) {
                    nonVanShips++;
                    nonVanWeapons += shipWeapons;
                    if (doRangeTime && rangeTested < MAX_RANGE_WEAPONS_PER_FRAME && groups != null) {
                        rangeTested = timeShipWeapons(groups, rc, rangeTested);
                    }
                }
                if (hasNonW4Range) {
                    nonW4Ships++;
                    nonW4Weapons += shipWeapons;
                }

                // 3. AI & ShipwideAIFlags read-only snapshot (NEVER call Ship.getAIFlags()!)
                boolean isDrone = readBoolField(rc.shipIsDrone, e);
                Object ai = readObjField(rc.entityAi, e);
                if (ai == null) {
                    nullAi++;
                    if (isDrone) droneNullAi++;
                } else {
                    Class<?> aic = ai.getClass();
                    if (isStockAiClass(aic)) {
                        Field afField = AI_FLAGS_FIELD.get(aic);
                        if (afField != null) {
                            long t0 = System.nanoTime();
                            Object aiFlags = readObjField(afField, ai);
                            if (aiFlags != null) {
                                Field mapField = FLAGS_MAP_FIELD.get(aiFlags.getClass());
                                Object mapObj = mapField != null ? readObjField(mapField, aiFlags) : null;
                                if (mapObj != null) {
                                    Field enumCount = ENUM_FLAG_COUNT_FIELD.get(mapObj.getClass());
                                    if (enumCount != null) {
                                        flagsEntries += readIntField(enumCount, mapObj);
                                        flagsEnum++;
                                    } else if (mapObj instanceof Map<?, ?> m) {
                                        flagsEntries += m.size();
                                    }
                                }
                                long dt = System.nanoTime() - t0;
                                if (dt >= 0) {
                                    flagsNanos += dt;
                                    updateMax(p1FlagsSnapNanosMax, dt);
                                }
                                flagsShips++;
                            }
                        }
                        // Also inspect wrapped systemAI script instance class
                        Field sysAiField = AI_SYSTEM_FIELD.get(aic);
                        Object sysAi = sysAiField != null ? readObjField(sysAiField, ai) : null;
                        if (sysAi != null && sysAi.getClass() == rc.systemAiWrapperClass) {
                            Field sf = WRAPPER_SCRIPT_FIELD.get(sysAi.getClass());
                            Object scriptObj = sf != null ? readObjField(sf, sysAi) : null;
                            if (scriptObj != null) {
                                String sn = scriptObj.getClass().getName();
                                if (!sn.startsWith("com.fs.starfarer.")) {
                                    p1ScriptClasses.record(scriptObj.getClass());
                                }
                            }
                        }
                    } else {
                        nonStockAi++;
                        p1AiClasses.record(aic);
                    }
                }

                // 4. ShipSystemAIScript class name via getSpecAPI().getAIScriptClassName() (NEVER getAIScript()!)
                Object sys = readObjField(rc.shipSystem, e);
                if (sys != null) {
                    Method getSpec = SYSTEM_GET_SPEC.get(sys.getClass());
                    if (getSpec != null) {
                        Object spec = getSpec.invoke(sys);
                        if (spec != null) {
                            Method getName = SPEC_GET_AI_SCRIPT_NAME.get(spec.getClass());
                            if (getName != null) {
                                Object sname = getName.invoke(spec);
                                if (sname instanceof String s && !s.isEmpty() && !s.startsWith("com.fs.starfarer.")) {
                                    nonVanScripts++;
                                    p1ScriptClasses.recordName(s);
                                }
                            }
                        }
                    }
                }
            }

            p1TotalShipsSum.add(ships);
            p1SubclassShipsSum.add(subclassShips);
            p1ForeignLmShipsSum.add(foreignLm);
            p1NonVanillaRangeShipsSum.add(nonVanShips);
            updateMax(p1NonVanillaRangeShipsPeak, nonVanShips);
            p1NonVanillaRangeWeaponsSum.add(nonVanWeapons);
            updateMax(p1NonVanillaRangeWeaponsPeak, nonVanWeapons);
            p1NonWave4RangeShipsSum.add(nonW4Ships);
            updateMax(p1NonWave4RangeShipsPeak, nonW4Ships);
            p1NonWave4RangeWeaponsSum.add(nonW4Weapons);
            updateMax(p1NonWave4RangeWeaponsPeak, nonW4Weapons);
            p1NonStockAiShipsSum.add(nonStockAi);
            p1NullAiShipsSum.add(nullAi);
            p1DroneNullAiShipsSum.add(droneNullAi);
            p1FlagsSampledShips.add(flagsShips);
            p1FlagsEntriesSum.add(flagsEntries);
            p1FlagsEnumImplShips.add(flagsEnum);
            p1FlagsSnapNanosSum.add(flagsNanos);
            p1NonVanillaScriptShipsSum.add(nonVanScripts);
            updateMax(p1NonVanillaScriptShipsPeak, nonVanScripts);
        } catch (Throwable t) {
            recordError(t);
        }
    }

    private static int[] inspectRangeList(Object listObj) {
        int nonVan = 0, nonW4 = 0;
        if (!(listObj instanceof List<?> list) || list.isEmpty()) return new int[]{0, 0};
        for (int i = 0, n = list.size(); i < n; i++) {
            Object l = list.get(i);
            if (l == null) continue;
            Class<?> lc = l.getClass();
            String cn = lc.getName();
            if (!isIn(cn, WAVE4_RANGE_WHITELIST)) {
                nonW4 = 1;
            }
            if (!isIn(cn, VANILLA_RANGE_LISTENERS)) {
                nonVan = 1;
                p1ListenerClasses.record(lc);
            }
        }
        return new int[]{nonVan, nonW4};
    }

    private static int timeShipWeapons(List<?> groups, ReflectionCache rc, int tested) {
        p1RangeReentry.set(Boolean.TRUE);
        try {
            for (int g = 0, gn = groups.size(); g < gn && tested < MAX_RANGE_WEAPONS_PER_FRAME; g++) {
                Object grp = groups.get(g);
                if (grp == null) continue;
                List<?> wList = readListField(rc.groupWeapons, grp);
                if (wList == null) continue;
                for (int w = 0, wn = wList.size(); w < wn && tested < MAX_RANGE_WEAPONS_PER_FRAME; w++) {
                    Object weapon = wList.get(w);
                    if (weapon == null) continue;
                    Method m = WEAPON_GET_RANGE.get(weapon.getClass());
                    if (m == null) continue;
                    long t0 = System.nanoTime();
                    try {
                        m.invoke(weapon);
                    } catch (Throwable t) {
                        recordError(t);
                        return tested;
                    }
                    long dt = System.nanoTime() - t0;
                    if (dt >= 0) {
                        p1RangeTimedWeapons.increment();
                        p1RangeTimedNanosSum.add(dt);
                        updateMax(p1RangeTimedNanosMax, dt);
                        int idx = Math.floorMod(p1RangeRingIdx.getAndIncrement(), RANGE_SAMPLE_RING_CAP);
                        p1RangeRing[idx] = dt;
                        int cnt = p1RangeRingCount.get();
                        if (cnt < RANGE_SAMPLE_RING_CAP) p1RangeRingCount.compareAndSet(cnt, cnt + 1);
                    }
                    tested++;
                }
            }
        } finally {
            p1RangeReentry.set(Boolean.FALSE);
        }
        return tested;
    }

    private static boolean isStockAiClass(Class<?> c) {
        String n = c.getName();
        return isIn(n, STOCK_AI_CLASSES);
    }

    private static boolean isIn(String s, String[] arr) {
        for (String a : arr) if (a.equals(s)) return true;
        return false;
    }

    // ======================== Probe 2: OO0O/N + Hulk LOS ========================
    public static long p2Enter(int methodId) {
        if (tripped || methodId < 0 || methodId >= P2_METHOD_COUNT) return 0L;
        try {
            recordP2Thread();
            P2Tl tl = p2Tl.get();
            long seq = tl.calls[methodId]++;
            if ((seq & 15L) == 0L) {
                return System.nanoTime();
            }
            return 0L;
        } catch (Throwable t) {
            recordError(t);
            return 0L;
        }
    }

    public static void p2Exit(int methodId, long startNanos) {
        if (tripped || startNanos == 0L || methodId < 0 || methodId >= P2_METHOD_COUNT) return;
        try {
            long dt = System.nanoTime() - startNanos;
            if (dt >= 0L) {
                P2Tl tl = p2Tl.get();
                tl.timedCalls[methodId]++;
                tl.sampledNanos[methodId] += dt;
            }
        } catch (Throwable t) {
            recordError(t);
        }
    }

    public static void p2HulkRebuild() {
        if (tripped) return;
        try {
            p2HulkRebuilds.increment();
        } catch (Throwable t) {
            recordError(t);
        }
    }

    public static void p2HulkListObserved(List<?> list) {
        if (tripped || list == null) return;
        try {
            long len = list.size();
            p2HulkScanCount.increment();
            p2HulkScanLenSum.add(len);
            updateMax(p2HulkScanLenMax, len);
        } catch (Throwable t) {
            recordError(t);
        }
    }

    public static void p2LosPair(Object shipA, Object shipB, boolean flag) {
        if (tripped) return;
        try {
            ensureHook();
            recordP2Thread();
            LosTl tl = p2LosTl.get();
            long f = frameId;
            if (tl.epochFrame != f) {
                tl.resetForFrame(f);
            }
            tl.totalPairs++;
            int idA = tl.objIds.getOrAssign(shipA);
            int idB = tl.objIds.getOrAssign(shipB);
            if (idA < 0 || idB < 0) {
                tl.directedOverflow++;
                tl.unorderedOverflow++;
                return;
            }
            long fBit = flag ? 1L : 0L;
            long dirKey = (((long) idA) << 21) | (((long) idB) << 1) | fBit;
            int minId = Math.min(idA, idB);
            int maxId = Math.max(idA, idB);
            long unordKey = (((long) minId) << 21) | (((long) maxId) << 1) | fBit;

            int dRes = tl.directed.add(dirKey);
            if (dRes == 1) tl.directedDistinct++;
            else if (dRes == 0) tl.directedDupes++;
            else tl.directedOverflow++;

            int uRes = tl.unordered.add(unordKey);
            if (uRes == 1) tl.unorderedDistinct++;
            else if (uRes == 0) tl.unorderedDupes++;
            else tl.unorderedOverflow++;
        } catch (Throwable t) {
            recordError(t);
        }
    }

    // ======================== Probe 3: Weapon Range Early-Exit + ThreatMemo ========================
    public static void p3PairEnter() {
        if (tripped) return;
        try {
            P3Tl tl = p3Tl.get();
            tl.inPair = true;
            tl.hasWeapon = false;
            tl.hasNaN = false;
            tl.maxVar26 = Float.NEGATIVE_INFINITY;
        } catch (Throwable t) {
            recordError(t);
        }
    }

    public static void p3Weapon(float dist, float range, float rSum) {
        if (tripped) return;
        try {
            P3Tl tl = p3Tl.get();
            tl.weaponTotal++;
            if (Float.isNaN(range) || Float.isNaN(dist) || Float.isNaN(rSum)) {
                tl.hasNaN = true;
                tl.hasWeapon = true;
                return;
            }
            if (dist > range + rSum) {
                tl.weaponSkippable++;
            }
            if (!tl.hasWeapon || range > tl.maxVar26) {
                tl.maxVar26 = range;
                tl.hasWeapon = true;
            }
        } catch (Throwable t) {
            recordError(t);
        }
    }

    public static void p3PairEnd(float dist, float rSum) {
        if (tripped) return;
        try {
            P3Tl tl = p3Tl.get();
            if (!tl.inPair) return;
            tl.inPair = false;
            tl.pairTotal++;
            if (tl.hasNaN) {
                tl.pairNaN++;
                return;
            }
            if (!tl.hasWeapon) {
                tl.pairZeroWeapon++;
                tl.pairSkippable++;
                return;
            }
            if (Float.isFinite(dist) && Float.isFinite(rSum) && Float.isFinite(tl.maxVar26) && dist > tl.maxVar26 + rSum) {
                tl.pairSkippable++;
            }
        } catch (Throwable t) {
            recordError(t);
        }
    }

    public static void p3FrameShips(List<?> ships) {
        if (tripped || ships == null) return;
        try {
            ensureHook();
            p3AdvanceFrames.increment();
            long f = p3AdvanceFrames.sum();
            if (!isSampleFrame(f, 8)) return;
            p3SampledShipFrames.increment();
            if (ships.isEmpty()) return;

            ReflectionCache rc = null;
            for (int i = 0, n = ships.size(); i < n; i++) {
                Object e = ships.get(i);
                if (e != null && e.getClass().getName().equals("com.fs.starfarer.combat.entities.Ship")) {
                    rc = GAME_CACHE.get(e.getClass());
                    break;
                }
            }
            if (rc == null || !rc.ready) return;

            long alive = 0, totalW = 0;
            for (int i = 0, n = ships.size(); i < n; i++) {
                Object s = ships.get(i);
                if (s == null || s.getClass() != rc.shipClass) continue;
                if (rc.shipIsHulk != null) {
                    Object res = rc.shipIsHulk.invoke(s);
                    if (Boolean.TRUE.equals(res)) continue;
                }
                alive++;
                int sw = 0;
                List<?> groups = readListField(rc.shipGroups, s);
                if (groups != null) {
                    for (int g = 0, gn = groups.size(); g < gn; g++) {
                        Object grp = groups.get(g);
                        if (grp == null) continue;
                        List<?> wList = readListField(rc.groupWeapons, grp);
                        if (wList != null) sw += wList.size();
                    }
                }
                totalW += sw;
                int bucket = sw >= 65 ? 65 : Math.max(0, sw);
                p3WeaponHist[bucket].increment();
                updateMax(p3WeaponsPerShipPeak, sw);
            }
            p3AliveShipsSum.add(alive);
            p3ActiveWeaponsSum.add(totalW);
        } catch (Throwable t) {
            recordError(t);
        }
    }

    // Lease codes returned by io.combatturbo.agent.ai.ThreatMemo.begin(). Kept local so the
    // probe class gains no symbolic dependency on the AI package. Code 2 is a busy-key or
    // dirty/foreign-key fallback, NOT a skipLookup bypass; only code 3 skipped the lookup table.
    private static final int MEMO_LEASE_HIT = 0;
    private static final int MEMO_LEASE_MISS = 1;
    private static final int MEMO_LEASE_FALLBACK = 2;
    private static final int MEMO_LEASE_SKIP_LOOKUP = 3;

    public static void p3MemoBegin(int lease) {
        if (tripped) return;
        try {
            P3Tl tl = p3Tl.get();
            if (lease == MEMO_LEASE_HIT) tl.memoHits++;
            else if (lease == MEMO_LEASE_MISS) tl.memoMisses++;
            else if (lease == MEMO_LEASE_SKIP_LOOKUP) tl.memoBypasses++;
            else tl.memoFallbacks++;
        } catch (Throwable t) {
            recordError(t);
        }
    }

    public static void p3ScratchObj(Object obj) {
        if (tripped) return;
        try {
            P3Tl tl = p3Tl.get();
            tl.scratchCalls++;
            if (obj != null && obj == tl.lastScratch) {
                tl.scratchReused++;
            }
            tl.lastScratch = obj;
        } catch (Throwable t) {
            recordError(t);
        }
    }

    public static void p3DetachObj(Object obj) {
        if (tripped) return;
        try {
            P3Tl tl = p3Tl.get();
            tl.detachCalls++;
            if (obj != null && obj != tl.lastScratch) {
                tl.detachAllocated++;
            }
        } catch (Throwable t) {
            recordError(t);
        }
    }

    // ======================== Probe 4: Rendering ========================
    public static long p4ShaderEnter(int shaderId) {
        if (tripped || shaderId < 0 || shaderId >= P4_SHADER_COUNT) return 0L;
        try {
            ensureHook();
            P4Tl tl = p4Tl.get();
            long seq = tl.calls[shaderId]++;
            if ((seq & 15L) == 0L) {
                return System.nanoTime();
            }
            return 0L;
        } catch (Throwable t) {
            recordError(t);
            return 0L;
        }
    }

    public static void p4ShaderExit(int shaderId, long startNanos) {
        if (tripped || startNanos == 0L || shaderId < 0 || shaderId >= P4_SHADER_COUNT) return;
        try {
            long dt = System.nanoTime() - startNanos;
            if (dt >= 0L) {
                P4Tl tl = p4Tl.get();
                tl.timedCalls[shaderId]++;
                tl.sampledNanos[shaderId] += dt;
            }
        } catch (Throwable t) {
            recordError(t);
        }
    }

    public static void p4ContrailFrame(Object contrailEngine) {
        if (tripped || contrailEngine == null) return;
        try {
            ensureHook();
            p4ContrailFrames.increment();
            long f = p4ContrailFrames.sum();
            if (!isSampleFrame(f, 12)) return;
            p4ContrailSampledFrames.increment();

            cachedContrailEngineClass = contrailEngine.getClass();
            Field mapField = CONTRAIL_MAP_FIELD.get(contrailEngine.getClass());
            if (mapField == null) return;
            Object mapObj = readObjField(mapField, contrailEngine);
            if (!(mapObj instanceof Map<?, ?> map)) return;
            p4ContrailTrailsSum.add(map.size());
            if (map.isEmpty()) return;

            ViewportRect vp = readCurrentViewport(contrailEngine.getClass().getClassLoader());
            boolean checkVp = vp != null && !vp.everythingNear;
            int trailsSeen = 0;
            long tested = 0, offscreen = 0, vertices = 0;

            for (Object trail : map.values()) {
                if (trail == null) continue;
                if (++trailsSeen > MAX_CONTRAIL_TRAILS) {
                    p4ContrailCappedFrames.increment();
                    break;
                }
                ContrailTrailCache tc = TRAIL_CACHE.get(trail.getClass());
                if (tc.points == null) continue;
                List<?> pts = readListField(tc.points, trail);
                if (pts == null) continue;
                int sz = pts.size();
                vertices += sz;
                if (sz <= 1 || !checkVp) continue;

                float minX = Float.POSITIVE_INFINITY, maxX = Float.NEGATIVE_INFINITY;
                float minY = Float.POSITIVE_INFINITY, maxY = Float.NEGATIVE_INFINITY;
                boolean hasValid = false;
                boolean hasNaN = false;
                Object lastPt = null;
                int pCount = 0;
                for (Object pt : pts) {
                    if (pt == null) continue;
                    if (++pCount > MAX_CONTRAIL_POINTS) break;
                    lastPt = pt;
                    ContrailPointCache pc = POINT_CACHE.get(pt.getClass());
                    if (pc.pos == null || pc.dir == null || pc.width == null) {
                        hasNaN = true;
                        break;
                    }
                    Object pos = readObjField(pc.pos, pt);
                    Object dir = readObjField(pc.dir, pt);
                    if (pos == null || dir == null) continue;
                    Vector2fFields pv = VEC_FIELDS.get(pos.getClass());
                    Vector2fFields dv = VEC_FIELDS.get(dir.getClass());
                    float px = readFloatField(pv.x, pos);
                    float py = readFloatField(pv.y, pos);
                    float dx = Math.abs(readFloatField(dv.x, dir));
                    float dy = Math.abs(readFloatField(dv.y, dir));
                    float hw = Math.abs(readFloatField(pc.width, pt)) * 0.5f;
                    if (!Float.isFinite(px) || !Float.isFinite(py) || !Float.isFinite(dx) || !Float.isFinite(dy) || !Float.isFinite(hw)) {
                        hasNaN = true;
                        break;
                    }
                    float ex = dx * hw;
                    float ey = dy * hw;
                    if (px - ex < minX) minX = px - ex;
                    if (px + ex > maxX) maxX = px + ex;
                    if (py - ey < minY) minY = py - ey;
                    if (py + ey > maxY) maxY = py + ey;
                    hasValid = true;
                }
                if (!hasNaN && hasValid && lastPt != null && tc.tailAnchor != null) {
                    Object trailAnchor = readObjField(tc.tailAnchor, trail);
                    if (trailAnchor != null) {
                        ContrailPointCache pc = POINT_CACHE.get(lastPt.getClass());
                        Object dir = pc.dir != null ? readObjField(pc.dir, lastPt) : null;
                        if (dir != null && pc.width != null) {
                            Vector2fFields av = VEC_FIELDS.get(trailAnchor.getClass());
                            Vector2fFields dv = VEC_FIELDS.get(dir.getClass());
                            float ax = readFloatField(av.x, trailAnchor);
                            float ay = readFloatField(av.y, trailAnchor);
                            float dx = Math.abs(readFloatField(dv.x, dir));
                            float dy = Math.abs(readFloatField(dv.y, dir));
                            float qw = Math.abs(readFloatField(pc.width, lastPt)) * 0.25f;
                            if (Float.isFinite(ax) && Float.isFinite(ay) && Float.isFinite(dx) && Float.isFinite(dy) && Float.isFinite(qw)) {
                                if (ax - dx * qw < minX) minX = ax - dx * qw;
                                if (ax + dx * qw > maxX) maxX = ax + dx * qw;
                                if (ay - dy * qw < minY) minY = ay - dy * qw;
                                if (ay + dy * qw > maxY) maxY = ay + dy * qw;
                            }
                        }
                    }
                }
                if (hasValid) {
                    tested++;
                    if (!hasNaN && (maxX < vp.minX || minX > vp.maxX || maxY < vp.minY || minY > vp.maxY)) {
                        offscreen++;
                    }
                }
            }
            p4ContrailTestedTrails.add(tested);
            p4ContrailOffscreenTrails.add(offscreen);
            p4ContrailVerticesSum.add(vertices);
        } catch (Throwable t) {
            recordError(t);
        }
    }

    public static void p4ShipCulled(Object ship, Object layer) {
        if (tripped) return;
        try {
            p4ShipCulledAll.increment();
            if (isFfLayer(layer)) {
                p4ShipCulledFf.increment();
                int trans = p4ShipVis.record(frameId, ship, false);
                if (trans == -1) p4ShipExitedFf.increment();
            }
        } catch (Throwable t) {
            recordError(t);
        }
    }

    public static void p4ShipVisible(Object ship, Object layer) {
        if (tripped) return;
        try {
            p4ShipVisibleAll.increment();
            if (isFfLayer(layer)) {
                p4ShipVisibleFf.increment();
                int trans = p4ShipVis.record(frameId, ship, true);
                if (trans == 1) p4ShipEnteredFf.increment();
            }
        } catch (Throwable t) {
            recordError(t);
        }
    }

    private static boolean isFfLayer(Object layer) {
        if (layer == null) return false;
        Object ref = ffLayerRef;
        if (ref != null) return layer == ref;
        if (layer instanceof Enum<?> en && "FF_INDICATORS_LAYER".equals(en.name())) {
            ffLayerRef = layer;
            return true;
        }
        return false;
    }

    private static ViewportRect readCurrentViewport(ClassLoader loader) {
        try {
            if (!combatEngineLookupDone) {
                combatEngineLookupDone = true;
                Class<?> ce = Class.forName("com.fs.starfarer.combat.CombatEngine", false, loader);
                combatEngineGetInstance = findNoArgMethod(ce, "getInstance");
            }
            Method gi = combatEngineGetInstance;
            if (gi == null) return null;
            Object engine = gi.invoke(null);
            if (engine == null) return null;
            Method gv = ENGINE_GET_VIEWPORT.get(engine.getClass());
            if (gv == null) return null;
            Object vp = gv.invoke(engine);
            if (vp == null) return null;
            ViewportAccess va = VIEWPORT_ACCESS.get(vp.getClass());
            if (!va.ready) return null;
            boolean all = Boolean.TRUE.equals(va.everythingNear.invoke(vp));
            if (all) return ViewportRect.ALL;
            float llx = ((Number) va.llx.invoke(vp)).floatValue();
            float lly = ((Number) va.lly.invoke(vp)).floatValue();
            float vw = ((Number) va.width.invoke(vp)).floatValue();
            float vh = ((Number) va.height.invoke(vp)).floatValue();
            if (!Float.isFinite(llx) || !Float.isFinite(lly) || !Float.isFinite(vw) || !Float.isFinite(vh)) {
                return ViewportRect.ALL;
            }
            return new ViewportRect(false, llx, llx + vw, lly, lly + vh);
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ======================== Reporting ========================
    public static synchronized void flushReport() {
        long curFrame = frameId;
        boolean curTripped = tripped;
        if (lastFlushedFrame == curFrame && lastFlushedTripped == curTripped) return;
        lastFlushedFrame = curFrame;
        lastFlushedTripped = curTripped;
        String text = buildSummaryText();
        String json = buildSummaryJson();
        System.out.println(text);
        try {
            TurboRuntime.logAlways(text);
        } catch (Throwable ignored) {}
        String target = outPath;
        if (target != null && !target.isBlank()) {
            try {
                Path p = Path.of(target).toAbsolutePath();
                Path parent = p.getParent();
                if (parent != null) Files.createDirectories(parent);
                String content = text + System.lineSeparator() + "=== JSON ===" + System.lineSeparator() + json + System.lineSeparator();
                Path tmp = p.resolveSibling(p.getFileName().toString() + ".tmp");
                Files.writeString(tmp, content, StandardCharsets.UTF_8);
                try {
                    Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } catch (AtomicMoveNotSupportedException e) {
                    Files.move(tmp, p, StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException | RuntimeException e) {
                try {
                    TurboRuntime.logAlways("NextGenProbe failed to write report to " + target + ": " + e);
                } catch (Throwable ignored) {}
            }
        }
    }

    public static String buildSummaryText() {
        Snapshot s = Snapshot.capture();
        StringBuilder sb = new StringBuilder(4096);
        sb.append(MARKER).append('\n');
        sb.append("profile=").append(s.profile)
          .append(" frames=").append(s.frames)
          .append(" sampleEvery=").append(s.sampleEvery)
          .append(" rangeTime=").append(rangeTimeEnabled)
          .append(" errors=").append(s.errors)
          .append(" tripped=").append(s.tripped)
          .append(" multiThreadP2=").append(s.multiThreadP2);
        if (!s.lastError.isEmpty()) sb.append(" lastError=").append(s.lastError);
        sb.append('\n');

        // Probe 1
        sb.append("[Probe1 WaveFront] totalFrames=").append(s.p1TotalFrames)
          .append(" sampledFrames=").append(s.p1SampledFrames)
          .append(" avgShips=").append(fmt(s.p1AvgShips))
          .append(" subclassShips=").append(s.p1SubclassShips)
          .append(" foreignLmShips=").append(s.p1ForeignLmShips).append('\n');
        sb.append("  nonVanillaRange: avgShips=").append(fmt(s.p1NonVanShipsAvg))
          .append(" peakShips=").append(s.p1NonVanShipsPeak)
          .append(" avgWeapons=").append(fmt(s.p1NonVanWeaponsAvg))
          .append(" peakWeapons=").append(s.p1NonVanWeaponsPeak).append('\n');
        sb.append("  nonWave4Whitelist: avgShips=").append(fmt(s.p1NonW4ShipsAvg))
          .append(" peakShips=").append(s.p1NonW4ShipsPeak)
          .append(" avgWeapons=").append(fmt(s.p1NonW4WeaponsAvg))
          .append(" peakWeapons=").append(s.p1NonW4WeaponsPeak).append('\n');
        sb.append("  rangeTime: timedWeapons=").append(s.p1RangeTimedWeapons)
          .append(" avgNs=").append(fmt(s.p1RangeAvgNs))
          .append(" p95Ns=").append(s.p1RangeP95Ns)
          .append(" maxNs=").append(s.p1RangeMaxNs)
          .append(" avgMsPerSampledFrame=").append(fmt(s.p1SampledFrames > 0 ? s.p1RangeNanosSum / 1e6 / s.p1SampledFrames : 0)).append('\n');
        sb.append("  ai: nonStockAvg=").append(fmt(s.p1NonStockAiAvg))
          .append(" nullAiAvg=").append(fmt(s.p1NullAiAvg))
          .append(" droneNullAiAvg=").append(fmt(s.p1DroneNullAiAvg))
          .append(" flagsAvgEntries=").append(fmt(s.p1FlagsAvgEntries))
          .append(" flagsEnumImplShips=").append(s.p1FlagsEnumImplShips)
          .append(" flagsAvgSnapNs=").append(fmt(s.p1FlagsAvgSnapNs))
          .append(" flagsMaxSnapNs=").append(s.p1FlagsMaxSnapNs).append('\n');
        sb.append("  scripts: nonVanillaAvg=").append(fmt(s.p1NonVanScriptShipsAvg))
          .append(" peak=").append(s.p1NonVanScriptShipsPeak).append('\n');
        appendTopClasses(sb, "  topRangeListeners", s.topListeners, p1ListenerClasses.overflow.sum());
        appendTopClasses(sb, "  topNonStockAI", s.topAi, p1AiClasses.overflow.sum());
        appendTopClasses(sb, "  topNonVanillaScripts", s.topScripts, p1ScriptClasses.overflow.sum());

        // Probe 2
        sb.append("[Probe2 OO0O/N & HulkLOS] totalScanCalls=").append(s.p2TotalCalls)
          .append(" totalTimedCalls=").append(s.p2TotalTimedCalls)
          .append(" rawSampledMs=").append(fmt(s.p2TotalSampledNanos / 1e6))
          .append(" estTotalMs=").append(fmt(s.p2TotalEstNanos / 1e6)).append('\n');
        sb.append("  hulkList: rebuilds=").append(s.p2HulkRebuilds)
          .append(" observedScans=").append(s.p2HulkScanCount)
          .append(" avgLen=").append(fmt(s.p2HulkAvgLen))
          .append(" peakLen=").append(s.p2HulkPeakLen).append('\n');
        sb.append("  losPairs: total=").append(s.p2LosTotal)
          .append(" directedDistinct=").append(s.p2LosDirDistinct)
          .append(" directedDupRate=").append(pct(s.p2LosDirDupRate))
          .append(" directedOverflow=").append(s.p2LosDirOverflow)
          .append(" unorderedDistinct=").append(s.p2LosUnordDistinct)
          .append(" unorderedDupRate=").append(pct(s.p2LosUnordDupRate))
          .append(" unorderedOverflow=").append(s.p2LosUnordOverflow).append('\n');
        sb.append("  top20MethodsByEstNanos:\n");
        for (int i = 0; i < Math.min(20, s.p2Top20.length); i++) {
            P2Row r = s.p2Top20[i];
            if (r.calls == 0 && r.sampledNanos == 0) continue;
            sb.append("    #").append(i + 1).append(" [id=").append(r.id).append("] ").append(r.label)
              .append(" calls=").append(r.calls)
              .append(" timed=").append(r.timedCalls)
              .append(" sampledMs=").append(fmt(r.sampledNanos / 1e6))
              .append(" estMs=").append(fmt(r.estTotalNanos / 1e6)).append('\n');
        }

        // Probe 3
        sb.append("[Probe3 WeaponSummary & ThreatMemo] pairTotal=").append(s.p3PairTotal)
          .append(" skippable=").append(s.p3PairSkippable)
          .append(" skipRate=").append(pct(s.p3PairSkipRate))
          .append(" zeroWeaponPairs=").append(s.p3PairZeroWeapon)
          .append(" nanPairs=").append(s.p3PairNaN)
          .append(" weaponTotal=").append(s.p3WeaponTotal)
          .append(" weaponSkippable=").append(s.p3WeaponSkippable)
          .append(" weaponSkipRate=").append(pct(s.p3WeaponSkipRate)).append('\n');
        sb.append("  aliveShips: advanceFrames=").append(s.p3AdvanceFrames)
          .append(" sampledFrames=").append(s.p3SampledShipFrames)
          .append(" avgAliveShips=").append(fmt(s.p3AvgAliveShips))
          .append(" avgActiveWeaponsTotal=").append(fmt(s.p3AvgActiveWeaponsTotal))
          .append(" avgWeaponsPerShip=").append(fmt(s.p3AvgWeaponsPerShip))
          .append(" peakWeaponsPerShip=").append(s.p3PeakWeaponsPerShip).append('\n');
        sb.append("  threatMemo: hits=").append(s.p3MemoHits)
          .append(" misses=").append(s.p3MemoMisses)
          .append(" bypasses=").append(s.p3MemoBypasses)
          .append(" fallbacks=").append(s.p3MemoFallbacks)
          .append(" scratchCalls=").append(s.p3ScratchCalls)
          .append(" scratchReused=").append(s.p3ScratchReused)
          .append(" detachCalls=").append(s.p3DetachCalls)
          .append(" detachAllocated=").append(s.p3DetachAllocated).append('\n');

        // Probe 4
        sb.append("[Probe4 Render] contrailFrames=").append(s.p4ContrailFrames)
          .append(" sampled=").append(s.p4ContrailSampled)
          .append(" avgTrails=").append(fmt(s.p4ContrailAvgTrails))
          .append(" testedTrails=").append(s.p4ContrailTested)
          .append(" offscreenTrails=").append(s.p4ContrailOffscreen)
          .append(" offscreenRate=").append(pct(s.p4ContrailOffscreenRate))
          .append(" avgVertices=").append(fmt(s.p4ContrailAvgVertices))
          .append(" cappedFrames=").append(s.p4ContrailCapped).append('\n');
        sb.append("  shipRenderAll: culled=").append(s.p4ShipCulledAll)
          .append(" visible=").append(s.p4ShipVisibleAll)
          .append(" cullRate=").append(pct(s.p4ShipCullRateAll)).append('\n');
        sb.append("  shipRenderFF: culled=").append(s.p4ShipCulledFf)
          .append(" visible=").append(s.p4ShipVisibleFf)
          .append(" cullRate=").append(pct(s.p4ShipCullRateFf))
          .append(" entered=").append(s.p4ShipEnteredFf)
          .append(" exited=").append(s.p4ShipExitedFf).append('\n');
        sb.append("  graphicsLib:\n");
        for (ShaderRow r : s.p4Shaders) {
            sb.append("    ").append(r.name)
              .append(" calls=").append(r.calls)
              .append(" callsPerFrame=").append(fmt(s.frames > 0 ? (double) r.calls / s.frames : 0))
              .append(" timed=").append(r.timedCalls)
              .append(" sampledMs=").append(fmt(r.sampledNanos / 1e6))
              .append(" estMs=").append(fmt(r.estTotalNanos / 1e6)).append('\n');
        }
        return sb.toString();
    }

    public static String buildSummaryJson() {
        Snapshot s = Snapshot.capture();
        StringBuilder sb = new StringBuilder(4096);
        sb.append("{\n");
        sb.append("  \"profile\": ").append(jStr(s.profile)).append(",\n");
        sb.append("  \"frames\": ").append(s.frames).append(",\n");
        sb.append("  \"sampleEvery\": ").append(s.sampleEvery).append(",\n");
        sb.append("  \"rangeTimeEnabled\": ").append(rangeTimeEnabled).append(",\n");
        sb.append("  \"errors\": ").append(s.errors).append(",\n");
        sb.append("  \"tripped\": ").append(s.tripped).append(",\n");
        sb.append("  \"multiThreadP2\": ").append(s.multiThreadP2).append(",\n");
        sb.append("  \"lastError\": ").append(jStr(s.lastError)).append(",\n");

        sb.append("  \"probe1\": {\n");
        sb.append("    \"totalFrames\": ").append(s.p1TotalFrames).append(",\n");
        sb.append("    \"sampledFrames\": ").append(s.p1SampledFrames).append(",\n");
        sb.append("    \"avgShips\": ").append(jNum(s.p1AvgShips)).append(",\n");
        sb.append("    \"subclassShips\": ").append(s.p1SubclassShips).append(",\n");
        sb.append("    \"foreignLmShips\": ").append(s.p1ForeignLmShips).append(",\n");
        sb.append("    \"nonVanillaRangeShipsAvg\": ").append(jNum(s.p1NonVanShipsAvg)).append(",\n");
        sb.append("    \"nonVanillaRangeShipsPeak\": ").append(s.p1NonVanShipsPeak).append(",\n");
        sb.append("    \"nonVanillaRangeWeaponsAvg\": ").append(jNum(s.p1NonVanWeaponsAvg)).append(",\n");
        sb.append("    \"nonVanillaRangeWeaponsPeak\": ").append(s.p1NonVanWeaponsPeak).append(",\n");
        sb.append("    \"nonWave4WhitelistShipsAvg\": ").append(jNum(s.p1NonW4ShipsAvg)).append(",\n");
        sb.append("    \"nonWave4WhitelistShipsPeak\": ").append(s.p1NonW4ShipsPeak).append(",\n");
        sb.append("    \"nonWave4WhitelistWeaponsAvg\": ").append(jNum(s.p1NonW4WeaponsAvg)).append(",\n");
        sb.append("    \"nonWave4WhitelistWeaponsPeak\": ").append(s.p1NonW4WeaponsPeak).append(",\n");
        sb.append("    \"rangeTimedWeapons\": ").append(s.p1RangeTimedWeapons).append(",\n");
        sb.append("    \"rangeAvgNs\": ").append(jNum(s.p1RangeAvgNs)).append(",\n");
        sb.append("    \"rangeP95Ns\": ").append(s.p1RangeP95Ns).append(",\n");
        sb.append("    \"rangeMaxNs\": ").append(s.p1RangeMaxNs).append(",\n");
        sb.append("    \"nonStockAiAvg\": ").append(jNum(s.p1NonStockAiAvg)).append(",\n");
        sb.append("    \"nullAiAvg\": ").append(jNum(s.p1NullAiAvg)).append(",\n");
        sb.append("    \"droneNullAiAvg\": ").append(jNum(s.p1DroneNullAiAvg)).append(",\n");
        sb.append("    \"flagsAvgEntries\": ").append(jNum(s.p1FlagsAvgEntries)).append(",\n");
        sb.append("    \"flagsEnumImplShips\": ").append(s.p1FlagsEnumImplShips).append(",\n");
        sb.append("    \"flagsAvgSnapNs\": ").append(jNum(s.p1FlagsAvgSnapNs)).append(",\n");
        sb.append("    \"flagsMaxSnapNs\": ").append(s.p1FlagsMaxSnapNs).append(",\n");
        sb.append("    \"nonVanillaScriptShipsAvg\": ").append(jNum(s.p1NonVanScriptShipsAvg)).append(",\n");
        sb.append("    \"nonVanillaScriptShipsPeak\": ").append(s.p1NonVanScriptShipsPeak).append(",\n");
        sb.append("    \"topListeners\": "); appendJsonClasses(sb, s.topListeners); sb.append(",\n");
        sb.append("    \"topNonStockAi\": "); appendJsonClasses(sb, s.topAi); sb.append(",\n");
        sb.append("    \"topNonVanillaScripts\": "); appendJsonClasses(sb, s.topScripts); sb.append("\n");
        sb.append("  },\n");

        sb.append("  \"probe2\": {\n");
        sb.append("    \"totalCalls\": ").append(s.p2TotalCalls).append(",\n");
        sb.append("    \"totalTimedCalls\": ").append(s.p2TotalTimedCalls).append(",\n");
        sb.append("    \"rawSampledNanos\": ").append(s.p2TotalSampledNanos).append(",\n");
        sb.append("    \"estimatedTotalNanos\": ").append(s.p2TotalEstNanos).append(",\n");
        sb.append("    \"hulkRebuilds\": ").append(s.p2HulkRebuilds).append(",\n");
        sb.append("    \"hulkScanCount\": ").append(s.p2HulkScanCount).append(",\n");
        sb.append("    \"hulkAvgLen\": ").append(jNum(s.p2HulkAvgLen)).append(",\n");
        sb.append("    \"hulkPeakLen\": ").append(s.p2HulkPeakLen).append(",\n");
        sb.append("    \"losTotalPairs\": ").append(s.p2LosTotal).append(",\n");
        sb.append("    \"losDirectedDistinct\": ").append(s.p2LosDirDistinct).append(",\n");
        sb.append("    \"losDirectedDupes\": ").append(s.p2LosDirDupes).append(",\n");
        sb.append("    \"losDirectedDupRate\": ").append(jNum(s.p2LosDirDupRate)).append(",\n");
        sb.append("    \"losDirectedOverflow\": ").append(s.p2LosDirOverflow).append(",\n");
        sb.append("    \"losUnorderedDistinct\": ").append(s.p2LosUnordDistinct).append(",\n");
        sb.append("    \"losUnorderedDupes\": ").append(s.p2LosUnordDupes).append(",\n");
        sb.append("    \"losUnorderedDupRate\": ").append(jNum(s.p2LosUnordDupRate)).append(",\n");
        sb.append("    \"losUnorderedOverflow\": ").append(s.p2LosUnordOverflow).append(",\n");
        sb.append("    \"top20\": [\n");
        int emitted = 0;
        for (int i = 0; i < Math.min(20, s.p2Top20.length); i++) {
            P2Row r = s.p2Top20[i];
            if (r.calls == 0 && r.sampledNanos == 0) continue;
            if (emitted++ > 0) sb.append(",\n");
            sb.append("      {\"id\": ").append(r.id)
              .append(", \"label\": ").append(jStr(r.label))
              .append(", \"calls\": ").append(r.calls)
              .append(", \"timedCalls\": ").append(r.timedCalls)
              .append(", \"rawSampledNanos\": ").append(r.sampledNanos)
              .append(", \"estimatedTotalNanos\": ").append(r.estTotalNanos).append("}");
        }
        sb.append("\n    ]\n  },\n");

        sb.append("  \"probe3\": {\n");
        sb.append("    \"pairTotal\": ").append(s.p3PairTotal).append(",\n");
        sb.append("    \"pairSkippable\": ").append(s.p3PairSkippable).append(",\n");
        sb.append("    \"pairSkipRate\": ").append(jNum(s.p3PairSkipRate)).append(",\n");
        sb.append("    \"pairZeroWeapon\": ").append(s.p3PairZeroWeapon).append(",\n");
        sb.append("    \"pairNaN\": ").append(s.p3PairNaN).append(",\n");
        sb.append("    \"weaponTotal\": ").append(s.p3WeaponTotal).append(",\n");
        sb.append("    \"weaponSkippable\": ").append(s.p3WeaponSkippable).append(",\n");
        sb.append("    \"weaponSkipRate\": ").append(jNum(s.p3WeaponSkipRate)).append(",\n");
        sb.append("    \"advanceFrames\": ").append(s.p3AdvanceFrames).append(",\n");
        sb.append("    \"sampledShipFrames\": ").append(s.p3SampledShipFrames).append(",\n");
        sb.append("    \"avgAliveShips\": ").append(jNum(s.p3AvgAliveShips)).append(",\n");
        sb.append("    \"avgActiveWeaponsTotal\": ").append(jNum(s.p3AvgActiveWeaponsTotal)).append(",\n");
        sb.append("    \"avgWeaponsPerShip\": ").append(jNum(s.p3AvgWeaponsPerShip)).append(",\n");
        sb.append("    \"peakWeaponsPerShip\": ").append(s.p3PeakWeaponsPerShip).append(",\n");
        sb.append("    \"memoHits\": ").append(s.p3MemoHits).append(",\n");
        sb.append("    \"memoMisses\": ").append(s.p3MemoMisses).append(",\n");
        sb.append("    \"memoBypasses\": ").append(s.p3MemoBypasses).append(",\n");
        sb.append("    \"memoFallbacks\": ").append(s.p3MemoFallbacks).append(",\n");
        sb.append("    \"scratchCalls\": ").append(s.p3ScratchCalls).append(",\n");
        sb.append("    \"scratchReused\": ").append(s.p3ScratchReused).append(",\n");
        sb.append("    \"detachCalls\": ").append(s.p3DetachCalls).append(",\n");
        sb.append("    \"detachAllocated\": ").append(s.p3DetachAllocated).append("\n");
        sb.append("  },\n");

        sb.append("  \"probe4\": {\n");
        sb.append("    \"contrailFrames\": ").append(s.p4ContrailFrames).append(",\n");
        sb.append("    \"contrailSampledFrames\": ").append(s.p4ContrailSampled).append(",\n");
        sb.append("    \"contrailAvgTrails\": ").append(jNum(s.p4ContrailAvgTrails)).append(",\n");
        sb.append("    \"contrailTestedTrails\": ").append(s.p4ContrailTested).append(",\n");
        sb.append("    \"contrailOffscreenTrails\": ").append(s.p4ContrailOffscreen).append(",\n");
        sb.append("    \"contrailOffscreenRate\": ").append(jNum(s.p4ContrailOffscreenRate)).append(",\n");
        sb.append("    \"contrailAvgVertices\": ").append(jNum(s.p4ContrailAvgVertices)).append(",\n");
        sb.append("    \"contrailCappedFrames\": ").append(s.p4ContrailCapped).append(",\n");
        sb.append("    \"shipCulledAll\": ").append(s.p4ShipCulledAll).append(",\n");
        sb.append("    \"shipVisibleAll\": ").append(s.p4ShipVisibleAll).append(",\n");
        sb.append("    \"shipCullRateAll\": ").append(jNum(s.p4ShipCullRateAll)).append(",\n");
        sb.append("    \"shipCulledFF\": ").append(s.p4ShipCulledFf).append(",\n");
        sb.append("    \"shipVisibleFF\": ").append(s.p4ShipVisibleFf).append(",\n");
        sb.append("    \"shipCullRateFF\": ").append(jNum(s.p4ShipCullRateFf)).append(",\n");
        sb.append("    \"shipEnteredFF\": ").append(s.p4ShipEnteredFf).append(",\n");
        sb.append("    \"shipExitedFF\": ").append(s.p4ShipExitedFf).append(",\n");
        sb.append("    \"graphicsLib\": [\n");
        for (int i = 0; i < s.p4Shaders.length; i++) {
            ShaderRow r = s.p4Shaders[i];
            if (i > 0) sb.append(",\n");
            sb.append("      {\"name\": ").append(jStr(r.name))
              .append(", \"calls\": ").append(r.calls)
              .append(", \"timedCalls\": ").append(r.timedCalls)
              .append(", \"rawSampledNanos\": ").append(r.sampledNanos)
              .append(", \"estimatedTotalNanos\": ").append(r.estTotalNanos).append("}");
        }
        sb.append("\n    ]\n  }\n");
        sb.append("}");
        return sb.toString();
    }

    private static void appendTopClasses(StringBuilder sb, String label, NameCount[] items, long overflow) {
        sb.append(label).append(" (overflow=").append(overflow).append("):");
        int limit = Math.min(30, items.length);
        if (limit == 0) {
            sb.append(" <none>\n");
            return;
        }
        sb.append('\n');
        for (int i = 0; i < limit; i++) {
            sb.append("    ").append(items[i].name).append("=").append(items[i].count).append('\n');
        }
    }

    private static void appendJsonClasses(StringBuilder sb, NameCount[] items) {
        sb.append('[');
        int limit = Math.min(30, items.length);
        for (int i = 0; i < limit; i++) {
            if (i > 0) sb.append(", ");
            sb.append("{\"name\": ").append(jStr(items[i].name)).append(", \"count\": ").append(items[i].count).append('}');
        }
        sb.append(']');
    }

    private static String fmt(double v) {
        if (!Double.isFinite(v)) return "0.00";
        return String.format(java.util.Locale.ROOT, "%.3f", v);
    }

    private static String pct(double r) {
        return String.format(java.util.Locale.ROOT, "%.2f%%", r * 100.0);
    }

    private static String jNum(double v) {
        return Double.isFinite(v) ? String.format(java.util.Locale.ROOT, "%.4f", v) : "0";
    }

    private static String jStr(String s) {
        if (s == null) return "\"\"";
        StringBuilder b = new StringBuilder(s.length() + 2);
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (c < 32) b.append(String.format(java.util.Locale.ROOT, "\\u%04x", (int) c));
                    else b.append(c);
                }
            }
        }
        b.append('"');
        return b.toString();
    }

    // ======================== Test Helpers ========================
    public static synchronized void resetForTests() {
        sampleEvery = normalizeSampleEvery(Integer.getInteger("combatturbo.probe.nextgen.sampleEvery", 16));
        sampleMask = sampleEvery - 1;
        rangeTimeEnabled = parseBoolProp("combatturbo.probe.nextgen.rangeTime", false);
        outPath = System.getProperty("combatturbo.probe.nextgen.out", "");
        maxFrames = Math.max(1L, Long.getLong("combatturbo.probe.nextgen.maxFrames", 1500L));
        maxFramesFlushed.set(false);
        lastFlushedFrame = -1L;
        lastFlushedTripped = false;
        errorCount.set(0);
        tripped = false;
        lastError = "";
        rc10Detected = false;
        p2MultiThreadSeen = false;
        activeThreadId = -1L;
        frameIdGen.set(0L);
        frameId = 0L;

        p1TotalFrames.reset();
        p1SampledFrames.reset();
        p1TotalShipsSum.reset();
        p1SubclassShipsSum.reset();
        p1ForeignLmShipsSum.reset();
        p1NonVanillaRangeShipsSum.reset();
        p1NonVanillaRangeShipsPeak.set(0L);
        p1NonVanillaRangeWeaponsSum.reset();
        p1NonVanillaRangeWeaponsPeak.set(0L);
        p1NonWave4RangeShipsSum.reset();
        p1NonWave4RangeShipsPeak.set(0L);
        p1NonWave4RangeWeaponsSum.reset();
        p1NonWave4RangeWeaponsPeak.set(0L);
        p1NonStockAiShipsSum.reset();
        p1NullAiShipsSum.reset();
        p1DroneNullAiShipsSum.reset();
        p1FlagsSampledShips.reset();
        p1FlagsEntriesSum.reset();
        p1FlagsEnumImplShips.reset();
        p1FlagsSnapNanosSum.reset();
        p1FlagsSnapNanosMax.set(0L);
        p1NonVanillaScriptShipsSum.reset();
        p1NonVanillaScriptShipsPeak.set(0L);
        p1RangeTimedWeapons.reset();
        p1RangeTimedNanosSum.reset();
        p1RangeTimedNanosMax.set(0L);
        p1RangeRingIdx.set(0);
        p1RangeRingCount.set(0);
        p1ListenerClasses.reset();
        p1AiClasses.reset();
        p1ScriptClasses.reset();

        for (P2Tl tl : p2AllTls) tl.reset();
        p2HulkRebuilds.reset();
        p2HulkScanCount.reset();
        p2HulkScanLenSum.reset();
        p2HulkScanLenMax.set(0L);
        for (LosTl tl : p2LosAllTls) tl.fullReset();

        for (P3Tl tl : p3AllTls) tl.reset();
        p3AdvanceFrames.reset();
        p3SampledShipFrames.reset();
        p3AliveShipsSum.reset();
        p3ActiveWeaponsSum.reset();
        p3WeaponsPerShipPeak.set(0L);
        for (LongAdder a : p3WeaponHist) a.reset();

        for (P4Tl tl : p4AllTls) tl.reset();
        p4ContrailFrames.reset();
        p4ContrailSampledFrames.reset();
        p4ContrailTrailsSum.reset();
        p4ContrailTestedTrails.reset();
        p4ContrailOffscreenTrails.reset();
        p4ContrailVerticesSum.reset();
        p4ContrailCappedFrames.reset();
        p4ShipCulledAll.reset();
        p4ShipVisibleAll.reset();
        p4ShipCulledFf.reset();
        p4ShipVisibleFf.reset();
        p4ShipEnteredFf.reset();
        p4ShipExitedFf.reset();
        ffLayerRef = null;
        p4ShipVis.clear();
    }

    public static void setConfigForTests(int sampleEveryVal, boolean rangeTimeVal, String outPathVal, long maxFramesVal) {
        sampleEvery = normalizeSampleEvery(sampleEveryVal);
        sampleMask = sampleEvery - 1;
        rangeTimeEnabled = rangeTimeVal;
        outPath = outPathVal == null ? "" : outPathVal;
        maxFrames = Math.max(1L, maxFramesVal);
    }

    public static boolean isTripped() { return tripped; }
    public static int errorCount() { return errorCount.get(); }
    public static long frameId() { return frameId; }

    /** Exposed solely for unit-testing the fault-isolation circuit breaker. */
    public static void recordErrorForTests(Throwable t) { recordError(t); }

    // ======================== Internal Data Structures ========================
    private record NameCount(String name, long count) {}
    private record P2Row(int id, String label, long calls, long timedCalls, long sampledNanos, long estTotalNanos) {}
    private record ShaderRow(String name, long calls, long timedCalls, long sampledNanos, long estTotalNanos) {}
    private record ViewportRect(boolean everythingNear, float minX, float maxX, float minY, float maxY) {
        static final ViewportRect ALL = new ViewportRect(true, 0, 0, 0, 0);
    }

    private static final class Snapshot {
        final String profile = rc10Detected ? "RC10" : "RC8/unknown";
        final long frames = frameId;
        final int sampleEvery = NextGenProbeRuntime.sampleEvery;
        final int errors = errorCount.get();
        final boolean tripped = NextGenProbeRuntime.tripped;
        final boolean multiThreadP2 = p2MultiThreadSeen;
        final String lastError = NextGenProbeRuntime.lastError;

        final long p1TotalFrames = NextGenProbeRuntime.p1TotalFrames.sum();
        final long p1SampledFrames = NextGenProbeRuntime.p1SampledFrames.sum();
        final double p1AvgShips = avg(p1TotalShipsSum.sum(), p1SampledFrames);
        final long p1SubclassShips = p1SubclassShipsSum.sum();
        final long p1ForeignLmShips = p1ForeignLmShipsSum.sum();
        final double p1NonVanShipsAvg = avg(p1NonVanillaRangeShipsSum.sum(), p1SampledFrames);
        final long p1NonVanShipsPeak = p1NonVanillaRangeShipsPeak.get();
        final double p1NonVanWeaponsAvg = avg(p1NonVanillaRangeWeaponsSum.sum(), p1SampledFrames);
        final long p1NonVanWeaponsPeak = p1NonVanillaRangeWeaponsPeak.get();
        final double p1NonW4ShipsAvg = avg(p1NonWave4RangeShipsSum.sum(), p1SampledFrames);
        final long p1NonW4ShipsPeak = p1NonWave4RangeShipsPeak.get();
        final double p1NonW4WeaponsAvg = avg(p1NonWave4RangeWeaponsSum.sum(), p1SampledFrames);
        final long p1NonW4WeaponsPeak = p1NonWave4RangeWeaponsPeak.get();
        final long p1RangeTimedWeapons = NextGenProbeRuntime.p1RangeTimedWeapons.sum();
        final long p1RangeNanosSum = p1RangeTimedNanosSum.sum();
        final double p1RangeAvgNs = avg(p1RangeNanosSum, p1RangeTimedWeapons);
        final long p1RangeP95Ns = computeP95();
        final long p1RangeMaxNs = p1RangeTimedNanosMax.get();
        final double p1NonStockAiAvg = avg(p1NonStockAiShipsSum.sum(), p1SampledFrames);
        final double p1NullAiAvg = avg(p1NullAiShipsSum.sum(), p1SampledFrames);
        final double p1DroneNullAiAvg = avg(p1DroneNullAiShipsSum.sum(), p1SampledFrames);
        final long p1FlagsShips = p1FlagsSampledShips.sum();
        final double p1FlagsAvgEntries = avg(p1FlagsEntriesSum.sum(), p1FlagsShips);
        final long p1FlagsEnumImplShips = NextGenProbeRuntime.p1FlagsEnumImplShips.sum();
        final double p1FlagsAvgSnapNs = avg(p1FlagsSnapNanosSum.sum(), p1FlagsShips);
        final long p1FlagsMaxSnapNs = p1FlagsSnapNanosMax.get();
        final double p1NonVanScriptShipsAvg = avg(p1NonVanillaScriptShipsSum.sum(), p1SampledFrames);
        final long p1NonVanScriptShipsPeak = p1NonVanillaScriptShipsPeak.get();
        final NameCount[] topListeners = p1ListenerClasses.snapshotTop();
        final NameCount[] topAi = p1AiClasses.snapshotTop();
        final NameCount[] topScripts = p1ScriptClasses.snapshotTop();

        final long p2TotalCalls, p2TotalTimedCalls, p2TotalSampledNanos, p2TotalEstNanos;
        final P2Row[] p2Top20;
        final long p2HulkRebuilds = NextGenProbeRuntime.p2HulkRebuilds.sum();
        final long p2HulkScanCount = NextGenProbeRuntime.p2HulkScanCount.sum();
        final double p2HulkAvgLen = avg(p2HulkScanLenSum.sum(), p2HulkScanCount);
        final long p2HulkPeakLen = p2HulkScanLenMax.get();
        final long p2LosTotal, p2LosDirDistinct, p2LosDirDupes, p2LosDirOverflow;
        final long p2LosUnordDistinct, p2LosUnordDupes, p2LosUnordOverflow;
        final double p2LosDirDupRate, p2LosUnordDupRate;

        final long p3PairTotal, p3PairSkippable, p3PairZeroWeapon, p3PairNaN;
        final long p3WeaponTotal, p3WeaponSkippable;
        final double p3PairSkipRate, p3WeaponSkipRate;
        final long p3AdvanceFrames = NextGenProbeRuntime.p3AdvanceFrames.sum();
        final long p3SampledShipFrames = NextGenProbeRuntime.p3SampledShipFrames.sum();
        final double p3AvgAliveShips = avg(p3AliveShipsSum.sum(), p3SampledShipFrames);
        final double p3AvgActiveWeaponsTotal = avg(p3ActiveWeaponsSum.sum(), p3SampledShipFrames);
        final double p3AvgWeaponsPerShip = avg(p3ActiveWeaponsSum.sum(), p3AliveShipsSum.sum());
        final long p3PeakWeaponsPerShip = p3WeaponsPerShipPeak.get();
        final long p3MemoHits, p3MemoMisses, p3MemoBypasses, p3MemoFallbacks, p3ScratchCalls, p3ScratchReused, p3DetachCalls, p3DetachAllocated;

        final long p4ContrailFrames = NextGenProbeRuntime.p4ContrailFrames.sum();
        final long p4ContrailSampled = p4ContrailSampledFrames.sum();
        final double p4ContrailAvgTrails = avg(p4ContrailTrailsSum.sum(), p4ContrailSampled);
        final long p4ContrailTested = p4ContrailTestedTrails.sum();
        final long p4ContrailOffscreen = p4ContrailOffscreenTrails.sum();
        final double p4ContrailOffscreenRate = avg(p4ContrailOffscreen, p4ContrailTested);
        final double p4ContrailAvgVertices = avg(p4ContrailVerticesSum.sum(), p4ContrailSampled);
        final long p4ContrailCapped = p4ContrailCappedFrames.sum();
        final long p4ShipCulledAll = NextGenProbeRuntime.p4ShipCulledAll.sum();
        final long p4ShipVisibleAll = NextGenProbeRuntime.p4ShipVisibleAll.sum();
        final double p4ShipCullRateAll = avg(p4ShipCulledAll, p4ShipCulledAll + p4ShipVisibleAll);
        final long p4ShipCulledFf = NextGenProbeRuntime.p4ShipCulledFf.sum();
        final long p4ShipVisibleFf = NextGenProbeRuntime.p4ShipVisibleFf.sum();
        final double p4ShipCullRateFf = avg(p4ShipCulledFf, p4ShipCulledFf + p4ShipVisibleFf);
        final long p4ShipEnteredFf = NextGenProbeRuntime.p4ShipEnteredFf.sum();
        final long p4ShipExitedFf = NextGenProbeRuntime.p4ShipExitedFf.sum();
        final ShaderRow[] p4Shaders;

        private Snapshot() {
            long[] calls = new long[P2_METHOD_COUNT];
            long[] timed = new long[P2_METHOD_COUNT];
            long[] nanos = new long[P2_METHOD_COUNT];
            for (P2Tl tl : p2AllTls) {
                for (int i = 0; i < P2_METHOD_COUNT; i++) {
                    calls[i] += tl.calls[i];
                    timed[i] += tl.timedCalls[i];
                    nanos[i] += tl.sampledNanos[i];
                }
            }
            long tc = 0, tt = 0, tn = 0, te = 0;
            P2Row[] rows = new P2Row[P2_METHOD_COUNT];
            for (int i = 0; i < P2_METHOD_COUNT; i++) {
                long est = timed[i] > 0 ? Math.round((double) nanos[i] * calls[i] / timed[i]) : 0L;
                String lbl = p2MethodLabels[i] != null ? p2MethodLabels[i] : ("method#" + i);
                rows[i] = new P2Row(i, lbl, calls[i], timed[i], nanos[i], est);
                tc += calls[i]; tt += timed[i]; tn += nanos[i]; te += est;
            }
            Arrays.sort(rows, Comparator.comparingLong(P2Row::estTotalNanos).thenComparingLong(P2Row::calls).reversed());
            p2TotalCalls = tc; p2TotalTimedCalls = tt; p2TotalSampledNanos = tn; p2TotalEstNanos = te;
            p2Top20 = rows;

            long lt = 0, ldd = 0, ldu = 0, ldo = 0, lud = 0, luu = 0, luo = 0;
            for (LosTl tl : p2LosAllTls) {
                lt += tl.totalPairs;
                ldd += tl.directedDistinct;
                ldu += tl.directedDupes;
                ldo += tl.directedOverflow;
                lud += tl.unorderedDistinct;
                luu += tl.unorderedDupes;
                luo += tl.unorderedOverflow;
            }
            p2LosTotal = lt; p2LosDirDistinct = ldd; p2LosDirDupes = ldu; p2LosDirOverflow = ldo;
            p2LosUnordDistinct = lud; p2LosUnordDupes = luu; p2LosUnordOverflow = luo;
            p2LosDirDupRate = avg(ldu, ldd + ldu);
            p2LosUnordDupRate = avg(luu, lud + luu);

            long pt = 0, ps = 0, pz = 0, pn = 0, wt = 0, ws = 0;
            long mh = 0, mm = 0, mb = 0, mf = 0, sc = 0, sr = 0, dc = 0, da = 0;
            for (P3Tl tl : p3AllTls) {
                pt += tl.pairTotal; ps += tl.pairSkippable; pz += tl.pairZeroWeapon; pn += tl.pairNaN;
                wt += tl.weaponTotal; ws += tl.weaponSkippable;
                mh += tl.memoHits; mm += tl.memoMisses; mb += tl.memoBypasses; mf += tl.memoFallbacks;
                sc += tl.scratchCalls; sr += tl.scratchReused;
                dc += tl.detachCalls; da += tl.detachAllocated;
            }
            p3PairTotal = pt; p3PairSkippable = ps; p3PairZeroWeapon = pz; p3PairNaN = pn;
            p3WeaponTotal = wt; p3WeaponSkippable = ws;
            p3PairSkipRate = avg(ps, pt);
            p3WeaponSkipRate = avg(ws, wt);
            p3MemoHits = mh; p3MemoMisses = mm; p3MemoBypasses = mb; p3MemoFallbacks = mf;
            p3ScratchCalls = sc; p3ScratchReused = sr;
            p3DetachCalls = dc; p3DetachAllocated = da;

            long[] scalls = new long[P4_SHADER_COUNT];
            long[] stimed = new long[P4_SHADER_COUNT];
            long[] snanos = new long[P4_SHADER_COUNT];
            for (P4Tl tl : p4AllTls) {
                for (int i = 0; i < P4_SHADER_COUNT; i++) {
                    scalls[i] += tl.calls[i];
                    stimed[i] += tl.timedCalls[i];
                    snanos[i] += tl.sampledNanos[i];
                }
            }
            p4Shaders = new ShaderRow[P4_SHADER_COUNT];
            for (int i = 0; i < P4_SHADER_COUNT; i++) {
                long est = stimed[i] > 0 ? Math.round((double) snanos[i] * scalls[i] / stimed[i]) : 0L;
                p4Shaders[i] = new ShaderRow(SHADER_NAMES[i], scalls[i], stimed[i], snanos[i], est);
            }
        }

        static Snapshot capture() { return new Snapshot(); }
        private static double avg(long sum, long denom) { return denom > 0 ? (double) sum / denom : 0.0; }
        private static long computeP95() {
            int n = Math.min(RANGE_SAMPLE_RING_CAP, p1RangeRingCount.get());
            if (n <= 0) return 0L;
            long[] copy = new long[n];
            System.arraycopy(p1RangeRing, 0, copy, 0, n);
            Arrays.sort(copy);
            int idx = Math.min(n - 1, (int) Math.ceil(n * 0.95) - 1);
            return copy[Math.max(0, idx)];
        }
    }

    private static final class ClassCountTable {
        private final Class<?>[] classes;
        private final String[] names;
        private final long[] counts;
        private int size;
        final LongAdder overflow = new LongAdder();

        ClassCountTable(int cap) {
            this.classes = new Class<?>[cap];
            this.names = new String[cap];
            this.counts = new long[cap];
        }

        synchronized void record(Class<?> c) {
            if (c == null) return;
            for (int i = 0; i < size; i++) {
                if (classes[i] == c) { counts[i]++; return; }
            }
            if (size >= classes.length) { overflow.increment(); return; }
            classes[size] = c;
            counts[size] = 1;
            size++;
        }

        synchronized void recordName(String name) {
            if (name == null || name.isEmpty()) return;
            for (int i = 0; i < size; i++) {
                if (name.equals(names[i])) { counts[i]++; return; }
            }
            if (size >= names.length) { overflow.increment(); return; }
            names[size] = name;
            counts[size] = 1;
            size++;
        }

        synchronized NameCount[] snapshotTop() {
            NameCount[] out = new NameCount[size];
            for (int i = 0; i < size; i++) {
                String n = names[i] != null ? names[i] : (classes[i] != null ? classes[i].getName() : "?");
                out[i] = new NameCount(n, counts[i]);
            }
            Arrays.sort(out, Comparator.comparingLong(NameCount::count).reversed());
            return out;
        }

        synchronized void reset() {
            Arrays.fill(classes, null);
            Arrays.fill(names, null);
            Arrays.fill(counts, 0L);
            size = 0;
            overflow.reset();
        }
    }

    private static final class P2Tl {
        final long[] calls = new long[P2_METHOD_COUNT];
        final long[] timedCalls = new long[P2_METHOD_COUNT];
        final long[] sampledNanos = new long[P2_METHOD_COUNT];
        void reset() {
            Arrays.fill(calls, 0L);
            Arrays.fill(timedCalls, 0L);
            Arrays.fill(sampledNanos, 0L);
        }
    }

    private static final class P3Tl {
        boolean inPair, hasWeapon, hasNaN;
        float maxVar26;
        long pairTotal, pairSkippable, pairZeroWeapon, pairNaN;
        long weaponTotal, weaponSkippable;
        long memoHits, memoMisses, memoBypasses, memoFallbacks;
        long scratchCalls, scratchReused, detachCalls, detachAllocated;
        Object lastScratch;
        void reset() {
            inPair = hasWeapon = hasNaN = false;
            maxVar26 = Float.NEGATIVE_INFINITY;
            pairTotal = pairSkippable = pairZeroWeapon = pairNaN = 0L;
            weaponTotal = weaponSkippable = 0L;
            memoHits = memoMisses = memoBypasses = memoFallbacks = 0L;
            scratchCalls = scratchReused = detachCalls = detachAllocated = 0L;
            lastScratch = null;
        }
    }

    private static final class P4Tl {
        final long[] calls = new long[P4_SHADER_COUNT];
        final long[] timedCalls = new long[P4_SHADER_COUNT];
        final long[] sampledNanos = new long[P4_SHADER_COUNT];
        void reset() {
            Arrays.fill(calls, 0L);
            Arrays.fill(timedCalls, 0L);
            Arrays.fill(sampledNanos, 0L);
        }
    }

    private static final class LosTl {
        long epochFrame = -1L;
        final OpenObjIdMap objIds = new OpenObjIdMap(1024, LOS_OBJ_MAX_SLOTS);
        final LongEpochSet directed = new LongEpochSet(4096, LOS_MAX_SLOTS, LOS_MAX_DISTINCT);
        final LongEpochSet unordered = new LongEpochSet(4096, LOS_MAX_SLOTS, LOS_MAX_DISTINCT);
        long totalPairs, directedDistinct, directedDupes, directedOverflow;
        long unorderedDistinct, unorderedDupes, unorderedOverflow;

        void resetForFrame(long f) {
            epochFrame = f;
            objIds.clear();
            directed.clear();
            unordered.clear();
        }

        void clearRefs() {
            objIds.clear();
        }

        void fullReset() {
            epochFrame = -1L;
            objIds.clear();
            directed.clear();
            unordered.clear();
            totalPairs = directedDistinct = directedDupes = directedOverflow = 0L;
            unorderedDistinct = unorderedDupes = unorderedOverflow = 0L;
        }
    }

    /** Zero-boxing bounded open-addressing Object -> dense int ID (1..maxSlots/2). */
    private static final class OpenObjIdMap {
        private Object[] keys;
        private int[] ids;
        private int size;
        private final int maxSlots;

        OpenObjIdMap(int initCap, int maxSlots) {
            this.keys = new Object[initCap];
            this.ids = new int[initCap];
            this.maxSlots = maxSlots;
        }

        int getOrAssign(Object obj) {
            if (obj == null) return 0;
            if ((size + 1) * 2 > keys.length) {
                if (keys.length >= maxSlots) return -1;
                grow();
            }
            int mask = keys.length - 1;
            int idx = mix(System.identityHashCode(obj)) & mask;
            while (true) {
                Object cur = keys[idx];
                if (cur == obj) return ids[idx];
                if (cur == null) {
                    int id = ++size;
                    keys[idx] = obj;
                    ids[idx] = id;
                    return id;
                }
                idx = (idx + 1) & mask;
            }
        }

        private void grow() {
            int newCap = Math.min(maxSlots, keys.length << 1);
            Object[] nk = new Object[newCap];
            int[] ni = new int[newCap];
            int mask = newCap - 1;
            for (int i = 0; i < keys.length; i++) {
                Object k = keys[i];
                if (k == null) continue;
                int idx = mix(System.identityHashCode(k)) & mask;
                while (nk[idx] != null) idx = (idx + 1) & mask;
                nk[idx] = k;
                ni[idx] = ids[i];
            }
            keys = nk;
            ids = ni;
        }

        void clear() {
            if (size > 0) {
                Arrays.fill(keys, null);
                size = 0;
            }
        }
    }

    /** Zero-boxing bounded open-addressing long set with epoch stamps (O(1) clear). */
    private static final class LongEpochSet {
        private long[] keys;
        private int[] epochs;
        private int epoch = 1;
        private int size;
        private final int maxSlots;
        private final int maxDistinct;

        LongEpochSet(int initCap, int maxSlots, int maxDistinct) {
            this.keys = new long[initCap];
            this.epochs = new int[initCap];
            this.maxSlots = maxSlots;
            this.maxDistinct = maxDistinct;
        }

        /** Returns 1 if newly inserted, 0 if duplicate, -1 if bounded cap exceeded. */
        int add(long key) {
            int mask = keys.length - 1;
            int idx = mixLong(key) & mask;
            int ep = epoch;
            while (epochs[idx] == ep) {
                if (keys[idx] == key) return 0;
                idx = (idx + 1) & mask;
            }
            if (size >= maxDistinct) return -1;
            if ((size + 1) * 2 > keys.length) {
                if (keys.length >= maxSlots) return -1;
                grow();
                mask = keys.length - 1;
                idx = mixLong(key) & mask;
                while (epochs[idx] == epoch) {
                    if (keys[idx] == key) return 0;
                    idx = (idx + 1) & mask;
                }
            }
            keys[idx] = key;
            epochs[idx] = epoch;
            size++;
            return 1;
        }

        private void grow() {
            int newCap = Math.min(maxSlots, keys.length << 1);
            long[] nk = new long[newCap];
            int[] ne = new int[newCap];
            int ep = epoch;
            int mask = newCap - 1;
            for (int i = 0; i < keys.length; i++) {
                if (epochs[i] != ep) continue;
                long k = keys[i];
                int idx = mixLong(k) & mask;
                while (ne[idx] == ep) idx = (idx + 1) & mask;
                nk[idx] = k;
                ne[idx] = ep;
            }
            keys = nk;
            epochs = ne;
        }

        void clear() {
            size = 0;
            if (epoch == Integer.MAX_VALUE) {
                Arrays.fill(epochs, 0);
                epoch = 1;
            } else {
                epoch++;
            }
        }
    }

    /** Double-buffered ship visibility tracker for FF_INDICATORS_LAYER enter/exit transitions. */
    private static final class ShipVisTracker {
        private long curFrame = -1L;
        private Object[] prevKeys = new Object[256];
        private byte[] prevVals = new byte[256];
        private int prevSize = 0;
        private Object[] curKeys = new Object[256];
        private byte[] curVals = new byte[256];
        private int curSize = 0;

        /** Returns +1 on entered, -1 on exited, 0 otherwise. */
        synchronized int record(long frame, Object ship, boolean visible) {
            if (ship == null) return 0;
            if (frame != curFrame) {
                // Swap current into previous and clear old previous references
                Object[] ok = prevKeys;
                byte[] ov = prevVals;
                prevKeys = curKeys;
                prevVals = curVals;
                prevSize = curSize;
                if (ok.length > SHIP_VIS_MAX_SLOTS) {
                    ok = new Object[256];
                    ov = new byte[256];
                } else {
                    Arrays.fill(ok, null);
                }
                curKeys = ok;
                curVals = ov;
                curSize = 0;
                curFrame = frame;
            }
            byte prevState = lookup(prevKeys, prevVals, ship);
            byte newState = visible ? (byte) 2 : (byte) 1; // 0=unknown, 1=culled, 2=visible
            if (put(ship, newState)) {
                if (prevState == 1 && newState == 2) return 1;
                if (prevState == 2 && newState == 1) return -1;
            }
            return 0;
        }

        private byte lookup(Object[] keys, byte[] vals, Object ship) {
            int mask = keys.length - 1;
            int idx = mix(System.identityHashCode(ship)) & mask;
            while (true) {
                Object k = keys[idx];
                if (k == ship) return vals[idx];
                if (k == null) return 0;
                idx = (idx + 1) & mask;
            }
        }

        private boolean put(Object ship, byte state) {
            if ((curSize + 1) * 2 > curKeys.length) {
                if (curKeys.length >= SHIP_VIS_MAX_SLOTS) return false;
                int nc = Math.min(SHIP_VIS_MAX_SLOTS, curKeys.length << 1);
                Object[] nk = new Object[nc];
                byte[] nv = new byte[nc];
                int mask = nc - 1;
                for (int i = 0; i < curKeys.length; i++) {
                    Object k = curKeys[i];
                    if (k == null) continue;
                    int idx = mix(System.identityHashCode(k)) & mask;
                    while (nk[idx] != null) idx = (idx + 1) & mask;
                    nk[idx] = k;
                    nv[idx] = curVals[i];
                }
                curKeys = nk;
                curVals = nv;
            }
            int mask = curKeys.length - 1;
            int idx = mix(System.identityHashCode(ship)) & mask;
            while (true) {
                Object k = curKeys[idx];
                if (k == ship) { curVals[idx] = state; return false; }
                if (k == null) { curKeys[idx] = ship; curVals[idx] = state; curSize++; return true; }
                idx = (idx + 1) & mask;
            }
        }

        synchronized void clear() {
            Arrays.fill(prevKeys, null);
            Arrays.fill(curKeys, null);
            prevSize = 0;
            curSize = 0;
            curFrame = -1L;
        }
    }

    private static int mix(int h) { return h ^ (h >>> 16); }
    private static int mixLong(long k) {
        k = (k ^ (k >>> 30)) * 0xbf58476d1ce4e5b9L;
        k = (k ^ (k >>> 27)) * 0x94d049bb133111ebL;
        return (int) (k ^ (k >>> 31));
    }

    // ======================== Cached Reflection Descriptors ========================
    private static final class ReflectionCache {
        final boolean ready, rc10;
        final Class<?> shipClass, lmClass, repoClass, weaponRangeIface, weaponBaseRangeIface, systemAiWrapperClass;
        final Field shipListenerManager, shipGroups, shipSystem, shipIsDrone, entityAi, groupWeapons, lmRepo, repoLists;
        final Method shipIsHulk;

        private ReflectionCache(boolean ready, boolean rc10, Class<?> shipClass, Class<?> lmClass, Class<?> repoClass,
                Class<?> weaponRangeIface, Class<?> weaponBaseRangeIface, Class<?> systemAiWrapperClass,
                Field shipListenerManager, Field shipGroups, Field shipSystem, Field shipIsDrone, Field entityAi,
                Field groupWeapons, Field lmRepo, Field repoLists, Method shipIsHulk) {
            this.ready = ready; this.rc10 = rc10;
            this.shipClass = shipClass; this.lmClass = lmClass; this.repoClass = repoClass;
            this.weaponRangeIface = weaponRangeIface; this.weaponBaseRangeIface = weaponBaseRangeIface;
            this.systemAiWrapperClass = systemAiWrapperClass;
            this.shipListenerManager = shipListenerManager; this.shipGroups = shipGroups;
            this.shipSystem = shipSystem; this.shipIsDrone = shipIsDrone; this.entityAi = entityAi;
            this.groupWeapons = groupWeapons; this.lmRepo = lmRepo; this.repoLists = repoLists;
            this.shipIsHulk = shipIsHulk;
        }

        static ReflectionCache resolve(Class<?> shipClass) {
            try {
                ClassLoader cl = shipClass.getClassLoader();
                Field lmF = findFieldUp(shipClass, "listenerManager");
                Class<?> lmCls = lmF != null ? lmF.getType() : null;
                boolean rc10 = lmCls != null && lmCls.getName().endsWith(".while");
                Field repoF = lmCls != null ? findFieldUp(lmCls, rc10 ? "o00000" : "super") : null;
                Class<?> repoCls = repoF != null ? repoF.getType() : null;
                Field listsF = repoCls != null ? findFieldUp(repoCls, "lists") : null;
                Class<?> wrIface = Class.forName("com.fs.starfarer.api.combat.listeners.WeaponRangeModifier", false, cl);
                Class<?> wbrIface = Class.forName("com.fs.starfarer.api.combat.listeners.WeaponBaseRangeModifier", false, cl);
                Class<?> wgCls = Class.forName("com.fs.starfarer.combat.systems.WeaponGroup", false, cl);
                Class<?> sysWrapCls = null;
                try {
                    sysWrapCls = Class.forName(rc10 ? "com.fs.starfarer.loading.specs.oO0O$1" : "com.fs.starfarer.loading.specs.do$1", false, cl);
                } catch (ClassNotFoundException ignored) {}
                Field groupsF = findFieldUp(shipClass, "groups");
                Field sysF = findFieldUp(shipClass, "system");
                Field droneF = findFieldUp(shipClass, "isDrone");
                Field aiF = findFieldUp(shipClass, "ai");
                Field gwF = findFieldUp(wgCls, "weapons");
                Method isHulkM = findNoArgMethod(shipClass, "isHulk");
                boolean ok = lmF != null && groupsF != null && gwF != null;
                return new ReflectionCache(ok, rc10, shipClass, lmCls, repoCls, wrIface, wbrIface, sysWrapCls,
                    lmF, groupsF, sysF, droneF, aiF, gwF, repoF, listsF, isHulkM);
            } catch (Throwable ignored) {
                return new ReflectionCache(false, false, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null);
            }
        }
    }

    private static final class ContrailTrailCache {
        final Field points, tailAnchor;
        private ContrailTrailCache(Field points, Field tailAnchor) { this.points = points; this.tailAnchor = tailAnchor; }
        static ContrailTrailCache resolve(Class<?> c) {
            return new ContrailTrailCache(findFieldUp(c, "oO0000"), findFieldUp(c, "for"));
        }
    }

    private static final class ContrailPointCache {
        final Field pos, dir, width;
        private ContrailPointCache(Field pos, Field dir, Field width) { this.pos = pos; this.dir = dir; this.width = width; }
        static ContrailPointCache resolve(Class<?> c) {
            Field pos = findFieldUp(c, "\u00f800000"); // RC10
            if (pos == null) pos = findFieldUp(c, "float"); // RC8
            return new ContrailPointCache(pos, findFieldUp(c, "\u00d600000"), findFieldUp(c, "\u00d300000"));
        }
    }

    private static final class Vector2fFields {
        final Field x, y;
        private Vector2fFields(Field x, Field y) { this.x = x; this.y = y; }
        static Vector2fFields resolve(Class<?> c) {
            return new Vector2fFields(findFieldUp(c, "x"), findFieldUp(c, "y"));
        }
    }

    private static final class ViewportAccess {
        final boolean ready;
        final Method llx, lly, width, height, everythingNear;
        private ViewportAccess(boolean ready, Method llx, Method lly, Method width, Method height, Method everythingNear) {
            this.ready = ready; this.llx = llx; this.lly = lly; this.width = width; this.height = height; this.everythingNear = everythingNear;
        }
        static ViewportAccess resolve(Class<?> c) {
            Method llx = findNoArgMethod(c, "getLLX");
            Method lly = findNoArgMethod(c, "getLLY");
            Method w = findNoArgMethod(c, "getVisibleWidth");
            Method h = findNoArgMethod(c, "getVisibleHeight");
            Method all = findNoArgMethod(c, "isEverythingNearViewport");
            return new ViewportAccess(llx != null && lly != null && w != null && h != null && all != null, llx, lly, w, h, all);
        }
    }

    private static Field findFieldUp(Class<?> c, String name) {
        for (Class<?> cur = c; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            try {
                Field f = cur.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {}
        }
        return null;
    }

    private static Method findNoArgMethod(Class<?> c, String name) {
        for (Class<?> cur = c; cur != null && cur != Object.class; cur = cur.getSuperclass()) {
            try {
                Method m = cur.getDeclaredMethod(name);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {}
        }
        // Fallback for public interface methods
        try {
            Method m = c.getMethod(name);
            m.setAccessible(true);
            return m;
        } catch (NoSuchMethodException ignored) {
            return null;
        }
    }

    private static Object readObjField(Field f, Object obj) {
        if (f == null || obj == null) return null;
        try { return f.get(obj); } catch (IllegalAccessException e) { return null; }
    }

    private static List<?> readListField(Field f, Object obj) {
        Object v = readObjField(f, obj);
        return v instanceof List<?> l ? l : null;
    }

    private static Map<?, ?> readMapField(Field f, Object obj) {
        Object v = readObjField(f, obj);
        return v instanceof Map<?, ?> m ? m : null;
    }

    private static boolean readBoolField(Field f, Object obj) {
        if (f == null || obj == null) return false;
        try { return f.getBoolean(obj); } catch (IllegalAccessException e) { return false; }
    }

    private static int readIntField(Field f, Object obj) {
        if (f == null || obj == null) return 0;
        try { return f.getInt(obj); } catch (IllegalAccessException e) { return 0; }
    }

    private static float readFloatField(Field f, Object obj) {
        if (f == null || obj == null) return Float.NaN;
        try { return f.getFloat(obj); } catch (IllegalAccessException e) { return Float.NaN; }
    }
}
