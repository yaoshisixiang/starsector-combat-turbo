package io.combatturbo.mod;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.SettingsAPI;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/** Unit + static source assertions for the five-preference UI/user-config surface. */
public final class ModUiPrefsTest {
    private static final String[] RETIRED_IDS = {
        "render-sprite-batch",
        "render-engine-flame-batch",
        "campaign-pattern-cache",
        "campaign-reach-economy-cache",
        "campaign-fleet-broadphase"
    };
    private static final String[] FORBIDDEN_SOURCE_TOKENS = {
        "render-sprite-batch",
        "render-engine-flame-batch",
        "campaign-pattern-cache",
        "campaign-reach-economy-cache",
        "campaign-fleet-broadphase",
        "EXPERIMENTAL_KEYS",
        "experimentalEnabled",
        "OPT_EXP",
        "chkExp",
        "实验可选项优化组",
        "Experimental Optional Patches",
        "telemetry.enabled",
        "patch.method-timing.enabled"
    };

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        Map<String, String> common = new HashMap<>();
        SettingsAPI settings = (SettingsAPI) Proxy.newProxyInstance(
            SettingsAPI.class.getClassLoader(),
            new Class<?>[] {SettingsAPI.class},
            (proxy, method, methodArgs) -> {
                switch (method.getName()) {
                    case "fileExistsInCommon":
                        return common.containsKey((String) methodArgs[0]);
                    case "readTextFileFromCommon":
                        return common.get((String) methodArgs[0]);
                    case "writeTextFileToCommon":
                        common.put((String) methodArgs[0], (String) methodArgs[1]);
                        return null;
                    case "deleteTextFileFromCommon":
                        common.remove((String) methodArgs[0]);
                        return null;
                    case "getBoolean":
                        return false;
                    case "toString":
                        return "ModUiPrefsTestSettings";
                    case "hashCode":
                        return System.identityHashCode(proxy);
                    case "equals":
                        return proxy == methodArgs[0];
                    default:
                        throw new AssertionError("unexpected SettingsAPI call: " + method.getName());
                }
            });

        SettingsAPI previous = null;
        try {
            previous = Global.getSettings();
        } catch (Throwable ignored) {
        }
        try {
            Global.setSettings(settings);

            TurboStateBridge.UserPrefs all = new TurboStateBridge.UserPrefs(true, true, true, true, true);
            check(TurboStateBridge.saveUserPrefs(all), "saveUserPrefs must succeed");
            String saved = common.get(TurboStateBridge.USER_CONFIG_COMMON_NAME);
            check(saved != null && !saved.isEmpty(), "saved user prefs text missing");
            for (String id : RETIRED_IDS) check(!saved.contains(id), "saved prefs contain retired id: " + id);
            check(!saved.contains("telemetry.enabled"), "saved prefs contain telemetry.enabled");
            check(!saved.contains("patch.method-timing.enabled"), "saved prefs contain patch.method-timing.enabled");
            check(saved.contains("enabled=true"), "saved prefs missing enabled=true");
            check(saved.contains("patch.mod-profiler=true"), "saved prefs missing patch.mod-profiler=true");
            check(!saved.contains("=false"), "all-true save unexpectedly wrote a false value");
            for (String key : TurboStateBridge.COMBAT_CORE_LEGACY_KEYS) check(saved.contains(key + "=true"), "saved prefs missing " + key);
            for (String key : TurboStateBridge.COMBAT_CORE_KEYS) check(saved.contains(key + "=true"), "saved prefs missing " + key);
            for (String key : TurboStateBridge.AI_KEYS) check(saved.contains(key + "=true"), "saved prefs missing " + key);
            for (String key : TurboStateBridge.CAMPAIGN_CORE_KEYS) check(saved.contains(key + "=true"), "saved prefs missing " + key);

            String legacy = "enabled=true\n"
                + "patch.wave4-ai-parallel-loop=true\n"
                + "patch.collision-grid.enabled=true\n"
                + "patch.fow-reveal-zero-alloc=true\n"
                + "patch.tesselator-bounds-cache=true\n"
                + "patch.campaign-market-fastpath=true\n"
                + "patch.campaign-entity-scripts-empty-guard=true\n"
                + "patch.campaign-memory-empty-guard=true\n"
                + "patch.render-sprite-batch=true\n"
                + "patch.render-engine-flame-batch=true\n"
                + "patch.campaign-pattern-cache=true\n"
                + "patch.campaign-reach-economy-cache=true\n"
                + "patch.campaign-fleet-broadphase=true\n"
                + "telemetry.enabled=true\n"
                + "patch.method-timing.enabled=true\n"
                + "patch.mod-profiler=false\n";
            common.put(TurboStateBridge.USER_CONFIG_COMMON_NAME, legacy);
            TurboStateBridge.UserPrefs loaded = TurboStateBridge.loadUserPrefs();
            check(loaded.masterEnabled, "masterEnabled should load true");
            check(loaded.aiParallelEnabled, "aiParallelEnabled should load true");
            check(loaded.combatCoreEnabled, "combatCoreEnabled should load true");
            check(loaded.campaignCoreEnabled, "campaignCoreEnabled should load true");
            check(!loaded.diagnosticsEnabled, "diagnosticsEnabled must come only from patch.mod-profiler=false");
            checkUserPrefsShape();

            String coreOffWithRetiredOn = "patch.collision-grid.enabled=false\n"
                + "patch.fow-reveal-zero-alloc=false\n"
                + "patch.tesselator-bounds-cache=false\n"
                + "patch.campaign-market-fastpath=false\n"
                + "patch.campaign-entity-scripts-empty-guard=false\n"
                + "patch.campaign-memory-empty-guard=false\n"
                + "patch.render-sprite-batch=true\n"
                + "patch.render-engine-flame-batch=true\n"
                + "patch.campaign-pattern-cache=true\n"
                + "patch.campaign-reach-economy-cache=true\n"
                + "patch.campaign-fleet-broadphase=true\n"
                + "patch.method-timing.enabled=true\n"
                + "patch.mod-profiler=false\n";
            common.put(TurboStateBridge.USER_CONFIG_COMMON_NAME, coreOffWithRetiredOn);
            TurboStateBridge.UserPrefs off = TurboStateBridge.loadUserPrefs();
            check(!off.combatCoreEnabled && !off.campaignCoreEnabled && !off.diagnosticsEnabled,
                "retired or method-timing keys must not influence any preference");

            common.put(TurboStateBridge.USER_CONFIG_COMMON_NAME, "patch.mod-profiler=true\n");
            check(TurboStateBridge.loadUserPrefs().diagnosticsEnabled, "patch.mod-profiler=true should enable diagnostics");

            verifyModSources(args.length > 0 ? Path.of(args[0]) : Path.of("src/mod/io/combatturbo/mod"));
            System.out.println("PASS ModUiPrefsTest: saved prefs omit retired/telemetry/method-timing keys; diagnostics reads only mod-profiler; UserPrefs has 5 fields; mod sources clean");
        } finally {
            try {
                Global.setSettings(previous);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void checkUserPrefsShape() {
        Set<String> expected = Set.of(
            "masterEnabled", "aiParallelEnabled", "combatCoreEnabled", "campaignCoreEnabled", "diagnosticsEnabled"
        );
        Set<String> actual = new HashSet<>();
        for (var field : TurboStateBridge.UserPrefs.class.getDeclaredFields()) {
            check(!field.isSynthetic(), "unexpected synthetic UserPrefs field " + field.getName());
            actual.add(field.getName());
        }
        check(actual.equals(expected), "UserPrefs fields must be exactly " + expected + " but were " + actual);
        for (String name : actual) check(!name.toLowerCase().contains("experimental"), "experimental field leaked: " + name);
    }

    private static void verifyModSources(Path dir) throws Exception {
        check(Files.isDirectory(dir), "mod source directory missing: " + dir);
        StringBuilder all = new StringBuilder();
        int files = 0;
        try (Stream<Path> stream = Files.list(dir)) {
            for (Path file : stream.filter(p -> p.getFileName().toString().endsWith(".java")).sorted().toList()) {
                String text = Files.readString(file, StandardCharsets.UTF_8);
                files++;
                all.append(text).append('\n');
                for (String token : FORBIDDEN_SOURCE_TOKENS) {
                    check(!text.contains(token), "forbidden token in " + file.getFileName() + ": " + token);
                }
            }
        }
        check(files > 0, "no mod java sources found in " + dir);
        String joined = all.toString();
        check(joined.contains("Mod 性能剖析器（仅 0.98a-RC8，默认关闭）"), "missing Chinese diagnostics label");
        check(joined.contains("Mod Profiler (0.98a-RC8 only, default OFF)"), "missing English diagnostics label");
    }
}
