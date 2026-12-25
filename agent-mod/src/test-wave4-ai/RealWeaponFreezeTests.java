package io.combatturbo.agent;

import io.combatturbo.agent.ai.Wave4IsolationRuntime;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/**
 * Real-JAR regression for R2-01: real Ship + real WeaponGroup + real concrete Weapon instances
 * drive the production {@code DualLaneGate.freezeWeapons} extractor and the production
 * {@code Wave4IsolationRuntime.freezeRangesStock} freeze path (never {@code setWeaponExtractorForTests}),
 * on the RC8 and RC10 {@code starfarer_obf.jar} bytes.
 *
 * <p>Real game classes carry illegal dotted member names, so the fixture runs in a child JVM
 * started with {@code -noverify}; the parent harness class itself stays verifiable under
 * {@code -Xverify:all}.
 */
public final class RealWeaponFreezeTests {
    private RealWeaponFreezeTests() {}

    static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void run(Path coreDir) throws Exception {
        String javaHome = System.getProperty("java.home");
        Path java = Path.of(javaHome, "bin", "java.exe");
        if (!Files.exists(java)) java = Path.of(javaHome, "bin", "java");
        check(Files.exists(java), "child java executable missing: " + java);
        List<String> cmd = new ArrayList<>();
        cmd.add(java.toString());
        cmd.add("-noverify");
        cmd.add("-Dfile.encoding=UTF-8");
        cmd.add("-cp");
        cmd.add(System.getProperty("java.class.path"));
        cmd.add("io.combatturbo.agent.RealWeaponFreezeTests$RealChild");
        cmd.add(coreDir.toAbsolutePath().toString());
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.redirectErrorStream(true);
        Process p = pb.start();
        boolean finished = p.waitFor(120, TimeUnit.SECONDS);
        if (!finished) {
            p.destroyForcibly();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            throw new AssertionError("real weapon freeze child timed out; output:\n" + out);
        }
        String output = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int code = p.exitValue();
        System.out.println(output);
        check(code == 0, "real weapon freeze child failed (exit " + code + "):\n" + output);
        check(output.contains("REAL_WEAPON_FREEZE_OK"),
                "real weapon freeze child did not reach success marker:\n" + output);
        System.out.println("PASS RealWeaponFreezeTests " + coreDir
                + ": production freezeWeapons + freezeRangesStock on real Ship/WeaponGroup/concrete Weapon, degraded=false");
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("usage: <starsector-core dir>");
        run(Path.of(args[0]));
    }

    public static final class RealChild {
        private RealChild() {}

        static void check(boolean condition, String message) {
            if (!condition) throw new AssertionError(message);
        }

        static Object alloc(Class<?> type) throws Exception {
            Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
            Field theUnsafe = unsafeClass.getDeclaredField("theUnsafe");
            theUnsafe.setAccessible(true);
            Object unsafe = theUnsafe.get(null);
            return unsafeClass.getMethod("allocateInstance", Class.class).invoke(unsafe, type);
        }

        static Field findField(Class<?> type, String name) throws NoSuchFieldException {
            for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
                try {
                    return c.getDeclaredField(name);
                } catch (NoSuchFieldException ignored) {}
            }
            throw new NoSuchFieldException(name + " on " + type.getName());
        }

        static void setField(Object target, String name, Object value) throws Exception {
            Field field = findField(target.getClass(), name);
            field.setAccessible(true);
            field.set(target, value);
        }

        @SuppressWarnings("unchecked")
        public static void main(String[] args) throws Exception {
            Path coreDir = Path.of(args[0]);
            ClassLoader sys = ClassLoader.getSystemClassLoader();
            VersionProfile profile = VersionProfile.detect(sys);
            check(profile != VersionProfile.UNKNOWN, "real weapon fixture unknown profile for " + coreDir);
            boolean rc10 = profile == VersionProfile.RC10;

            // Real Ship.<clinit> reads StarfarerSettings JSON objects; populate them from the
            // game's own settings.json (strip the loader's # line comments).
            String rawSettings = Files.readString(coreDir.resolve("data/config/settings.json"));
            JSONObject settingsJson = new JSONObject(rawSettings.replaceAll("(?m)#.*$", ""));
            Class<?> settings = Class.forName("com.fs.starfarer.settings.StarfarerSettings", true, sys);
            int jsonFields = 0;
            for (Field fld : settings.getDeclaredFields()) {
                if (fld.getType() == JSONObject.class) {
                    fld.setAccessible(true);
                    fld.set(null, settingsJson);
                    jsonFields++;
                }
            }
            check(jsonFields > 0, "no StarfarerSettings JSONObject fields found");

            // The four non-abstract stock implementations per version, enumerated from the
            // pinned RC8/RC10 starfarer_obf.jar class headers.
            String[] weaponNames = rc10 ? new String[]{
                    "com.fs.starfarer.combat.ai.null",
                    "com.fs.starfarer.combat.entities.ship.oOOO.F",
                    "com.fs.starfarer.combat.entities.ship.oOOO.O0oOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOOO",
                    "com.fs.starfarer.combat.entities.ship.oOOO.void"
            } : new String[]{
                    "com.fs.starfarer.combat.ai.oOoO",
                    "com.fs.starfarer.combat.entities.ship.A.if",
                    "com.fs.starfarer.combat.entities.ship.A.oOoO",
                    "com.fs.starfarer.combat.entities.ship.A.return"
            };
            String weaponInterfaceName = rc10 ? "com.fs.starfarer.combat.systems.Q"
                    : "com.fs.starfarer.combat.systems.o00O";

            Class<?> shipClass = Class.forName("com.fs.starfarer.combat.entities.Ship", false, sys);
            Class<?> groupClass = Class.forName("com.fs.starfarer.combat.systems.WeaponGroup", true, sys);
            Class<?> weaponIface = Class.forName(weaponInterfaceName, false, sys);
            check(weaponIface.isInterface(), "real weapon type must be an interface: " + weaponIface);

            Object ship = alloc(shipClass);
            Field weaponsField = groupClass.getDeclaredField("weapons");
            weaponsField.setAccessible(true);
            Constructor<?> newGroup = groupClass.getConstructor();
            ArrayList<Object> groups = new ArrayList<>();
            ArrayList<Object> weapons = new ArrayList<>();
            for (String name : weaponNames) {
                Object weapon = alloc(Class.forName(name, false, sys));
                check(weaponIface.isInstance(weapon),
                        "real concrete weapon " + name + " must implement " + weaponIface.getName());
                Object group = newGroup.newInstance();
                Object groupWeapons = weaponsField.get(group);
                check(groupWeapons instanceof List<?>, "real WeaponGroup.weapons must be a List");
                ((List<Object>) groupWeapons).add(weapon);
                groups.add(group);
                weapons.add(weapon);
            }
            setField(ship, "groups", groups);

            Class<?> gate = Class.forName("io.combatturbo.agent.ai.DualLaneGate", true, sys);
            Method freezeWeapons = gate.getDeclaredMethod("freezeWeapons", Object.class);
            freezeWeapons.setAccessible(true);
            Object extracted;
            try {
                extracted = freezeWeapons.invoke(null, ship);
            } catch (InvocationTargetException failure) {
                throw new AssertionError("production freezeWeapons failed: " + failure.getCause(), failure.getCause());
            }
            List<?> frozenList = (List<?>) extracted;
            check(frozenList.size() == weapons.size(),
                    "freezeWeapons extracted " + frozenList.size() + " of " + weapons.size());
            for (int i = 0; i < weapons.size(); i++) {
                check(frozenList.get(i) == weapons.get(i), "freezeWeapons identity mismatch at " + i);
            }

            // Unknown implementation fails closed with IllegalStateException, never NoSuchFieldException.
            Object badGroup = newGroup.newInstance();
            ((List<Object>) weaponsField.get(badGroup)).add(new Object());
            ArrayList<Object> badGroups = new ArrayList<>();
            badGroups.add(badGroup);
            setField(ship, "groups", badGroups);
            Throwable rejection = null;
            try {
                freezeWeapons.invoke(null, ship);
            } catch (InvocationTargetException failure) {
                rejection = failure.getCause();
            }
            check(rejection instanceof IllegalStateException,
                    "unknown weapon must fail closed with IllegalStateException, got " + rejection);
            check(rejection.getMessage() != null && rejection.getMessage().contains("invalid weapon element"),
                    "unknown weapon message: " + rejection);
            setField(ship, "groups", groups);

            // Production freezer with the real CombatListenerUtil helper source and the production
            // DualLaneGate.freezeWeapons extractor (weaponExtractorForTests is untouched/null in this JVM).
            Wave4IsolationRuntime.clearAll();
            Wave4IsolationRuntime.setEnabledForTests(true);
            Wave4IsolationRuntime.resetRangeFreezeDegradedForTests();
            Wave4IsolationRuntime.setBudgetNanosForTests(50_000_000L);
            try {
                Wave4IsolationRuntime.beginStaging();
                Wave4IsolationRuntime.noteListenerKinds(
                        ship, Wave4IsolationRuntime.KIND_RANGE, Wave4IsolationRuntime.BUCKET_RANGE);
                check(Wave4IsolationRuntime.willFreezeRange(ship),
                        "staging must classify the real ship as range-freezable");
                boolean ok = Wave4IsolationRuntime.freezeRangesStock(List.of(ship), ship);
                check(ok, "production freezeRangesStock failed: " + Wave4IsolationRuntime.lastFallbackReason());
                check(!Wave4IsolationRuntime.rangeFreezeDegraded(),
                        "rangeFreezeDegraded must stay false, reason=" + Wave4IsolationRuntime.lastFallbackReason());
                check(Wave4IsolationRuntime.lastFallbackReason().isEmpty(),
                        "unexpected freeze fallback: " + Wave4IsolationRuntime.lastFallbackReason());
                check(Wave4IsolationRuntime.frozenRangeCount() == weapons.size(),
                        "frozen range count " + Wave4IsolationRuntime.frozenRangeCount()
                                + " expected " + weapons.size());
                long zeroBits = ((long) Float.floatToRawIntBits(0.0f)) & 0xFFFFFFFFL;
                long oneBits = ((long) Float.floatToRawIntBits(1.0f)) & 0xFFFFFFFFL;
                for (int i = 0; i < weapons.size(); i++) {
                    Object weapon = weapons.get(i);
                    check(Wave4IsolationRuntime.hasFrozenRangeEntry(ship, weapon),
                            "missing frozen entry for real weapon " + weaponNames[i]);
                    for (int h = 3; h < 6; h++) {
                        check(Wave4IsolationRuntime.lookupFrozenRangeBits(ship, weapon, h) >= 0L,
                                "range helper " + h + " must be frozen for " + weaponNames[i]);
                    }
                    check(Wave4IsolationRuntime.lookupFrozenRangeBits(ship, weapon, 0) == -1L,
                            "base helper 0 must miss for range-only bucket " + weaponNames[i]);
                    check(Wave4IsolationRuntime.lookupFrozenRangeBits(ship, weapon, 3) == zeroBits,
                            "range percent default bits for " + weaponNames[i]);
                    check(Wave4IsolationRuntime.lookupFrozenRangeBits(ship, weapon, 4) == oneBits,
                            "range mult default bits for " + weaponNames[i]);
                    check(Wave4IsolationRuntime.lookupFrozenRangeBits(ship, weapon, 5) == zeroBits,
                            "range flat default bits for " + weaponNames[i]);
                }
                check(!Wave4IsolationRuntime.rangeFreezeDegraded(), "degraded must stay false after freeze");
                Wave4IsolationRuntime.clearAll();
            } finally {
                Wave4IsolationRuntime.clearAll();
                Wave4IsolationRuntime.setEnabledForTests(false);
                Wave4IsolationRuntime.resetRangeFreezeDegradedForTests();
            }

            // ShipWeaponSummaryRuntime weapon-type gate: reviewed concrete stock implementations
            // accepted; unknown/foreign interfaces and objects SAFE (false).
            Class<?> summary = Class.forName("io.combatturbo.agent.ai.ShipWeaponSummaryRuntime", true, sys);
            Field configuredWeapon = summary.getDeclaredField("configuredWeaponClass");
            configuredWeapon.setAccessible(true);
            Method exactWeapon = summary.getDeclaredMethod("exactWeapon", Object.class);
            exactWeapon.setAccessible(true);
            configuredWeapon.set(null, weaponIface);
            for (Object weapon : weapons) {
                check((Boolean) exactWeapon.invoke(null, weapon),
                        "summary exactWeapon must accept real " + weapon.getClass().getName());
            }
            check(!(Boolean) exactWeapon.invoke(null, new Object()),
                    "summary exactWeapon must reject unknown object");
            Class<?> apiWeapon = Class.forName("com.fs.starfarer.api.combat.WeaponAPI", false, sys);
            configuredWeapon.set(null, apiWeapon);
            check(!(Boolean) exactWeapon.invoke(null, weapons.get(0)),
                    "summary exactWeapon must fail closed for an unreviewed stock interface");

            System.out.println("W4REALWEAPON profile=" + profile
                    + " weapons=" + weapons.size() + " frozenEntries=" + weapons.size()
                    + " degraded=" + Wave4IsolationRuntime.rangeFreezeDegraded());
            Class<?> sysSClass = Class.forName("com.fs.starfarer.combat.systems.S", false, sys); Object sysS = alloc(sysSClass); String sysWFieldName = rc10 ? "\u00f5\u00d40000" : "public.Object"; Object sysWeapon = alloc(Class.forName(weaponNames[1], false, sys)); setField(sysS, sysWFieldName, new ArrayList<>(List.of(sysWeapon))); setField(ship, "system", sysS); ArrayList<Object> modList = new ArrayList<>(weapons); modList.add(sysWeapon); setField(ship, "modules", modList); List<?> extractedWithSys = (List<?>) freezeWeapons.invoke(null, ship); check(extractedWithSys.size() == weapons.size() + 1, "freezeWeapons system+modules dedup size mismatch: " + extractedWithSys.size()); check(extractedWithSys.contains(sysWeapon), "freezeWeapons missing systems.S weapon"); Wave4IsolationRuntime.clearAll(); Wave4IsolationRuntime.setEnabledForTests(true); Wave4IsolationRuntime.resetRangeFreezeDegradedForTests(); Wave4IsolationRuntime.setBudgetNanosForTests(50_000_000L); try { Wave4IsolationRuntime.beginStaging(); Wave4IsolationRuntime.noteListenerKinds(ship, Wave4IsolationRuntime.KIND_RANGE, Wave4IsolationRuntime.BUCKET_RANGE); check(Wave4IsolationRuntime.freezeRangesStock(List.of(ship), ship), "freezeRangesStock failed with systems.S weapon: " + Wave4IsolationRuntime.lastFallbackReason()); for (int h = 3; h < 6; h++) { check(Wave4IsolationRuntime.lookupFrozenRangeBits(ship, sysWeapon, h) >= 0L, "sysWeapon helper " + h + " must be frozen"); } } finally { Wave4IsolationRuntime.clearAll(); Wave4IsolationRuntime.setEnabledForTests(false); Wave4IsolationRuntime.resetRangeFreezeDegradedForTests(); } System.out.println("REAL_WEAPON_FREEZE_OK");
        }
    }
}
