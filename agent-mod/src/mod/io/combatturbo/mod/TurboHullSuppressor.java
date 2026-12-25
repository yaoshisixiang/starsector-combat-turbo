package io.combatturbo.mod;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.ModSpecAPI;
import com.fs.starfarer.api.campaign.CampaignFleetAPI;
import com.fs.starfarer.api.campaign.FactionAPI;
import com.fs.starfarer.api.campaign.SectorAPI;
import com.fs.starfarer.api.combat.ShipAPI;
import com.fs.starfarer.api.combat.ShipHullSpecAPI;
import com.fs.starfarer.api.combat.ShipSystemSpecAPI;
import com.fs.starfarer.api.fleet.FleetMemberAPI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Pure Starsector API ship compatibility classifier and reversible in-memory spawn suppressor.
 * Zero reflection, zero ClassLoader calls, zero third-party mod file edits.
 * All user preferences persist only in saves/common/combat_turbo_user.properties.
 */
final class TurboHullSuppressor {
    private static final String VANILLA_MOTE_SCRIPT = "com.fs.starfarer.api.impl.combat.MoteControlScript";
    private static final String[] PROTECTED_TAGS = {"story", "unique", "restricted", "no_drop", "boss"};

    enum HullTier {
        RED_ERROR,
        YELLOW_SINGLECORE,
        GREEN_MULTICORE
    }

    static final class HullEntry {
        final String hullId;
        final String name;
        final String hullSize;
        final String modId;
        final String modName;
        final String spriteName;
        final HullTier tier;
        final String reason;
        final String protectedReason;
        final ShipHullSpecAPI spec;

        HullEntry(
            String hullId,
            String name,
            String hullSize,
            String modId,
            String modName,
            String spriteName,
            HullTier tier,
            String reason,
            String protectedReason,
            ShipHullSpecAPI spec
        ) {
            this.hullId = hullId;
            this.name = name;
            this.hullSize = hullSize;
            this.modId = modId;
            this.modName = modName;
            this.spriteName = spriteName;
            this.tier = tier;
            this.reason = reason;
            this.protectedReason = protectedReason == null ? "" : protectedReason;
            this.spec = spec;
        }

        boolean isProtected() {
            return !protectedReason.isEmpty();
        }
    }

    static final class ScanSummary {
        final List<HullEntry> entries;
        final int redCount;
        final int yellowCount;
        final int greenCount;
        final List<String> brokenHullIds;

        ScanSummary(List<HullEntry> entries, int redCount, int yellowCount, int greenCount, List<String> brokenHullIds) {
            this.entries = entries;
            this.redCount = redCount;
            this.yellowCount = yellowCount;
            this.greenCount = greenCount;
            this.brokenHullIds = brokenHullIds;
        }
    }

    private static final class FactionPoolSnapshot {
        final Set<String> known;
        final Set<String> alwaysKnown;
        final Set<String> priority;

        FactionPoolSnapshot(FactionAPI faction) {
            this.known = copySet(faction.getKnownShips());
            this.alwaysKnown = copySet(faction.getAlwaysKnownShips());
            this.priority = copySet(faction.getPriorityShips());
        }

        private static Set<String> copySet(Set<String> s) {
            return s == null ? null : new HashSet<>(s);
        }
    }

    private static final class SectorSnapshot {
        final Map<FactionAPI, FactionPoolSnapshot> factions = new LinkedHashMap<>();
        final Map<String, Boolean> originalHideInCodex = new HashMap<>();
    }

    // Keyed weakly by SectorAPI so snapshots never leak across sector reloads.
    private static final WeakHashMap<Object, SectorSnapshot> SECTOR_SNAPSHOTS = new WeakHashMap<>();

    // Cached startup scan result (updated on application load and refreshed when opening the dialog).
    private static volatile ScanSummary lastStartupScan = null;

    private TurboHullSuppressor() {}

    static ScanSummary getLastStartupScan() {
        return lastStartupScan;
    }

    static ScanSummary runStartupSelfTest() {
        List<TurboStateBridge.ErrorHull> runtimeErrors = TurboStateBridge.readErrorHulls();
        ScanSummary summary = scanAllHulls(runtimeErrors, false);
        lastStartupScan = summary;
        return summary;
    }

    static ScanSummary scanAllHulls(List<TurboStateBridge.ErrorHull> runtimeErrors, boolean cjk) {
        Map<String, TurboStateBridge.ErrorHull> errorMap = new HashMap<>();
        if (runtimeErrors != null) {
            for (TurboStateBridge.ErrorHull e : runtimeErrors) {
                if (e != null && !e.hullId.isEmpty()) {
                    errorMap.putIfAbsent(e.hullId, e);
                }
            }
        }

        Set<String> playerOwned = collectPlayerOwnedHullIds();
        List<ShipHullSpecAPI> specs;
        try {
            specs = Global.getSettings().getAllShipHullSpecs();
        } catch (RuntimeException | LinkageError e) {
            specs = Collections.emptyList();
        }

        List<HullEntry> entries = new ArrayList<>();
        List<String> brokenIds = new ArrayList<>();
        int red = 0, yellow = 0, green = 0;

        if (specs != null) {
            for (ShipHullSpecAPI spec : specs) {
                if (spec == null) continue;
                try {
                    ShipAPI.HullSize size = spec.getHullSize();
                    if (size == ShipAPI.HullSize.FIGHTER) continue;
                    String hullId = safeStr(spec.getHullId());
                    if (hullId.isEmpty()) continue;

                    String name = safeStr(spec.getHullName());
                    if (name.isEmpty()) name = hullId;
                    String sizeLabel = size == null ? "DEFAULT" : size.name();
                    ModSpecAPI mod = spec.getSourceMod();
                    String modId = mod == null ? "starsector-core" : safeStr(mod.getId());
                    String modName = mod == null
                        ? (cjk ? "原版 (starsector-core)" : "Vanilla (starsector-core)")
                        : (safeStr(mod.getName()).isEmpty() ? modId : safeStr(mod.getName()));
                    String spriteName = safeStr(spec.getSpriteName());

                    HullTier tier;
                    String reason;
                    TurboStateBridge.ErrorHull rtErr = errorMap.get(hullId);
                    if (rtErr != null) {
                        tier = HullTier.RED_ERROR;
                        reason = cjk
                            ? ("运行期异常已隔离: " + rtErr.exceptionName + (rtErr.message.isEmpty() ? "" : " (" + rtErr.message + ")"))
                            : ("Runtime error isolated: " + rtErr.exceptionName + (rtErr.message.isEmpty() ? "" : " (" + rtErr.message + ")"));
                        brokenIds.add(hullId);
                    } else {
                        String sysId = safeStr(spec.getShipSystemId());
                        ShipSystemSpecAPI sysSpec = null;
                        boolean missingSysSpec = false;
                        if (!sysId.isEmpty()) {
                            try {
                                sysSpec = Global.getSettings().getShipSystemSpec(sysId);
                            } catch (RuntimeException | LinkageError e) {
                                missingSysSpec = true;
                            }
                            if (sysSpec == null) missingSysSpec = true;
                        }
                        if (missingSysSpec) {
                            tier = HullTier.RED_ERROR;
                            reason = cjk
                                ? ("缺失战术系统定义: " + sysId)
                                : ("Missing ship system spec: " + sysId);
                            brokenIds.add(hullId);
                        } else if (isPhaseHull(spec)) {
                            tier = HullTier.YELLOW_SINGLECORE;
                            reason = cjk ? "单核加速 (相位舰系统)" : "Single-core (phase system)";
                        } else if (isStationOrModule(spec)) {
                            tier = HullTier.YELLOW_SINGLECORE;
                            reason = cjk ? "单核加速 (多模块/空间站)" : "Single-core (station/module)";
                        } else if (hasNonVanillaSystemScript(sysSpec)) {
                            tier = HullTier.YELLOW_SINGLECORE;
                            reason = hasMoteSystemScript(sysSpec)
                                ? (cjk ? "单核加速 (共享数据战术系统)" : "Single-core (shared-data system)")
                                : (cjk ? "单核加速 (自定义战术系统)" : "Single-core (custom ship system)");
                        } else {
                            tier = HullTier.GREEN_MULTICORE;
                            reason = cjk ? "多核并行" : "Multi-core parallel";
                        }
                    }

                    boolean origHidden = wasOriginallyHiddenInCodex(spec);
                    String protReason = computeProtectedReason(spec, mod, origHidden, playerOwned, cjk);

                    if (tier == HullTier.RED_ERROR) red++;
                    else if (tier == HullTier.YELLOW_SINGLECORE) yellow++;
                    else green++;

                    entries.add(new HullEntry(
                        hullId, name, sizeLabel, modId, modName, spriteName, tier, reason, protReason, spec
                    ));
                } catch (Throwable ignored) {
                    // Never allow a single malformed spec to abort startup or inspector rendering.
                }
            }
        }

        entries.sort(Comparator
            .comparing((HullEntry e) -> e.tier.ordinal())
            .thenComparing(e -> e.modName.toLowerCase(Locale.ROOT))
            .thenComparing(e -> e.name.toLowerCase(Locale.ROOT))
            .thenComparing(e -> e.hullId));

        return new ScanSummary(entries, red, yellow, green, brokenIds);
    }

    private static boolean isPhaseHull(ShipHullSpecAPI spec) {
        if (spec.isPhase()) return true;
        EnumSet<ShipHullSpecAPI.ShipTypeHints> hints = spec.getHints();
        return hints != null && hints.contains(ShipHullSpecAPI.ShipTypeHints.PHASE);
    }

    private static boolean isStationOrModule(ShipHullSpecAPI spec) {
        EnumSet<ShipHullSpecAPI.ShipTypeHints> hints = spec.getHints();
        return hints != null && (
            hints.contains(ShipHullSpecAPI.ShipTypeHints.STATION)
                || hints.contains(ShipHullSpecAPI.ShipTypeHints.MODULE)
        );
    }

    private static boolean hasMoteSystemScript(ShipSystemSpecAPI sysSpec) {
        if (sysSpec == null) return false;
        String statsCls = safeStr(sysSpec.getStatsScriptClassName());
        return VANILLA_MOTE_SCRIPT.equals(statsCls);
    }

    private static boolean hasNonVanillaSystemScript(ShipSystemSpecAPI sysSpec) {
        if (sysSpec == null) return false;
        String statsCls = safeStr(sysSpec.getStatsScriptClassName());
        if (!statsCls.isEmpty()) {
            if (VANILLA_MOTE_SCRIPT.equals(statsCls)) return true;
            if (!statsCls.startsWith("com.fs.starfarer.")) return true;
        }
        String aiCls = safeStr(sysSpec.getAIScriptClassName());
        if (!aiCls.isEmpty() && !aiCls.startsWith("com.fs.starfarer.")) return true;
        return false;
    }

    private static boolean wasOriginallyHiddenInCodex(ShipHullSpecAPI spec) {
        SectorAPI sector = safeSector();
        if (sector != null) {
            SectorSnapshot snap;
            synchronized (SECTOR_SNAPSHOTS) {
                snap = SECTOR_SNAPSHOTS.get(sector);
            }
            if (snap != null) {
                Boolean orig = snap.originalHideInCodex.get(safeStr(spec.getHullId()));
                if (orig != null) return orig;
            }
        }
        EnumSet<ShipHullSpecAPI.ShipTypeHints> hints = spec.getHints();
        return hints != null && hints.contains(ShipHullSpecAPI.ShipTypeHints.HIDE_IN_CODEX);
    }

    static String computeProtectedReason(
        ShipHullSpecAPI spec,
        ModSpecAPI mod,
        boolean originallyHiddenInCodex,
        Set<String> playerOwned,
        boolean cjk
    ) {
        if (mod == null) {
            return cjk ? "原版基础舰船受保护" : "Vanilla hull protected";
        }
        String hullId = safeStr(spec.getHullId());
        if (playerOwned != null && playerOwned.contains(hullId)) {
            return cjk ? "玩家当前舰队拥有" : "Owned in player fleet";
        }
        EnumSet<ShipHullSpecAPI.ShipTypeHints> hints = spec.getHints();
        if (hints != null) {
            if (hints.contains(ShipHullSpecAPI.ShipTypeHints.STATION)) {
                return cjk ? "空间站受保护" : "Station protected";
            }
            if (hints.contains(ShipHullSpecAPI.ShipTypeHints.UNBOARDABLE)) {
                return cjk ? "不可缴获/特殊舰船" : "Unboardable/special hull";
            }
            if (originallyHiddenInCodex) {
                return cjk ? "隐藏剧情/Boss舰船" : "Hidden story/boss hull";
            }
        }
        Set<String> tags = spec.getTags();
        if (tags != null) {
            for (String tag : tags) {
                if (tag == null) continue;
                String lower = tag.toLowerCase(Locale.ROOT);
                for (String pt : PROTECTED_TAGS) {
                    if (lower.contains(pt)) {
                        return cjk ? ("保护标签: " + tag) : ("Protected tag: " + tag);
                    }
                }
            }
        }
        return "";
    }

    private static Set<String> collectPlayerOwnedHullIds() {
        Set<String> owned = new HashSet<>();
        try {
            SectorAPI sector = safeSector();
            if (sector == null) return owned;
            CampaignFleetAPI fleet = sector.getPlayerFleet();
            if (fleet == null || fleet.getFleetData() == null) return owned;
            List<FleetMemberAPI> members = fleet.getFleetData().getMembersListCopy();
            if (members == null) return owned;
            for (FleetMemberAPI m : members) {
                if (m == null) continue;
                String id = safeStr(m.getHullId());
                if (!id.isEmpty()) owned.add(id);
            }
        } catch (RuntimeException | LinkageError ignored) {}
        return owned;
    }

    /**
     * Applies reversible in-memory spawn suppression to all factions in the active sector.
     * Existing spawned ships in fleets are never touched.
     * Returns the number of hulls actively suppressed.
     */
    static int applySuppressionToSector(Set<String> requestedSuppressedHulls, List<HullEntry> entries) {
        SectorAPI sector = safeSector();
        if (sector == null) return 0;

        SectorSnapshot snap;
        synchronized (SECTOR_SNAPSHOTS) {
            snap = SECTOR_SNAPSHOTS.get(sector);
            if (snap == null) {
                snap = captureSectorSnapshot(sector, entries);
                SECTOR_SNAPSHOTS.put(sector, snap);
            }
        }

        // 1. Restore every faction's original ship pools from the sector snapshot.
        for (Map.Entry<FactionAPI, FactionPoolSnapshot> fe : snap.factions.entrySet()) {
            FactionAPI faction = fe.getKey();
            FactionPoolSnapshot pool = fe.getValue();
            restoreSet(faction.getKnownShips(), pool.known);
            restoreSet(faction.getAlwaysKnownShips(), pool.alwaysKnown);
            restoreSet(faction.getPriorityShips(), pool.priority);
        }

        // 2. Restore original HIDE_IN_CODEX hint on every scanned hull spec.
        Map<String, ShipHullSpecAPI> specById = new HashMap<>();
        if (entries != null) {
            for (HullEntry e : entries) {
                if (e.spec == null) continue;
                specById.put(e.hullId, e.spec);
                EnumSet<ShipHullSpecAPI.ShipTypeHints> hints = e.spec.getHints();
                if (hints != null) {
                    boolean origHidden = Boolean.TRUE.equals(snap.originalHideInCodex.get(e.hullId));
                    if (origHidden) hints.add(ShipHullSpecAPI.ShipTypeHints.HIDE_IN_CODEX);
                    else hints.remove(ShipHullSpecAPI.ShipTypeHints.HIDE_IN_CODEX);
                }
            }
        }

        if (requestedSuppressedHulls == null || requestedSuppressedHulls.isEmpty()) {
            return 0;
        }

        // 3. Build effective suppression set excluding any protected hull.
        Set<String> playerOwned = collectPlayerOwnedHullIds();
        Set<String> effective = new LinkedHashSet<>();
        for (String hullId : requestedSuppressedHulls) {
            if (hullId == null || hullId.isBlank()) continue;
            ShipHullSpecAPI spec = specById.get(hullId);
            if (spec != null) {
                boolean origHidden = Boolean.TRUE.equals(snap.originalHideInCodex.get(hullId));
                if (!computeProtectedReason(spec, spec.getSourceMod(), origHidden, playerOwned, false).isEmpty()) {
                    continue;
                }
            }
            effective.add(hullId);
        }
        if (effective.isEmpty()) return 0;

        // 4. Remove effective suppressed hulls from all factions and hide in codex (in-memory only).
        for (FactionAPI faction : snap.factions.keySet()) {
            removeAllSafe(faction.getKnownShips(), effective);
            removeAllSafe(faction.getAlwaysKnownShips(), effective);
            removeAllSafe(faction.getPriorityShips(), effective);
        }
        for (String hullId : effective) {
            ShipHullSpecAPI spec = specById.get(hullId);
            if (spec != null) {
                EnumSet<ShipHullSpecAPI.ShipTypeHints> hints = spec.getHints();
                if (hints != null) hints.add(ShipHullSpecAPI.ShipTypeHints.HIDE_IN_CODEX);
            }
        }
        return effective.size();
    }

    private static SectorSnapshot captureSectorSnapshot(SectorAPI sector, List<HullEntry> entries) {
        SectorSnapshot snap = new SectorSnapshot();
        try {
            List<FactionAPI> factions = sector.getAllFactions();
            if (factions != null) {
                for (FactionAPI f : factions) {
                    if (f != null) snap.factions.put(f, new FactionPoolSnapshot(f));
                }
            }
        } catch (RuntimeException | LinkageError ignored) {}
        if (entries != null) {
            for (HullEntry e : entries) {
                if (e.spec == null) continue;
                EnumSet<ShipHullSpecAPI.ShipTypeHints> hints = e.spec.getHints();
                boolean hidden = hints != null && hints.contains(ShipHullSpecAPI.ShipTypeHints.HIDE_IN_CODEX);
                snap.originalHideInCodex.put(e.hullId, hidden);
            }
        }
        return snap;
    }

    private static void restoreSet(Set<String> live, Set<String> backup) {
        if (live == null || backup == null) return;
        try {
            live.clear();
            live.addAll(backup);
        } catch (RuntimeException ignored) {}
    }

    private static void removeAllSafe(Set<String> live, Set<String> toRemove) {
        if (live == null || toRemove.isEmpty()) return;
        try {
            live.removeAll(toRemove);
        } catch (RuntimeException ignored) {}
    }

    private static SectorAPI safeSector() {
        try {
            return Global.getSector();
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    private static String safeStr(String s) {
        return s == null ? "" : s.trim();
    }

    static void clearSnapshotsForTest() {
        synchronized (SECTOR_SNAPSHOTS) {
            SECTOR_SNAPSHOTS.clear();
        }
    }
}
