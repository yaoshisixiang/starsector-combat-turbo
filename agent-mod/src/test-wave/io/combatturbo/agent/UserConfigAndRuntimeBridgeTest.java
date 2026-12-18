package io.combatturbo.agent;

import io.combatturbo.agent.ai.ParallelAiRuntime;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class UserConfigAndRuntimeBridgeTest {
    private static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }

    public static void main(String[] args) throws Exception {
        Path tmp = Files.createTempDirectory("ct-usercfg-test");
        String savedSaves = System.getProperty("com.fs.starfarer.settings.paths.saves");
        String savedUserCfg = System.getProperty("combatturbo.userConfig");
        String savedIgnore = System.getProperty("combatturbo.ignoreUserConfig");
        String savedVmOverride = System.getProperty("combatturbo.patch.campaign-market-fastpath");
        String savedPaused = System.getProperty("io.combatturbo.ai.paused");
        try {
            // 1. Precedence: base < userOverride < -Dcombatturbo.*
            Path base = tmp.resolve("base.properties");
            Path user = tmp.resolve("user.properties.data");
            Files.writeString(base,
                "enabled=true\n"
                + "patch.collision-grid.enabled=true\n"
                + "patch.campaign-market-fastpath=true\n"
                + "patch.mod-profiler=false\n",
                StandardCharsets.UTF_8);
            Files.writeString(user,
                "# user override\n"
                + "patch.campaign-market-fastpath=false\n"
                + "patch.mod-profiler=true\n"
                + "malformed\\uZZ=bad\n",
                StandardCharsets.UTF_8);

            System.clearProperty("combatturbo.patch.campaign-market-fastpath");
            Config cfg = Config.load(base, user);
            check("true".equals(System.getProperty("io.combatturbo.userConfigLoaded")), "userConfigLoaded should be true");
            check(cfg.bool("patch.collision-grid.enabled", false), "base key retained");
            check(!cfg.bool("patch.campaign-market-fastpath", true), "user override should disable campaign-market-fastpath");
            check(cfg.bool("patch.mod-profiler", false), "user override should enable mod-profiler");

            System.setProperty("combatturbo.patch.campaign-market-fastpath", "true");
            CombatPatch marketPatch = AgentMain.patches(true).stream()
                .filter(p -> p.id().equals("campaign-market-fastpath"))
                .findFirst()
                .orElseThrow();
            check(cfg.enabled(marketPatch), "VM -D override must beat user override file");
            System.clearProperty("combatturbo.patch.campaign-market-fastpath");

            // 2. resolveUserOverridePath prefers .data and falls back to plain .properties
            Path savesDir = tmp.resolve("saves");
            Path commonDir = savesDir.resolve("common");
            Files.createDirectories(commonDir);
            System.clearProperty("combatturbo.ignoreUserConfig");
            System.clearProperty("combatturbo.userConfig");
            System.setProperty("com.fs.starfarer.settings.paths.saves", savesDir.toString());

            Path dataPath = commonDir.resolve("combat_turbo_user.properties.data");
            Path plainPath = commonDir.resolve("combat_turbo_user.properties");
            check(Config.resolveUserOverridePath(tmp).equals(dataPath.toAbsolutePath().normalize()),
                "default should target .data when neither exists");

            Files.writeString(plainPath, "enabled=true\n", StandardCharsets.UTF_8);
            check(Config.resolveUserOverridePath(tmp).equals(plainPath.toAbsolutePath().normalize()),
                "should fall back to plain .properties when .data is absent");

            Files.writeString(dataPath, "enabled=true\n", StandardCharsets.UTF_8);
            check(Config.resolveUserOverridePath(tmp).equals(dataPath.toAbsolutePath().normalize()),
                "should prefer .data when both exist");

            // 3. TurboRuntime JUL command bridge (AI_PAUSE & DUMP_DIAGNOSTICS)
            Path diagLog = tmp.resolve("logs/combat-turbo.log");
            TurboRuntime.configure(diagLog, "INFO", false);
            Logger bridge = Logger.getLogger("starsector_combat_turbo");

            bridge.log(Level.INFO, "Combat Turbo CMD: AI_PAUSE=true");
            check(ParallelAiRuntime.isLivePaused(), "AI_PAUSE=true should set livePaused");
            check("true".equals(System.getProperty("io.combatturbo.ai.paused")), "io.combatturbo.ai.paused should be true");

            bridge.log(Level.INFO, "Combat Turbo CMD: AI_PAUSE=false");
            check(!ParallelAiRuntime.isLivePaused(), "AI_PAUSE=false should clear livePaused");
            check("false".equals(System.getProperty("io.combatturbo.ai.paused")), "io.combatturbo.ai.paused should be false");

            bridge.log(Level.INFO, "Combat Turbo CMD: DUMP_DIAGNOSTICS");
            String logText = Files.readString(diagLog, StandardCharsets.UTF_8);
            check(logText.contains("DIAGNOSTICS version="), "DUMP_DIAGNOSTICS must write snapshot line");
            check(logText.contains("AI parallel live pause set to true"), "pause command must log");
            check(logText.contains("AI parallel live pause set to false"), "resume command must log");

            // 4. Verify non-existent user override sets userConfigLoaded=false and preserves base
            Config missing = Config.load(base, tmp.resolve("does-not-exist.properties.data"));
            check("false".equals(System.getProperty("io.combatturbo.userConfigLoaded")), "missing user override -> false");
            check(missing.bool("patch.campaign-market-fastpath", false), "missing override retains base");

            System.out.println("PASS UserConfigAndRuntimeBridgeTest");
        } finally {
            ParallelAiRuntime.setLivePaused(false);
            restore("com.fs.starfarer.settings.paths.saves", savedSaves);
            restore("combatturbo.userConfig", savedUserCfg);
            restore("combatturbo.ignoreUserConfig", savedIgnore);
            restore("combatturbo.patch.campaign-market-fastpath", savedVmOverride);
            restore("io.combatturbo.ai.paused", savedPaused);
            try (var s = Files.walk(tmp)) {
                s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                    try { Files.deleteIfExists(p); } catch (Exception ignored) {}
                });
            }
        }
    }

    private static void restore(String key, String value) {
        if (value == null) System.clearProperty(key);
        else System.setProperty(key, value);
    }
}
