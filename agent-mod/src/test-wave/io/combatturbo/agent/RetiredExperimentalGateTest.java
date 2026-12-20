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
    private static final String[] DEFAULT_ON_KEYS = {
        "patch.collision-grid.enabled",
        "patch.listener-range-fastpath.enabled",
        "patch.ship-advance-empty-modules-guard.enabled",
        "patch.repo-getlist-cache.enabled",
        "patch.fow-reveal-zero-alloc",
        "patch.fow-engine-cache",
        "patch.ship-advance-commands-fastpath",
        "patch.ai-incoming-threat-nocopy",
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
        check(DEFAULT_ON_KEYS.length == 35, "oracle default-on key count");
        for (String id : RETIRED_IDS) check(Config.RETIRED_EXPERIMENTAL.contains(id), "Config retired set missing " + id);

        Map<String, CombatPatch> byId = new HashMap<>();
        for (CombatPatch patch : AgentMain.patches(true)) byId.put(patch.id(), patch);
        for (String id : RETIRED_IDS) check(byId.containsKey(id), "registry missing " + id);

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
        System.out.println("PASS RetiredExperimentalGateTest: 5 ids disabled with warnings under absent/false switch, enabled under true; 35 default-on keys present; 7 removed keys absent");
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
    }
}
