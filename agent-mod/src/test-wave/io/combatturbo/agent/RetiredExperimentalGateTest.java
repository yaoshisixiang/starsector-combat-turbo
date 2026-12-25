package io.combatturbo.agent;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

/**
 * Focused gate tests for the five patches retired in v0.9.5:
 * hidden switch off (absent/false) disables all override paths and warns once per id;
 * hidden switch on restores bytecode/behavior testing; packaged defaults drop the seven keys.
 */
public final class RetiredExperimentalGateTest {
    private static final String HIDDEN = "combatturbo.dev.allowRetiredExperimental";
    private static final String[] RETIRED_IDS = {
        "render-sprite-batch",
        "render-engine-flame-batch",
        "campaign-pattern-cache",
        "campaign-reach-economy-cache",
        "campaign-fleet-broadphase"
    };
    private static final String[] DEFAULT_ON_KEYS = {"patch.ai-escort-single-read","patch.ai-escort-single-read-sequence","patch.ai-threat-memo","patch.ai-fast-flag-slots","patch.ai-fast-dynamic-stats","patch.ai-fast-dynamic-dp","patch.ai-fast-weapon-tag","patch.ai-listener-manager-fastbits","patch.ai-ship-shuttlepod-cache","patch.ai-ship-weapon-summary","patch.geom-scalar-fastpath",
        "patch.collision-grid.enabled",
        "patch.listener-range-fastpath.enabled",
        "patch.ship-advance-empty-modules-guard.enabled",
        "patch.repo-getlist-cache.enabled",
        "patch.fow-reveal-zero-alloc",
        "patch.fow-engine-cache",
        "patch.ship-advance-commands-fastpath",
        "patch.ai-incoming-threat-nocopy",
        "patch.ai-fleet-strength-sets",
        "patch.ai-threat-eval-fastloop",
        "patch.fleet-manager-deployed-index",
        "patch.attack-ai-fastpath",
        "patch.tesselator-bounds-cache",
        "patch.damage-color-cache",
        "patch.entities-a-no-boxing",
        "patch.task-manager-readonly-view",
        "patch.wave4-ai-parallel-loop",
        "patch.wave4-ai-guard-profiler",
        "patch.wave4-ai-guard-oo0o",
        "patch.wave4-ai-guard-attack-flag",
        "patch.wave4-ai-guard-bounds",
        "patch.wave4-ai-guard-mutable-stat",
        "patch.wave4-ai-guard-stat-bonus",
        "patch.wave4-ai-guard-ai-flags",
        "patch.wave4-ai-guard-ship-target",
        "patch.wave4-ai-guard-custom-data",
        "patch.wave4-ai-guard-timeout-map",
        "patch.wave4-ai-guard-dynamic-stats",
        "patch.wave4-ai-guard-behavior-commit",
        "patch.fighter-ai-target-wing-fastpath",
        "patch.fighter-ai-returning-race-guard",
        "patch.fighter-ai-leader-threat-snapshot",
        "patch.fighter-ai-missile-squad-cache",
        "patch.campaign-market-fastpath",
        "patch.campaign-entity-scripts-empty-guard",
        "patch.campaign-memory-empty-guard"
    };

    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    public static void main(String[] args) throws Exception {
        check(RETIRED_IDS.length == 5, "oracle retired id count");
        check(DEFAULT_ON_KEYS.length == 47, "oracle default-on key count");
        for (String id : RETIRED_IDS) check(Config.RETIRED_EXPERIMENTAL.contains(id), "Config retired set missing " + id);

        Map<String, CombatPatch> byId = new HashMap<>();
        for (CombatPatch patch : AgentMain.patches(true)) byId.put(patch.id(), patch);
        for (String id : RETIRED_IDS) check(!byId.containsKey(id), "deleted retired patch still registered: " + id);
        for (String id : RETIRED_IDS) byId.put(id, new CombatPatch() {
            public String id() { return id; }
            public String description() { return "retired gate probe"; }
            public boolean defaultEnabled() { return false; }
            public boolean targetCandidateFilter(String name) { return false; }
            public MatchPlan inspect(org.objectweb.asm.tree.ClassNode n) { return MatchPlan.miss("probe"); }
            public void apply(org.objectweb.asm.tree.ClassNode n, MatchPlan p) {}
            public boolean postVerify(org.objectweb.asm.tree.ClassNode n) { return false; }
        });

        List<String> tracked = new ArrayList<>();
        tracked.add(HIDDEN);
        tracked.add("io.combatturbo.userConfigLoaded");
        tracked.add("io.combatturbo.userConfigPath");
        tracked.add("io.combatturbo.configWarning");
        tracked.add("combatturbo.patch.wave5-render");
        tracked.add("combatturbo.patch.wave5-campaign");
        tracked.add("combatturbo.patch.wave4-campaign");
        for (String id : RETIRED_IDS) {
            tracked.add("combatturbo.patch." + id);
            tracked.add("combatturbo.patch." + id + ".enabled");
        }
        Map<String, String> saved = new HashMap<>();
        for (String key : tracked) saved.put(key, System.getProperty(key));

        Path tmp = Files.createTempDirectory("ct-retired-gate-");
        Path log = tmp.resolve("logs/combat-turbo.log");
        try {
            StringBuilder base = new StringBuilder("enabled=true\nverify.bytecode=true\n");
            StringBuilder user = new StringBuilder();
            for (String id : RETIRED_IDS) {
                base.append("patch.").append(id).append("=true\n");
                user.append("patch.").append(id).append("=true\n");
            }
            Path baseFile = tmp.resolve("base.properties");
            Path userFile = tmp.resolve("combat_turbo_user.properties.data");
            Files.writeString(baseFile, base.toString(), StandardCharsets.UTF_8);
            Files.writeString(userFile, user.toString(), StandardCharsets.UTF_8);

            Config cfg = Config.load(baseFile, userFile);
            for (String id : RETIRED_IDS) {
                System.setProperty("combatturbo.patch." + id, "true");
                System.setProperty("combatturbo.patch." + id + ".enabled", "true");
            }
            System.setProperty("combatturbo.patch.wave5-render", "true");
            System.setProperty("combatturbo.patch.wave5-campaign", "true");
            System.setProperty("combatturbo.patch.wave4-campaign", "true");

            TurboRuntime.configure(log, "INFO", false);
            System.clearProperty(HIDDEN);
            for (String id : RETIRED_IDS) check(!cfg.enabled(byId.get(id)), "hidden switch absent enabled " + id);

            System.setProperty(HIDDEN, "false");
            for (String id : RETIRED_IDS) check(!cfg.enabled(byId.get(id)), "hidden switch false enabled " + id);

            List<String> lines = Files.readAllLines(log, StandardCharsets.UTF_8);
            for (String id : RETIRED_IDS) {
                int matches = 0;
                for (String line : lines) {
                    if (line.contains("Patch " + id + " is retired in v0.9.5")) {
                        matches++;
                        check(line.contains("WARNING"), "retired warning missing WARNING for " + id + ": " + line);
                        check(line.contains("retired in v0.9.5"), "retired warning missing version phrase for " + id + ": " + line);
                        check(line.contains("-D" + HIDDEN + "=true"), "retired warning missing hidden switch for " + id + ": " + line);
                    }
                }
                check(matches == 1, "expected exactly one warning for " + id + " after absent+false, got " + matches);
            }

            System.setProperty(HIDDEN, "true");
            for (String id : RETIRED_IDS) check(cfg.enabled(byId.get(id)), "hidden switch true did not enable " + id);

            verifyPackagedProperties(args.length > 0 ? Path.of(args[0]) : Path.of("pack/config/combat_turbo.properties"));
            Path legacyUser = tmp.resolve("legacy_user.properties.data");
            Files.writeString(legacyUser,
                "patch.render-sprite-batch=true\npatch.render-engine-flame-batch=true\n"
                + "patch.render-v2-diag=true\npatch.render-v2-engine=true\npatch.render-v2-corridor=true\npatch.render-v2-sprite=true\n"
                + "patch.shaderlib-missile-render-cache.enabled=true\npatch.shaderlib-texture-key-cache.enabled=true\n"
                + "patch.shaderlib-weapon-texture-cache.enabled=true\npatch.lunalib-settings-boolean-cache.enabled=true\n"
                + "patch.campaign-pattern-cache=true\npatch.campaign-reach-economy-cache=true\npatch.campaign-fleet-broadphase=true\n"
                + "patch.ai-threat-los-scalar=true\npatch.ai-threat-memo-exclusive=true\npatch.ai-hulk-los-fastscan=true\n",
                StandardCharsets.UTF_8);
            System.clearProperty(HIDDEN);
            System.clearProperty("combatturbo.patch.wave5-render");
            System.clearProperty("combatturbo.patch.wave5-campaign");
            System.clearProperty("combatturbo.patch.wave4-campaign");
            for (String id : RETIRED_IDS) {
                System.clearProperty("combatturbo.patch." + id);
                System.clearProperty("combatturbo.patch." + id + ".enabled");
            }
            Config legacyCfg = Config.load(args.length > 0 ? Path.of(args[0]) : Path.of("pack/config/combat_turbo.properties"), legacyUser);
            int enabledFromLegacy = 0;
            for (CombatPatch patch : AgentMain.patches(true)) if (legacyCfg.enabled(patch)) enabledFromLegacy++;
            check(enabledFromLegacy == 47, "legacy stale keys changed enabled count: " + enabledFromLegacy);
            for (String id : RETIRED_IDS) check(!legacyCfg.enabled(byId.get(id)), "legacy stale key enabled retired " + id);
        System.out.println("PASS RetiredExperimentalGateTest: 5 ids absent from registry and disabled with warnings under absent/false switch; 47 default-on keys + 4 opt-ins verified; removed dead keys absent; stale legacy user keys ignored");
        } finally {
            for (Map.Entry<String, String> e : saved.entrySet()) {
                if (e.getValue() == null) System.clearProperty(e.getKey());
                else System.setProperty(e.getKey(), e.getValue());
            }
            TurboRuntime.configure(log, "OFF", false);
            try (var walk = Files.walk(tmp)) {
                walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                    try { Files.deleteIfExists(p); } catch (Exception ignored) {}
                });
            }
        }
    }

    private static void verifyPackagedProperties(Path properties) throws Exception {
        Properties props = new Properties();
        try (var reader = Files.newBufferedReader(properties, StandardCharsets.UTF_8)) {
            props.load(reader);
        }
        String[] removed = {
            "patch.method-timing.enabled",
            "telemetry.enabled",
            "patch.render-sprite-batch",
            "patch.render-engine-flame-batch",
            "patch.render-v2-diag",
            "patch.render-v2-engine",
            "patch.render-v2-corridor",
            "patch.render-v2-sprite",
            "patch.shaderlib-missile-render-cache",
            "patch.shaderlib-missile-render-cache.enabled",
            "patch.shaderlib-texture-key-cache",
            "patch.shaderlib-texture-key-cache.enabled",
            "patch.shaderlib-weapon-texture-cache",
            "patch.shaderlib-weapon-texture-cache.enabled",
            "patch.lunalib-settings-boolean-cache",
            "patch.lunalib-settings-boolean-cache.enabled",
            "patch.ai-threat-los-scalar",
            "patch.ai-threat-memo-exclusive",
            "patch.ai-hulk-los-fastscan",
            "patch.campaign-pattern-cache",
            "patch.campaign-reach-economy-cache",
            "patch.campaign-fleet-broadphase"
        };
        for (String key : removed) check(!props.containsKey(key), "deleted key still present: " + key);
        for (String id : RETIRED_IDS) {
            check(!props.containsKey("patch." + id + ".enabled"), "deleted .enabled key still present: " + id);
        }
        for (String key : DEFAULT_ON_KEYS) {
            check("true".equals(props.getProperty(key)), "default-on key missing or not true: " + key);
        }
        check("false".equals(props.getProperty("patch.mod-profiler")), "patch.mod-profiler must be false");
        check("true".equals(props.getProperty("patch.ai-ship-shuttlepod-cache")), "patch.ai-ship-shuttlepod-cache must be true");
        check("true".equals(props.getProperty("patch.ai-ship-weapon-summary")), "patch.ai-ship-weapon-summary must be true");
        check("false".equals(props.getProperty("patch.wave4-ai-deferred-system-ai")), "patch.wave4-ai-deferred-system-ai must be false");
    check("false".equals(props.getProperty("patch.render-contrail-cull")), "patch.render-contrail-cull must be false");
    check("false".equals(props.getProperty("patch.render-shaderlib-cache")), "patch.render-shaderlib-cache must be false");
    check("true".equals(props.getProperty("patch.geom-scalar-fastpath")), "patch.geom-scalar-fastpath must be true");
    }
}
