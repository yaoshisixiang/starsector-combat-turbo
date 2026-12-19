package io.combatturbo.mod;

import com.fs.starfarer.api.Global;
import java.io.IOException;
import java.io.StringReader;
import java.util.Properties;
import java.util.logging.Logger;

/**
 * Zero-reflection bridge between the sandboxed mod UI and the Java agent.
 * Reads status strictly from read-only system properties published by the agent,
 * persists user overrides via Starsector's official common storage API, and
 * dispatches live commands through the shared JUL logger handler.
 */
final class TurboStateBridge {
    static final String USER_CONFIG_COMMON_NAME = "combat_turbo_user.properties";
    static final String USER_CONFIG_DISPLAY_PATH = "saves/common/combat_turbo_user.properties.data";
    private static final String LOGGER_NAME = "starsector_combat_turbo";

    // The first four patches use ".enabled" in pack/config/combat_turbo.properties.
    static final String[] COMBAT_CORE_LEGACY_KEYS = {
        "patch.collision-grid.enabled",
        "patch.listener-range-fastpath.enabled",
        "patch.ship-advance-empty-modules-guard.enabled",
        "patch.repo-getlist-cache.enabled"
    };
    static final String[] COMBAT_CORE_KEYS = {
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
        "patch.task-manager-readonly-view"
    };
    static final String[] AI_KEYS = {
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
        "patch.wave4-ai-guard-behavior-commit"
    };
    static final String[] CAMPAIGN_CORE_KEYS = {
        "patch.campaign-market-fastpath",
        "patch.campaign-entity-scripts-empty-guard",
        "patch.campaign-memory-empty-guard"
    };
    static final String[] EXPERIMENTAL_KEYS = {
        "patch.campaign-reach-economy-cache",
        "patch.campaign-fleet-broadphase",
        "patch.campaign-pattern-cache",
        "patch.render-sprite-batch",
        "patch.render-engine-flame-batch"
    };

    static final class Status {
        final boolean active;
        final String version;
        final String inactiveReason;
        final String configWarning;
        final int applied;
        final int disabled;
        final int waiting;
        final int skipped;
        final int failed;
        final boolean userConfigLoaded;
        final String userConfigPath;
        final boolean aiRequested;
        final int aiWorkers;
        final boolean aiPaused;
        final int aiTrippedCount;
        final String aiLastTrip;
        final String snapshot;
        final boolean cflhStrictDotted;

        Status(
            boolean active,
            String version,
            String inactiveReason,
            String configWarning,
            int applied,
            int disabled,
            int waiting,
            int skipped,
            int failed,
            boolean userConfigLoaded,
            String userConfigPath,
            boolean aiRequested,
            int aiWorkers,
            boolean aiPaused,
            int aiTrippedCount,
            String aiLastTrip,
            String snapshot,
            boolean cflhStrictDotted
        ) {
            this.active = active;
            this.version = version;
            this.inactiveReason = inactiveReason;
            this.configWarning = configWarning;
            this.applied = applied;
            this.disabled = disabled;
            this.waiting = waiting;
            this.skipped = skipped;
            this.failed = failed;
            this.userConfigLoaded = userConfigLoaded;
            this.userConfigPath = userConfigPath;
            this.aiRequested = aiRequested;
            this.aiWorkers = aiWorkers;
            this.aiPaused = aiPaused;
            this.aiTrippedCount = aiTrippedCount;
            this.aiLastTrip = aiLastTrip;
            this.snapshot = snapshot;
            this.cflhStrictDotted = cflhStrictDotted;
        }
    }

    static final class UserPrefs {
        final boolean masterEnabled;
        final boolean aiParallelEnabled;
        final boolean combatCoreEnabled;
        final boolean campaignCoreEnabled;
        final boolean diagnosticsEnabled;
        final boolean experimentalEnabled;

        UserPrefs(
            boolean masterEnabled,
            boolean aiParallelEnabled,
            boolean combatCoreEnabled,
            boolean campaignCoreEnabled,
            boolean diagnosticsEnabled,
            boolean experimentalEnabled
        ) {
            this.masterEnabled = masterEnabled;
            this.aiParallelEnabled = aiParallelEnabled;
            this.combatCoreEnabled = combatCoreEnabled;
            this.campaignCoreEnabled = campaignCoreEnabled;
            this.diagnosticsEnabled = diagnosticsEnabled;
            this.experimentalEnabled = experimentalEnabled;
        }

        static UserPrefs defaults() {
            return new UserPrefs(true, true, true, true, false, false);
        }
    }

    private TurboStateBridge() {}

    static Status readStatus() {
        boolean active = readBool("io.combatturbo.active", false);
        String version = readStr("io.combatturbo.version", "");
        String inactiveReason = readStr("io.combatturbo.inactiveReason", "not loaded by launcher");
        String configWarning = readStr("io.combatturbo.configWarning", "");
        String countsRaw = readStr("io.combatturbo.counts", "");
        int applied = parseCount(countsRaw, "applied");
        int disabled = parseCount(countsRaw, "disabled");
        int waiting = parseCount(countsRaw, "waiting");
        int skipped = parseCount(countsRaw, "skipped");
        int failed = parseCount(countsRaw, "failed");
        boolean userConfigLoaded = readBool("io.combatturbo.userConfigLoaded", false);
        String userConfigPath = readStr("io.combatturbo.userConfigPath", USER_CONFIG_DISPLAY_PATH);
        boolean aiRequested = readBool("io.combatturbo.ai.requested", false);
        int aiWorkers = parseInt(readStr("io.combatturbo.ai.workers", "0"), 0);
        boolean aiPaused = readBool("io.combatturbo.ai.paused", false);
        int aiTrippedCount = parseInt(readStr("io.combatturbo.ai.trippedCount", "0"), 0);
        String aiLastTrip = readStr("io.combatturbo.ai.lastTrip", "");
        String snapshot = readStr("io.combatturbo.snapshot", "{}");
        boolean cflhStrictDotted = readBool("io.combatturbo.cflhStrictDotted", false);
        return new Status(
            active, version, inactiveReason, configWarning,
            applied, disabled, waiting, skipped, failed,
            userConfigLoaded, userConfigPath,
            aiRequested, aiWorkers, aiPaused, aiTrippedCount, aiLastTrip, snapshot,
            cflhStrictDotted
        );
    }

    static UserPrefs loadUserPrefs() {
        try {
            if (!Global.getSettings().fileExistsInCommon(USER_CONFIG_COMMON_NAME)) {
                return UserPrefs.defaults();
            }
            String text = Global.getSettings().readTextFileFromCommon(USER_CONFIG_COMMON_NAME);
            if (text == null || text.isBlank()) {
                return UserPrefs.defaults();
            }
            Properties p = new Properties();
            p.load(new StringReader(text));
            boolean master = getBool(p, "enabled", true);
            boolean ai = getBool(p, "patch.wave4-ai-parallel-loop", true);
            boolean combat = getBool(p, "patch.collision-grid.enabled", true)
                || getBool(p, "patch.fow-reveal-zero-alloc", true)
                || getBool(p, "patch.tesselator-bounds-cache", true);
            boolean campaign = getBool(p, "patch.campaign-market-fastpath", true)
                || getBool(p, "patch.campaign-entity-scripts-empty-guard", true)
                || getBool(p, "patch.campaign-memory-empty-guard", true);
            boolean diag = getBool(p, "telemetry.enabled", false)
                || getBool(p, "patch.method-timing.enabled", false)
                || getBool(p, "patch.mod-profiler", false);
            boolean exp = getBool(p, "patch.campaign-reach-economy-cache", false)
                || getBool(p, "patch.campaign-fleet-broadphase", false)
                || getBool(p, "patch.campaign-pattern-cache", false)
                || getBool(p, "patch.render-sprite-batch", false)
                || getBool(p, "patch.render-engine-flame-batch", false);
            return new UserPrefs(master, ai, combat, campaign, diag, exp);
        } catch (IOException | RuntimeException | LinkageError e) {
            try {
                Global.getLogger(TurboStateBridge.class).warn("Failed to read user prefs from common: " + e);
            } catch (RuntimeException | LinkageError ignored) {}
            return UserPrefs.defaults();
        }
    }

    static boolean saveUserPrefs(UserPrefs prefs) {
        StringBuilder sb = new StringBuilder(1024);
        sb.append("# Starsector Combat Turbo user overrides (written by in-game hotkey panel)\n");
        sb.append("# Delete this file or click Reset in-game to restore built-in defaults.\n");
        sb.append("# Changes take effect after restarting Starsector.\n");
        sb.append("enabled=").append(prefs.masterEnabled).append('\n');
        sb.append('\n');
        sb.append("# Multi-core vanilla combat AI scheduler and required guards\n");
        for (String key : AI_KEYS) {
            sb.append(key).append('=').append(prefs.aiParallelEnabled).append('\n');
        }
        sb.append('\n');
        sb.append("# Core combat optimizations (15 default-on patches)\n");
        for (String key : COMBAT_CORE_LEGACY_KEYS) {
            sb.append(key).append('=').append(prefs.combatCoreEnabled).append('\n');
        }
        for (String key : COMBAT_CORE_KEYS) {
            sb.append(key).append('=').append(prefs.combatCoreEnabled).append('\n');
        }
        sb.append('\n');
        sb.append("# Core campaign allocation optimizations (3 default-on patches)\n");
        for (String key : CAMPAIGN_CORE_KEYS) {
            sb.append(key).append('=').append(prefs.campaignCoreEnabled).append('\n');
        }
        sb.append('\n');
        sb.append("# Diagnostics and mod profiler (default off)\n");
        sb.append("telemetry.enabled=").append(prefs.diagnosticsEnabled).append('\n');
        sb.append("patch.method-timing.enabled=").append(prefs.diagnosticsEnabled).append('\n');
        sb.append("patch.mod-profiler=").append(prefs.diagnosticsEnabled).append('\n');
        sb.append('\n');
        sb.append("# Experimental optional campaign caches & Wave 5 render batching (default off)\n");
        for (String key : EXPERIMENTAL_KEYS) {
            sb.append(key).append('=').append(prefs.experimentalEnabled).append('\n');
        }
        try {
            Global.getSettings().writeTextFileToCommon(USER_CONFIG_COMMON_NAME, sb.toString());
            return true;
        } catch (IOException | RuntimeException | LinkageError e) {
            try {
                Global.getLogger(TurboStateBridge.class).warn("Failed to write user prefs to common: " + e);
            } catch (RuntimeException | LinkageError ignored) {}
            return false;
        }
    }

    static UserPrefs resetUserPrefs() {
        try {
            if (Global.getSettings().fileExistsInCommon(USER_CONFIG_COMMON_NAME)) {
                Global.getSettings().deleteTextFileFromCommon(USER_CONFIG_COMMON_NAME);
            }
        } catch (RuntimeException | LinkageError e) {
            try {
                Global.getLogger(TurboStateBridge.class).warn("Failed to delete user prefs from common: " + e);
            } catch (RuntimeException | LinkageError ignored) {}
        }
        return UserPrefs.defaults();
    }

    static void setAiLivePaused(boolean paused) {
        Logger.getLogger(LOGGER_NAME).info("Combat Turbo CMD: AI_PAUSE=" + paused);
    }

    static void dumpDiagnostics() {
        Logger.getLogger(LOGGER_NAME).info("Combat Turbo CMD: DUMP_DIAGNOSTICS");
        try {
            Status st = readStatus();
            String summary = "Combat Turbo diagnostics: active=" + st.active
                + " version=" + st.version
                + " applied=" + st.applied
                + " disabled=" + st.disabled
                + " skipped=" + st.skipped
                + " failed=" + st.failed
                + " aiRequested=" + st.aiRequested
                + " aiWorkers=" + st.aiWorkers
                + " aiPaused=" + st.aiPaused
                + " aiTripped=" + st.aiTrippedCount
                + " userConfigLoaded=" + st.userConfigLoaded;
            Global.getLogger(TurboStateBridge.class).info(summary);
        } catch (RuntimeException | LinkageError ignored) {}
    }

    static boolean isCjk() {
        try {
            return Global.getSettings().getBoolean("cjkMode");
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    private static String readStr(String key, String def) {
        try {
            String v = System.getProperty(key);
            return v == null ? def : v;
        } catch (RuntimeException | LinkageError e) {
            return def;
        }
    }

    private static boolean readBool(String key, boolean def) {
        String v = readStr(key, null);
        if (v == null) return def;
        if (v.equalsIgnoreCase("true")) return true;
        if (v.equalsIgnoreCase("false")) return false;
        return def;
    }

    private static boolean getBool(Properties p, String key, boolean def) {
        String v = p.getProperty(key);
        if (v == null) return def;
        String s = v.trim();
        if (s.equalsIgnoreCase("true")) return true;
        if (s.equalsIgnoreCase("false")) return false;
        return def;
    }

    private static int parseInt(String raw, int def) {
        if (raw == null || raw.isBlank()) return def;
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return def;
        }
    }

    private static int parseCount(String countsRaw, String key) {
        if (countsRaw == null || countsRaw.isBlank()) return 0;
        String prefix = key + "=";
        for (String part : countsRaw.split(",")) {
            String s = part.trim();
            if (s.startsWith(prefix)) {
                return parseInt(s.substring(prefix.length()), 0);
            }
        }
        return 0;
    }
}
