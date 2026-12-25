package io.combatturbo.mod;

import com.fs.starfarer.api.Global;
import java.io.IOException;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Properties;
import java.util.Set;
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
    static final String KEY_SUPPRESSED_HULLS = "ct.ui.suppressedHulls";
    static final String KEY_ALLOW_SINGLE_CORE_SUPPRESS = "ct.ui.allowSingleCoreSuppress";
    static final String KEY_ACK_DIAG_HASH = "ct.ui.ackDiagHash";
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
        "patch.ai-fleet-strength-sets",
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
        "patch.wave4-ai-guard-behavior-commit",
        "patch.fighter-ai-target-wing-fastpath",
        "patch.fighter-ai-returning-race-guard",
        "patch.fighter-ai-leader-threat-snapshot",
        "patch.fighter-ai-missile-squad-cache"
    };
    static final String[] CAMPAIGN_CORE_KEYS = {
        "patch.campaign-market-fastpath",
        "patch.campaign-entity-scripts-empty-guard",
        "patch.campaign-memory-empty-guard"
    };
    // Mod profiler key: active only on 0.98a-RC8; safely skipped on 0.98.5a-RC10.
    static final String MOD_PROFILER_KEY = "patch.mod-profiler";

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

    /** Exactly 5 fields — asserted by ModUiPrefsTest.checkUserPrefsShape(). */
    static final class UserPrefs {
        final boolean masterEnabled;
        final boolean aiParallelEnabled;
        final boolean combatCoreEnabled;
        final boolean campaignCoreEnabled;
        final boolean diagnosticsEnabled;

        UserPrefs(
            boolean masterEnabled,
            boolean aiParallelEnabled,
            boolean combatCoreEnabled,
            boolean campaignCoreEnabled,
            boolean diagnosticsEnabled
        ) {
            this.masterEnabled = masterEnabled;
            this.aiParallelEnabled = aiParallelEnabled;
            this.combatCoreEnabled = combatCoreEnabled;
            this.campaignCoreEnabled = campaignCoreEnabled;
            this.diagnosticsEnabled = diagnosticsEnabled;
        }

        static UserPrefs defaults() {
            return new UserPrefs(true, true, true, true, false);
        }
    }

    /** Mod-wide underlying engine/agent bytecode conflict (cannot be isolated per ship). */
    static final class ModConflict {
        final String scope;
        final String modOrJar;
        final String target;
        final String reason;

        ModConflict(String scope, String modOrJar, String target, String reason) {
            this.scope = scope;
            this.modOrJar = modOrJar;
            this.target = target;
            this.reason = reason;
        }
    }

    /** Runtime combat exception isolated per-ship by Track 2 (Wave4IsolationRuntime). */
    static final class ErrorHull {
        final String hullId;
        final String exceptionName;
        final String message;

        ErrorHull(String hullId, String exceptionName, String message) {
            this.hullId = hullId;
            this.exceptionName = exceptionName;
            this.message = message;
        }
    }

    /** Separate UI diagnostic/suppression prefs stored alongside UserPrefs in common storage. */
    static final class DiagPrefs {
        final Set<String> suppressedHulls;
        final boolean allowSingleCoreSuppress;
        final String ackDiagHash;

        DiagPrefs(Set<String> suppressedHulls, boolean allowSingleCoreSuppress, String ackDiagHash) {
            this.suppressedHulls = suppressedHulls == null
                ? new LinkedHashSet<>()
                : new LinkedHashSet<>(suppressedHulls);
            this.allowSingleCoreSuppress = allowSingleCoreSuppress;
            this.ackDiagHash = ackDiagHash == null ? "" : ackDiagHash.trim();
        }

        static DiagPrefs defaults() {
            return new DiagPrefs(new LinkedHashSet<>(), false, "");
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

    static List<ModConflict> readModConflicts() {
        String raw = readStr("io.combatturbo.diag.modConflicts", "");
        return parseModConflicts(raw);
    }

    static List<ModConflict> parseModConflicts(String raw) {
        if (raw == null || raw.isBlank()) return Collections.emptyList();
        List<ModConflict> out = new ArrayList<>();
        for (String entry : raw.split(";")) {
            String s = entry.trim();
            if (s.isEmpty()) continue;
            String[] parts = s.split("\\|", 4);
            String scope = parts.length > 0 ? parts[0].trim() : "global";
            String mod = parts.length > 1 ? parts[1].trim() : "unknown";
            String target = parts.length > 2 ? parts[2].trim() : "";
            String reason = parts.length > 3 ? parts[3].trim() : "";
            out.add(new ModConflict(scope, mod, target, reason));
        }
        return out;
    }

    static List<ErrorHull> readErrorHulls() {
        String raw = readStr("io.combatturbo.diag.errorHulls", "");
        return parseErrorHulls(raw);
    }

    static List<ErrorHull> parseErrorHulls(String raw) {
        if (raw == null || raw.isBlank()) return Collections.emptyList();
        List<ErrorHull> out = new ArrayList<>();
        for (String line : raw.split("\\r?\\n")) {
            String s = line.trim();
            if (s.isEmpty()) continue;
            String[] parts = s.split("\\|", 3);
            String hullId = parts.length > 0 ? parts[0].trim() : "";
            if (hullId.isEmpty()) continue;
            String ex = parts.length > 1 ? parts[1].trim() : "Exception";
            String msg = parts.length > 2 ? parts[2].trim() : "";
            out.add(new ErrorHull(hullId, ex, msg));
        }
        return out;
    }

    static String computeDiagFingerprint(
        Status st,
        List<ModConflict> conflicts,
        List<ErrorHull> runtimeErrors,
        List<String> brokenHullIds
    ) {
        StringBuilder sb = new StringBuilder(256);
        sb.append("a=").append(st.active)
          .append("|r=").append(st.inactiveReason == null ? "" : st.inactiveReason)
          .append("|f=").append(st.failed)
          .append("|c=");
        if (conflicts != null) {
            for (ModConflict c : conflicts) {
                sb.append(c.scope).append(':').append(c.modOrJar).append(':').append(c.target).append(':').append(c.reason).append(';');
            }
        }
        sb.append("|e=");
        if (runtimeErrors != null) {
            List<String> ids = new ArrayList<>(runtimeErrors.size());
            for (ErrorHull e : runtimeErrors) ids.add(e.hullId + ":" + e.exceptionName);
            Collections.sort(ids);
            for (String s : ids) sb.append(s).append(',');
        }
        sb.append("|b=");
        if (brokenHullIds != null) {
            List<String> sorted = new ArrayList<>(brokenHullIds);
            Collections.sort(sorted);
            for (String s : sorted) sb.append(s).append(',');
        }
        return Integer.toHexString(sb.toString().hashCode());
    }

    static boolean hasAlertableIssue(
        Status st,
        List<ModConflict> conflicts,
        List<ErrorHull> runtimeErrors,
        int brokenHullCount
    ) {
        if (!st.active) return true;
        if (st.failed > 0) return true;
        if (conflicts != null && !conflicts.isEmpty()) return true;
        if (runtimeErrors != null && !runtimeErrors.isEmpty()) return true;
        return brokenHullCount > 0;
    }

    private static Properties readRawCommonProps() {
        Properties p = new Properties();
        try {
            if (!Global.getSettings().fileExistsInCommon(USER_CONFIG_COMMON_NAME)) {
                return p;
            }
            String text = Global.getSettings().readTextFileFromCommon(USER_CONFIG_COMMON_NAME);
            if (text == null || text.isBlank()) {
                return p;
            }
            p.load(new StringReader(text));
        } catch (IOException | RuntimeException | LinkageError e) {
            try {
                Global.getLogger(TurboStateBridge.class).warn("Failed to read user prefs from common: " + e);
            } catch (RuntimeException | LinkageError ignored) {}
        }
        return p;
    }

    static UserPrefs loadUserPrefs() {
        Properties p = readRawCommonProps();
        if (p.isEmpty()) {
            return UserPrefs.defaults();
        }
        boolean master = getBool(p, "enabled", true);
        boolean ai = getBool(p, "patch.wave4-ai-parallel-loop", true);
        boolean combat = true;
        // Match Config's presence-based priority; explicit .enabled beats the bare key.
        for (String key : new String[]{"patch.ai-fleet-strength-sets.enabled","patch.ai-fleet-strength-sets",
                "patch.collision-grid.enabled","patch.fow-reveal-zero-alloc","patch.tesselator-bounds-cache"}) {
            if (p.containsKey(key)) { combat = getBool(p,key,true); break; }
        }
        boolean campaign = getBool(p, "patch.campaign-market-fastpath", true)
            || getBool(p, "patch.campaign-entity-scripts-empty-guard", true)
            || getBool(p, "patch.campaign-memory-empty-guard", true);
        boolean diag = getBool(p, MOD_PROFILER_KEY, false);
        return new UserPrefs(master, ai, combat, campaign, diag);
    }

    static DiagPrefs loadDiagPrefs() {
        Properties p = readRawCommonProps();
        if (p.isEmpty()) return DiagPrefs.defaults();
        Set<String> suppressed = new LinkedHashSet<>();
        String rawHulls = p.getProperty(KEY_SUPPRESSED_HULLS, "");
        if (rawHulls != null && !rawHulls.isBlank()) {
            for (String h : rawHulls.split(",")) {
                String trimmed = h.trim();
                if (!trimmed.isEmpty()) suppressed.add(trimmed);
            }
        }
        boolean allowSingle = getBool(p, KEY_ALLOW_SINGLE_CORE_SUPPRESS, false);
        String ackHash = p.getProperty(KEY_ACK_DIAG_HASH, "").trim();
        return new DiagPrefs(suppressed, allowSingle, ackHash);
    }

    static boolean saveUserPrefs(UserPrefs prefs) {
        DiagPrefs existingDiag = loadDiagPrefs();
        return writeCombinedPrefs(prefs, existingDiag);
    }

    static boolean saveDiagPrefs(DiagPrefs diagPrefs) {
        UserPrefs existingUser = loadUserPrefs();
        return writeCombinedPrefs(existingUser, diagPrefs);
    }

    private static boolean writeCombinedPrefs(UserPrefs prefs, DiagPrefs diagPrefs) {
        StringBuilder sb = new StringBuilder(1280);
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
        sb.append("# Core combat optimizations (16 default-on patches)\n");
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
        sb.append("# Mod profiler (0.98a-RC8 only; skipped on 0.98.5a-RC10; default off)\n");
        sb.append(MOD_PROFILER_KEY).append('=').append(prefs.diagnosticsEnabled).append('\n');
        if (diagPrefs != null) {
            boolean hasAnyDiag = !diagPrefs.suppressedHulls.isEmpty()
                || diagPrefs.allowSingleCoreSuppress
                || !diagPrefs.ackDiagHash.isEmpty();
            if (hasAnyDiag) {
                sb.append('\n');
                sb.append("# In-memory ship spawn suppression & diagnostic ack (zero 3P mod file edits)\n");
                if (!diagPrefs.suppressedHulls.isEmpty()) {
                    sb.append(KEY_SUPPRESSED_HULLS).append('=')
                      .append(String.join(",", diagPrefs.suppressedHulls)).append('\n');
                }
                if (diagPrefs.allowSingleCoreSuppress) {
                    sb.append(KEY_ALLOW_SINGLE_CORE_SUPPRESS).append("=true\n");
                }
                if (!diagPrefs.ackDiagHash.isEmpty()) {
                    sb.append(KEY_ACK_DIAG_HASH).append('=').append(diagPrefs.ackDiagHash).append('\n');
                }
            }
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
