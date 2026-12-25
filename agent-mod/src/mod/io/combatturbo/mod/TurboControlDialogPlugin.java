package io.combatturbo.mod;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.BaseCustomUIPanelPlugin;
import com.fs.starfarer.api.campaign.CustomUIPanelPlugin;
import com.fs.starfarer.api.campaign.CustomVisualDialogDelegate;
import com.fs.starfarer.api.campaign.InteractionDialogAPI;
import com.fs.starfarer.api.campaign.InteractionDialogPlugin;
import com.fs.starfarer.api.campaign.rules.MemoryAPI;
import com.fs.starfarer.api.combat.EngagementResultAPI;
import com.fs.starfarer.api.input.InputEventAPI;
import com.fs.starfarer.api.ui.Alignment;
import com.fs.starfarer.api.ui.ButtonAPI;
import com.fs.starfarer.api.ui.CutStyle;
import com.fs.starfarer.api.ui.CustomPanelAPI;
import com.fs.starfarer.api.ui.PositionAPI;
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.util.Misc;
import java.awt.Color;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.lwjgl.input.Keyboard;

/**
 * Campaign-side native control panel opened via Ctrl + Shift + F7.
 * Uses only Starsector APIs present in both 0.98a-RC8 and 0.98.5a-RC10.
 * Zero reflection, zero third-party mod file modifications.
 */
final class TurboControlDialogPlugin implements InteractionDialogPlugin {
    static final int TAB_OVERVIEW = 0;
    static final int TAB_HULLS = 1;

    private static final int FILTER_ALL = 0;
    private static final int FILTER_RED = 1;
    private static final int FILTER_YELLOW = 2;
    private static final int FILTER_GREEN = 3;
    private static final int FILTER_SUPPRESSED = 4;

    private static final int PAGE_SIZE = 80;

    private static final String BTN_TAB_OVERVIEW = "TAB_OVERVIEW";
    private static final String BTN_TAB_HULLS = "TAB_HULLS";
    private static final String BTN_TOGGLE_AI = "TOGGLE_AI_LIVE";
    private static final String BTN_SAVE = "SAVE";
    private static final String BTN_RESET = "RESET";
    private static final String BTN_DUMP = "DUMP";
    private static final String BTN_CLOSE = "CLOSE";

    private static final String BTN_FILTER_ALL = "FILTER_ALL";
    private static final String BTN_FILTER_RED = "FILTER_RED";
    private static final String BTN_FILTER_YELLOW = "FILTER_YELLOW";
    private static final String BTN_FILTER_GREEN = "FILTER_GREEN";
    private static final String BTN_FILTER_SUPP = "FILTER_SUPPRESSED";
    private static final String BTN_PAGE_PREV = "PAGE_PREV";
    private static final String BTN_PAGE_NEXT = "PAGE_NEXT";
    private static final String BTN_REFRESH_HULLS = "REFRESH_HULLS";
    private static final String BTN_UNLOCK_PROMPT = "UNLOCK_SINGLE_CORE_PROMPT";
    private static final String BTN_UNLOCK_CONFIRM = "UNLOCK_SINGLE_CORE_CONFIRM";
    private static final String BTN_UNLOCK_CANCEL = "UNLOCK_SINGLE_CORE_CANCEL";
    private static final String BTN_LOCK_SINGLE_CORE = "LOCK_SINGLE_CORE";
    private static final String PREFIX_SUPPRESS = "SUPPRESS:";

    private static volatile boolean open = false;

    private final int initialTab;

    TurboControlDialogPlugin() {
        this(TAB_OVERVIEW);
    }

    TurboControlDialogPlugin(int initialTab) {
        this.initialTab = initialTab;
    }

    static boolean isOpen() {
        return open;
    }

    @Override
    public void init(InteractionDialogAPI dialog) {
        open = true;
        float w = Math.min(820f, Math.max(600f, Global.getSettings().getScreenWidth() * 0.82f));
        float h = Math.min(660f, Math.max(500f, Global.getSettings().getScreenHeight() * 0.84f));
        dialog.showCustomVisualDialog(w, h, new PanelDelegate(dialog, w, h, initialTab));
    }

    @Override public void optionSelected(String optionText, Object optionData) {}
    @Override public void optionMousedOver(String optionText, Object optionData) {}
    @Override public void advance(float amount) {}
    @Override public void backFromEngagement(EngagementResultAPI result) {}
    @Override public Object getContext() { return null; }
    @Override public Map<String, MemoryAPI> getMemoryMap() { return null; }

    private static final class PanelDelegate implements CustomVisualDialogDelegate {
        private final InteractionDialogAPI dialog;
        private final float width;
        private final float height;
        private final boolean cjk;
        private final PanelPlugin plugin;

        private CustomPanelAPI root;
        private DialogCallbacks callbacks;
        private TooltipMakerAPI headerEl;
        private TooltipMakerAPI scrollEl;
        private TooltipMakerAPI footerEl;

        private ButtonAPI chkMaster;
        private ButtonAPI chkAi;
        private ButtonAPI chkCombat;
        private ButtonAPI chkCampaign;
        private ButtonAPI chkDiag;

        private TurboStateBridge.UserPrefs draftPrefs;
        private TurboStateBridge.DiagPrefs diagPrefs;
        private TurboHullSuppressor.ScanSummary hullScan;

        private int activeTab;
        private int filterMode = FILTER_ALL;
        private int page = 0;
        private boolean confirmUnlockPending = false;

        private String feedbackMsg = "";
        private Color feedbackColor = Misc.getHighlightColor();

        PanelDelegate(InteractionDialogAPI dialog, float width, float height, int initialTab) {
            this.dialog = dialog;
            this.width = width;
            this.height = height;
            this.cjk = TurboStateBridge.isCjk();
            this.activeTab = initialTab;
            this.plugin = new PanelPlugin(this);
        }

        @Override
        public void init(CustomPanelAPI panel, DialogCallbacks callbacks) {
            this.root = panel;
            this.callbacks = callbacks;
            this.draftPrefs = TurboStateBridge.loadUserPrefs();
            this.diagPrefs = TurboStateBridge.loadDiagPrefs();
            if (activeTab == TAB_HULLS) {
                refreshHulls();
            }
            rebuild();
        }

        private void refreshHulls() {
            this.hullScan = TurboHullSuppressor.scanAllHulls(TurboStateBridge.readErrorHulls(), cjk);
        }

        @Override
        public CustomUIPanelPlugin getCustomPanelPlugin() {
            return plugin;
        }

        @Override
        public float getNoiseAlpha() {
            return 0.35f;
        }

        @Override
        public void advance(float amount) {}

        @Override
        public void reportDismissed(int option) {
            open = false;
            try {
                dialog.dismiss();
            } catch (RuntimeException ignored) {}
        }

        private void captureCheckboxes() {
            if (chkMaster == null) return;
            draftPrefs = new TurboStateBridge.UserPrefs(
                chkMaster.isChecked(),
                chkAi.isChecked(),
                chkCombat.isChecked(),
                chkCampaign.isChecked(),
                chkDiag.isChecked()
            );
        }

        private void rebuild() {
            if (root == null) return;
            if (headerEl != null) root.removeComponent(headerEl);
            if (scrollEl != null) root.removeComponent(scrollEl);
            if (footerEl != null) root.removeComponent(footerEl);

            Color base = Misc.getBasePlayerColor();
            Color dark = Misc.getDarkPlayerColor();
            Color gray = Misc.getGrayColor();
            Color hl = Misc.getHighlightColor();
            float innerW = width - 20f;

            // Header with tabs
            headerEl = root.createUIElement(innerW, 64f, false);
            String title = cjk
                ? "多核无损性能优化 · 控制面板  [Ctrl+Shift+F7]"
                : "Starsector Multicore Optimizer  [Ctrl+Shift+F7]";
            headerEl.addSectionHeading(title, base, dark, Alignment.MID, 4f);

            ButtonAPI bTabOverview = headerEl.addButton(
                cjk ? "运行总览与开关" : "Overview & Switches",
                BTN_TAB_OVERVIEW,
                activeTab == TAB_OVERVIEW ? hl : base, dark, Alignment.MID, CutStyle.ALL, 190f, 22f, 4f
            );
            ButtonAPI bTabHulls = headerEl.addButton(
                cjk ? "舰船多核图鉴与隔离" : "Ship Inspector & Isolation",
                BTN_TAB_HULLS,
                activeTab == TAB_HULLS ? hl : base, dark, Alignment.MID, CutStyle.ALL, 210f, 22f, 0f
            );
            bTabHulls.getPosition().rightOfMid(bTabOverview, 10f);
            root.addUIElement(headerEl).inTL(10f, 6f);

            // Body
            float bodyH = height - 146f;
            scrollEl = root.createUIElement(innerW, bodyH, true);
            if (activeTab == TAB_OVERVIEW) {
                buildOverviewTab(scrollEl, innerW);
            } else {
                if (hullScan == null) refreshHulls();
                buildHullInspectorTab(scrollEl, innerW);
            }
            root.addUIElement(scrollEl).inTL(10f, 70f);

            // Footer
            footerEl = root.createUIElement(innerW, 64f, false);
            if (!feedbackMsg.isEmpty()) {
                footerEl.addPara(feedbackMsg, feedbackColor, 2f);
            } else {
                String hint = cjk
                    ? "提示：大地图按 Ctrl+Shift+F7 开关此面板，按 ESC 关闭；设置保存在 saves/common，零修改第三方 Mod 文件。"
                    : "Tip: Press Ctrl+Shift+F7 to toggle, ESC to close. Settings persist in saves/common (zero 3P mod file edits).";
                footerEl.addPara(hint, gray, 2f);
            }

            float btnH = 26f;
            float gap = 10f;
            ButtonAPI bSave = footerEl.addButton(
                cjk ? "保存设置" : "Save Settings", BTN_SAVE, base, dark, Alignment.MID, CutStyle.ALL, 130f, btnH, 6f
            );
            ButtonAPI bReset = footerEl.addButton(
                cjk ? "恢复默认" : "Reset Defaults", BTN_RESET, base, dark, Alignment.MID, CutStyle.ALL, 130f, btnH, 0f
            );
            ButtonAPI bDump = footerEl.addButton(
                cjk ? "写入诊断日志" : "Dump Diagnostics", BTN_DUMP, base, dark, Alignment.MID, CutStyle.ALL, 145f, btnH, 0f
            );
            ButtonAPI bClose = footerEl.addButton(
                cjk ? "关闭 (ESC)" : "Close (ESC)", BTN_CLOSE, base, dark, Alignment.MID, CutStyle.ALL, 115f, btnH, 0f
            );
            bClose.setShortcut(Keyboard.KEY_ESCAPE, false);

            PositionAPI pSave = bSave.getPosition();
            pSave.setYAlignOffset(0f);
            bReset.getPosition().rightOfMid(bSave, gap);
            bDump.getPosition().rightOfMid(bReset, gap);
            bClose.getPosition().rightOfMid(bDump, gap);
            root.addUIElement(footerEl).inBL(10f, 8f);
        }

        private void buildOverviewTab(TooltipMakerAPI el, float innerW) {
            TurboStateBridge.Status st = TurboStateBridge.readStatus();
            Color base = Misc.getBasePlayerColor();
            Color dark = Misc.getDarkPlayerColor();
            Color gray = Misc.getGrayColor();
            Color pos = Misc.getPositiveHighlightColor();
            Color neg = Misc.getNegativeHighlightColor();
            Color hl = Misc.getHighlightColor();

            String statusHeading = cjk ? "运行状态（只读）" : "Runtime Status (Read-Only)";
            el.addSectionHeading(statusHeading, base, dark, Alignment.LMID, 2f);

            if (st.active) {
                String verLabel = st.version.isEmpty() ? "" : (" v" + st.version);
                el.addPara(
                    cjk ? ("Agent 状态：已挂载激活" + verLabel) : ("Agent Status: ACTIVE" + verLabel),
                    4f, pos, st.version.isEmpty() ? "ACTIVE" : ("v" + st.version)
                );
            } else {
                String reason = st.inactiveReason == null ? "unknown" : st.inactiveReason;
                el.addPara(
                    cjk
                        ? ("引擎优化模块：未启用（" + reason + "）。请双击模组目录中的 install.bat 一键启用后重启游戏。")
                        : ("Agent Status: INACTIVE (" + reason + "). Double-click install.bat in the mod folder and restart."),
                    4f, neg, cjk ? "未挂载" : "INACTIVE"
                );
            }

            String patchLine = cjk
                ? String.format("补丁统计：已生效 %d / 已关闭 %d / 跳过 %d / 失败 %d",
                    st.applied, st.disabled, st.skipped, st.failed)
                : String.format("Patches: Applied %d / Disabled %d / Skipped %d / Failed %d",
                    st.applied, st.disabled, st.skipped, st.failed);
            Color patchColor = (st.skipped > 0 || st.failed > 0) ? neg : (st.active ? pos : gray);
            el.addPara(patchLine, patchColor, 3f);

            List<TurboStateBridge.ModConflict> conflicts = TurboStateBridge.readModConflicts();
            if (!conflicts.isEmpty()) {
                el.addPara(
                    cjk ? ("底层全局冲突：" + conflicts.size() + " 项（无法单船隔离，详见 logs/combat-turbo.log）")
                        : ("Global Mod Conflicts: " + conflicts.size() + " (cannot isolate per-ship; see logs/combat-turbo.log)"),
                    neg, 3f
                );
            }

            if (st.active && st.cflhStrictDotted) {
                String jv = System.getProperty("java.version", "");
                String warnText = cjk
                    ? ("Java 版本保护：当前 JVM（" + (jv.isEmpty() ? "严格校验模式" : ("Java " + jv))
                        + "）对 -javaagent 强制校验原版混淆字段名，已自动跳过含点号的核心类以防止崩溃。如需启用全部优化（含 6 核 AI 并行），请使用 Java 17 / 21 / 23 / 24。")
                    : ("Java Guard: This JVM (" + (jv.isEmpty() ? "strict CFLH mode" : ("Java " + jv))
                        + ") strictly enforces field/method name verification for -javaagent; dotted obfuscated core classes were skipped safely to prevent crashes. Use Java 17 / 21 / 23 / 24 for full patches.");
                el.addPara(warnText, neg, 3f);
            }

            String aiText;
            Color aiColor;
            if (!st.active || !st.aiRequested) {
                aiText = cjk ? "多核 AI 调度器：未启用（单线程原版路径）" : "Multi-core AI Scheduler: Disabled (owner thread only)";
                aiColor = gray;
            } else if (st.aiTrippedCount > 0) {
                String detail = st.aiLastTrip.isEmpty() ? "" : (" - " + st.aiLastTrip);
                aiText = cjk
                    ? ("多核 AI 调度器：已熔断 " + st.aiTrippedCount + " 次（已自动回退主线程）" + detail)
                    : ("Multi-core AI Scheduler: Tripped " + st.aiTrippedCount + " time(s) (safe fallback)" + detail);
                aiColor = neg;
            } else if (st.aiPaused) {
                aiText = cjk
                    ? ("多核 AI 调度器：实时暂停中（配置线程数 " + st.aiWorkers + "）")
                    : ("Multi-core AI Scheduler: LIVE PAUSED (" + st.aiWorkers + " configured workers)");
                aiColor = hl;
            } else {
                aiText = cjk
                    ? ("多核 AI 调度器：运行中（" + st.aiWorkers + " 工作线程，零熔断）")
                    : ("Multi-core AI Scheduler: Running (" + st.aiWorkers + " worker threads, 0 trips)");
                aiColor = pos;
            }
            el.addPara(aiText, aiColor, 3f);

            String cfgLine = cjk
                ? ("配置来源：" + (st.userConfigLoaded ? ("已加载用户覆盖 " + st.userConfigPath) : "模组内置默认配置"))
                : ("Config Source: " + (st.userConfigLoaded ? ("User override loaded (" + st.userConfigPath + ")") : "Built-in mod defaults"));
            el.addPara(cfgLine, gray, 3f);

            if (!st.configWarning.isEmpty()) {
                el.addPara((cjk ? "配置警告：" : "Config Warning: ") + st.configWarning, neg, 3f);
            }

            if (st.active && st.aiRequested) {
                String toggleLabel = st.aiPaused
                    ? (cjk ? "立即恢复多核 AI 并行（免重启）" : "Resume Multi-core AI Now (No Restart)")
                    : (cjk ? "立即暂停多核 AI 并行（免重启）" : "Pause Multi-core AI Now (No Restart)");
                ButtonAPI toggleBtn = el.addButton(
                    toggleLabel, BTN_TOGGLE_AI, base, dark, Alignment.MID, CutStyle.ALL, 300f, 24f, 6f
                );
                toggleBtn.setEnabled(true);
            }

            el.addSpacer(8f);
            el.addSectionHeading(
                cjk ? "配置分组开关（保存后需重启游戏生效）" : "Feature Groups (Restart Required After Save)",
                base, dark, Alignment.LMID, 4f
            );

            float chkW = innerW - 28f;
            chkMaster = addOption(
                el, chkW, draftPrefs.masterEnabled, "OPT_MASTER",
                cjk ? "启用性能优化总开关" : "Enable Optimizer (Master Switch)",
                cjk ? "关闭后下次启动保留全部原版代码，不执行任何字节码补丁。" : "Turns off all bytecode patches on next launch while keeping the mod loaded."
            );
            chkAi = addOption(
                el, chkW, draftPrefs.aiParallelEnabled, "OPT_AI",
                cjk ? "多核原版战斗 AI 并行调度（含全部 12 项并发保护）" : "Multi-core Vanilla Combat AI (+ 12 concurrency guards)",
                cjk ? "不削减 AI 思考频率、不改变军官性格；若与 AI Tweaks 混装建议开启仅玩家辅助。" : "Zero AI throttling and full officer personality fidelity; coexists safely with mods."
            );
            chkCombat = addOption(
                el, chkW, draftPrefs.combatCoreEnabled, "OPT_COMBAT",
                cjk ? "战斗核心无损优化组（16 项默认补丁）" : "Core Combat Optimizations (16 default-on patches)",
                cjk ? "涵盖碰撞网格、战争迷雾缓存、监听筛选、攻击路径、渲染测距与去装箱等。" : "Includes collision grid, FoW cache, listener filter, attack AI fastpath, and boxing fixes."
            );
            chkCampaign = addOption(
                el, chkW, draftPrefs.campaignCoreEnabled, "OPT_CAMPAIGN",
                cjk ? "大地图核心分配优化组（3 项默认补丁）" : "Core Campaign Allocation Optimizations (3 default-on patches)",
                cjk ? "减少市场、实体脚本空集合与内存规则遍历的无用对象分配与 GC 抖动。" : "Eliminates wasted allocations in markets, empty entity scripts, and memory lookups."
            );
            chkDiag = addOption(
                el, chkW, draftPrefs.diagnosticsEnabled, "OPT_DIAG",
                cjk ? "Mod 性能剖析器（仅 0.98a-RC8，默认关闭）" : "Mod Profiler (0.98a-RC8 only, default OFF)",
                cjk ? "启用 Mod 耗时剖析器；0.98.5a 会安全跳过，仅 0.98a-RC8 生效。" : "Enables the Mod profiler; safely skipped on 0.98.5a, active on 0.98a-RC8 only."
            );
        }

        private void buildHullInspectorTab(TooltipMakerAPI el, float innerW) {
            Color base = Misc.getBasePlayerColor();
            Color dark = Misc.getDarkPlayerColor();
            Color gray = Misc.getGrayColor();
            Color pos = Misc.getPositiveHighlightColor();
            Color neg = Misc.getNegativeHighlightColor();
            Color hl = Misc.getHighlightColor();

            el.addSectionHeading(
                cjk ? "舰船多核兼容性图鉴与内存安全隔离（零修改第三方 Mod 文件）"
                    : "Ship Multicore Compatibility & In-Memory Isolation (Zero 3P File Edits)",
                base, dark, Alignment.LMID, 2f
            );

            String summaryLine = cjk
                ? String.format("扫描统计：异常船(红) %d | 单核船(黄) %d | 多核船(绿) %d | 当前已禁刷 %d",
                    hullScan.redCount, hullScan.yellowCount, hullScan.greenCount, diagPrefs.suppressedHulls.size())
                : String.format("Summary: Error(Red) %d | Single-Core(Yellow) %d | Multi-Core(Green) %d | Suppressed %d",
                    hullScan.redCount, hullScan.yellowCount, hullScan.greenCount, diagPrefs.suppressedHulls.size());
            el.addPara(summaryLine, hullScan.redCount > 0 ? hl : pos, 3f);

            // Filter bar
            ButtonAPI fAll = el.addButton(cjk ? "全部" : "All", BTN_FILTER_ALL, filterMode == FILTER_ALL ? hl : base, dark, Alignment.MID, CutStyle.ALL, 74f, 22f, 4f);
            ButtonAPI fRed = el.addButton(cjk ? "异常船" : "Error", BTN_FILTER_RED, filterMode == FILTER_RED ? neg : base, dark, Alignment.MID, CutStyle.ALL, 82f, 22f, 0f);
            ButtonAPI fYel = el.addButton(cjk ? "单核船" : "Single", BTN_FILTER_YELLOW, filterMode == FILTER_YELLOW ? hl : base, dark, Alignment.MID, CutStyle.ALL, 82f, 22f, 0f);
            ButtonAPI fGrn = el.addButton(cjk ? "多核船" : "Multi", BTN_FILTER_GREEN, filterMode == FILTER_GREEN ? pos : base, dark, Alignment.MID, CutStyle.ALL, 82f, 22f, 0f);
            ButtonAPI fSup = el.addButton(cjk ? "已禁刷" : "Suppressed", BTN_FILTER_SUPP, filterMode == FILTER_SUPPRESSED ? hl : base, dark, Alignment.MID, CutStyle.ALL, 96f, 22f, 0f);
            ButtonAPI bRef = el.addButton(cjk ? "重新扫描" : "Rescan", BTN_REFRESH_HULLS, base, dark, Alignment.MID, CutStyle.ALL, 90f, 22f, 0f);
            fRed.getPosition().rightOfMid(fAll, 6f);
            fYel.getPosition().rightOfMid(fRed, 6f);
            fGrn.getPosition().rightOfMid(fYel, 6f);
            fSup.getPosition().rightOfMid(fGrn, 6f);
            bRef.getPosition().rightOfMid(fSup, 10f);

            // Tier 2 double-confirmed unlock toggle for yellow single-core hulls
            el.addSpacer(6f);
            if (!diagPrefs.allowSingleCoreSuppress) {
                if (!confirmUnlockPending) {
                    el.addButton(
                        cjk ? "高级选项：解锁未报错单核船只的禁刷开关"
                            : "Advanced: Unlock Suppression for Non-Error Single-Core Hulls",
                        BTN_UNLOCK_PROMPT, base, dark, Alignment.MID, CutStyle.ALL, Math.min(460f, innerW - 20f), 22f, 2f
                    );
                } else {
                    ButtonAPI bConfirm = el.addButton(
                        cjk ? "确认解锁（风险提示：禁刷正常单核船会导致对应势力缺失主力舰/特色船，单核船本身仅~0.07ms/帧且不报错）"
                            : "Confirm Unlock (Warning: suppressing healthy single-core hulls removes faction ships; ~0.07ms/frame, zero errors)",
                        BTN_UNLOCK_CONFIRM, neg, dark, Alignment.MID, CutStyle.ALL, Math.min(innerW - 105f, 670f), 26f, 2f
                    );
                    ButtonAPI bCancel = el.addButton(
                        cjk ? "取消" : "Cancel",
                        BTN_UNLOCK_CANCEL, base, dark, Alignment.MID, CutStyle.ALL, 76f, 26f, 0f
                    );
                    bCancel.getPosition().rightOfMid(bConfirm, 8f);
                }
            } else {
                el.addPara(
                    cjk ? "高级选项已解锁：未报错单核船只已显示[内存禁刷]按钮（原版/剧情/玩家已拥有舰船仍受硬保护）。"
                        : "Advanced unlocked: non-error single-core hulls can be suppressed in-memory (vanilla/story/owned remain protected).",
                    neg, 2f
                );
                el.addButton(
                    cjk ? "重新锁定单核船只禁刷开关" : "Re-Lock Single-Core Suppression",
                    BTN_LOCK_SINGLE_CORE, base, dark, Alignment.MID, CutStyle.ALL, 250f, 22f, 2f
                );
            }

            List<TurboHullSuppressor.HullEntry> filtered = filterEntries(hullScan.entries);
            int total = filtered.size();
            int totalPages = Math.max(1, (total + PAGE_SIZE - 1) / PAGE_SIZE);
            if (page >= totalPages) page = totalPages - 1;
            if (page < 0) page = 0;
            int fromIdx = page * PAGE_SIZE;
            int toIdx = Math.min(total, fromIdx + PAGE_SIZE);

            el.addSpacer(6f);
            String pageLine = cjk
                ? String.format("显示第 %d-%d / 共 %d 艘  (第 %d / %d 页)", total == 0 ? 0 : fromIdx + 1, toIdx, total, page + 1, totalPages)
                : String.format("Showing %d-%d of %d hulls (Page %d/%d)", total == 0 ? 0 : fromIdx + 1, toIdx, total, page + 1, totalPages);
            el.addPara(pageLine, gray, 2f);
            if (totalPages > 1) {
                ButtonAPI bPrev = el.addButton(cjk ? "上一页" : "Prev", BTN_PAGE_PREV, base, dark, Alignment.MID, CutStyle.ALL, 90f, 20f, 2f);
                ButtonAPI bNext = el.addButton(cjk ? "下一页" : "Next", BTN_PAGE_NEXT, base, dark, Alignment.MID, CutStyle.ALL, 90f, 20f, 0f);
                bPrev.setEnabled(page > 0);
                bNext.setEnabled(page + 1 < totalPages);
                bNext.getPosition().rightOfMid(bPrev, 8f);
            }

            if (total == 0) {
                el.addPara(cjk ? "当前筛选条件下无舰船。" : "No hulls match the current filter.", gray, 8f);
                return;
            }

            String lastMod = null;
            for (int i = fromIdx; i < toIdx; i++) {
                TurboHullSuppressor.HullEntry entry = filtered.get(i);
                if (!entry.modName.equals(lastMod)) {
                    lastMod = entry.modName;
                    el.addSectionHeading(lastMod, base, dark, Alignment.LMID, 6f);
                }
                boolean isSuppressed = diagPrefs.suppressedHulls.contains(entry.hullId);
                Color tierColor = switch (entry.tier) {
                    case RED_ERROR -> neg;
                    case YELLOW_SINGLECORE -> hl;
                    case GREEN_MULTICORE -> pos;
                };
                String badge = switch (entry.tier) {
                    case RED_ERROR -> cjk ? "[异常]" : "[RED]";
                    case YELLOW_SINGLECORE -> cjk ? "[单核]" : "[YELLOW]";
                    case GREEN_MULTICORE -> cjk ? "[多核]" : "[GREEN]";
                };

                String line = badge + " " + entry.name + " (" + entry.hullId + ", " + entry.hullSize + ") — " + entry.reason
                    + (isSuppressed ? (cjk ? " [已内存禁刷]" : " [SUPPRESSED]") : "")
                    + (entry.isProtected() ? (" [" + entry.protectedReason + "]") : "");

                if (!entry.spriteName.isEmpty()) {
                    try {
                        TooltipMakerAPI imgRow = el.beginImageWithText(entry.spriteName, 40f);
                        imgRow.addPara(line, tierColor, 2f);
                        el.addImageWithText(4f);
                    } catch (RuntimeException | LinkageError ignored) {
                        el.addPara(line, tierColor, 3f);
                    }
                } else {
                    el.addPara(line, tierColor, 3f);
                }

                boolean canSuppressTier = entry.tier == TurboHullSuppressor.HullTier.RED_ERROR
                    || (entry.tier == TurboHullSuppressor.HullTier.YELLOW_SINGLECORE && diagPrefs.allowSingleCoreSuppress);
                if (canSuppressTier && !entry.isProtected()) {
                    String btnText = isSuppressed
                        ? (cjk ? "恢复生成 (" + entry.hullId + ")" : "Restore (" + entry.hullId + ")")
                        : (cjk ? "内存禁刷 (" + entry.hullId + ")" : "Suppress In-Memory (" + entry.hullId + ")");
                    el.addButton(
                        btnText, PREFIX_SUPPRESS + entry.hullId,
                        isSuppressed ? pos : neg, dark, Alignment.MID, CutStyle.ALL, 250f, 20f, 2f
                    );
                }
            }
        }

        private List<TurboHullSuppressor.HullEntry> filterEntries(List<TurboHullSuppressor.HullEntry> all) {
            List<TurboHullSuppressor.HullEntry> out = new ArrayList<>();
            for (TurboHullSuppressor.HullEntry e : all) {
                if (filterMode == FILTER_ALL) {
                    if ("starsector-core".equals(e.modId) && e.tier != TurboHullSuppressor.HullTier.RED_ERROR) continue;
                    out.add(e);
                } else if (filterMode == FILTER_RED && e.tier == TurboHullSuppressor.HullTier.RED_ERROR) {
                    out.add(e);
                } else if (filterMode == FILTER_YELLOW && e.tier == TurboHullSuppressor.HullTier.YELLOW_SINGLECORE) {
                    out.add(e);
                } else if (filterMode == FILTER_GREEN && e.tier == TurboHullSuppressor.HullTier.GREEN_MULTICORE) {
                    out.add(e);
                } else if (filterMode == FILTER_SUPPRESSED && diagPrefs.suppressedHulls.contains(e.hullId)) {
                    out.add(e);
                }
            }
            return out;
        }

        private ButtonAPI addOption(TooltipMakerAPI el, float widthPx, boolean checked, String id, String label, String desc) {
            ButtonAPI btn = el.addCheckbox(widthPx, 22f, label, id, ButtonAPI.UICheckboxSize.SMALL, 6f);
            btn.setChecked(checked);
            el.addPara("    " + desc, Misc.getGrayColor(), 1f);
            return btn;
        }

        void handleButton(Object buttonId) {
            if (!(buttonId instanceof String id)) return;
            if (id.startsWith(PREFIX_SUPPRESS)) {
                toggleSuppressHull(id.substring(PREFIX_SUPPRESS.length()));
                return;
            }
            switch (id) {
                case BTN_TAB_OVERVIEW -> {
                    activeTab = TAB_OVERVIEW;
                    rebuild();
                }
                case BTN_TAB_HULLS -> {
                    captureCheckboxes();
                    activeTab = TAB_HULLS;
                    if (hullScan == null) refreshHulls();
                    rebuild();
                }
                case BTN_FILTER_ALL -> { filterMode = FILTER_ALL; page = 0; rebuild(); }
                case BTN_FILTER_RED -> { filterMode = FILTER_RED; page = 0; rebuild(); }
                case BTN_FILTER_YELLOW -> { filterMode = FILTER_YELLOW; page = 0; rebuild(); }
                case BTN_FILTER_GREEN -> { filterMode = FILTER_GREEN; page = 0; rebuild(); }
                case BTN_FILTER_SUPP -> { filterMode = FILTER_SUPPRESSED; page = 0; rebuild(); }
                case BTN_PAGE_PREV -> { if (page > 0) page--; rebuild(); }
                case BTN_PAGE_NEXT -> { page++; rebuild(); }
                case BTN_REFRESH_HULLS -> {
                    refreshHulls();
                    page = 0;
                    feedbackMsg = cjk ? "已重新扫描全部舰船与运行期异常状态。" : "Rescanned all ship hull specs and runtime errors.";
                    feedbackColor = Misc.getPositiveHighlightColor();
                    rebuild();
                }
                case BTN_UNLOCK_PROMPT -> { confirmUnlockPending = true; rebuild(); }
                case BTN_UNLOCK_CANCEL -> { confirmUnlockPending = false; rebuild(); }
                case BTN_UNLOCK_CONFIRM -> {
                    confirmUnlockPending = false;
                    diagPrefs = new TurboStateBridge.DiagPrefs(diagPrefs.suppressedHulls, true, diagPrefs.ackDiagHash);
                    TurboStateBridge.saveDiagPrefs(diagPrefs);
                    feedbackMsg = cjk
                        ? "已解锁未报错单核船只的内存禁刷开关（仅保存在 saves/common）。"
                        : "Unlocked single-core suppression (persisted in saves/common).";
                    feedbackColor = Misc.getNegativeHighlightColor();
                    rebuild();
                }
                case BTN_LOCK_SINGLE_CORE -> {
                    confirmUnlockPending = false;
                    diagPrefs = new TurboStateBridge.DiagPrefs(diagPrefs.suppressedHulls, false, diagPrefs.ackDiagHash);
                    TurboStateBridge.saveDiagPrefs(diagPrefs);
                    feedbackMsg = cjk
                        ? "已重新锁定单核船只禁刷开关。"
                        : "Re-locked single-core suppression.";
                    feedbackColor = Misc.getHighlightColor();
                    rebuild();
                }
                case BTN_TOGGLE_AI -> {
                    captureCheckboxes();
                    TurboStateBridge.Status st = TurboStateBridge.readStatus();
                    boolean nextPaused = !st.aiPaused;
                    TurboStateBridge.setAiLivePaused(nextPaused);
                    feedbackMsg = cjk
                        ? (nextPaused ? "已实时暂停多核 AI 并行（当前战斗立即回退主线程）。" : "已实时恢复多核 AI 并行。")
                        : (nextPaused ? "Multi-core AI live paused (running on owner thread)." : "Multi-core AI live resumed.");
                    feedbackColor = Misc.getHighlightColor();
                    rebuild();
                }
                case BTN_SAVE -> {
                    captureCheckboxes();
                    boolean ok = TurboStateBridge.saveUserPrefs(draftPrefs);
                    if (ok) {
                        feedbackMsg = cjk
                            ? ("已保存至 " + TurboStateBridge.USER_CONFIG_DISPLAY_PATH + "，重启游戏后生效。")
                            : ("Saved to " + TurboStateBridge.USER_CONFIG_DISPLAY_PATH + ". Restart Starsector to apply.");
                        feedbackColor = Misc.getPositiveHighlightColor();
                    } else {
                        feedbackMsg = cjk
                            ? "保存失败：无法写入 saves/common，请查看 starsector.log。"
                            : "Save failed: could not write saves/common. Check starsector.log.";
                        feedbackColor = Misc.getNegativeHighlightColor();
                    }
                    rebuild();
                }
                case BTN_RESET -> {
                    draftPrefs = TurboStateBridge.resetUserPrefs();
                    diagPrefs = TurboStateBridge.DiagPrefs.defaults();
                    if (hullScan != null) {
                        TurboHullSuppressor.applySuppressionToSector(diagPrefs.suppressedHulls, hullScan.entries);
                    }
                    feedbackMsg = cjk
                        ? "已清除用户覆盖并恢复默认配置（已恢复内存禁刷船只池），重启游戏后生效。"
                        : "User override cleared; defaults and faction ship pools restored. Restart to apply.";
                    feedbackColor = Misc.getHighlightColor();
                    rebuild();
                }
                case BTN_DUMP -> {
                    captureCheckboxes();
                    TurboStateBridge.dumpDiagnostics();
                    feedbackMsg = cjk
                        ? "诊断快照已写入 combat-turbo.log 与 starsector.log。"
                        : "Diagnostic snapshot written to combat-turbo.log and starsector.log.";
                    feedbackColor = Misc.getPositiveHighlightColor();
                    rebuild();
                }
                case BTN_CLOSE -> {
                    if (callbacks != null) callbacks.dismissDialog();
                }
                default -> {
                    // Ignore checkbox IDs; Starsector toggles ButtonAPI.isChecked() internally.
                }
            }
        }

        private void toggleSuppressHull(String hullId) {
            if (hullId == null || hullId.isBlank()) return;
            Set<String> next = new LinkedHashSet<>(diagPrefs.suppressedHulls);
            boolean adding = !next.contains(hullId);
            if (adding) next.add(hullId);
            else next.remove(hullId);
            diagPrefs = new TurboStateBridge.DiagPrefs(next, diagPrefs.allowSingleCoreSuppress, diagPrefs.ackDiagHash);
            TurboStateBridge.saveDiagPrefs(diagPrefs);
            if (hullScan != null) {
                TurboHullSuppressor.applySuppressionToSector(diagPrefs.suppressedHulls, hullScan.entries);
            }
            feedbackMsg = cjk
                ? (adding ? ("已在内存禁刷 " + hullId + "（已存盘至 saves/common，零修改 Mod 文件）。")
                          : ("已恢复生成 " + hullId + "（已恢复对应势力船池）。"))
                : (adding ? ("Suppressed " + hullId + " in memory (saved to saves/common).")
                          : ("Restored " + hullId + " to faction pools."));
            feedbackColor = adding ? Misc.getHighlightColor() : Misc.getPositiveHighlightColor();
            rebuild();
        }

        void dismiss() {
            if (callbacks != null) callbacks.dismissDialog();
        }
    }

    private static final class PanelPlugin extends BaseCustomUIPanelPlugin {
        private final PanelDelegate delegate;

        PanelPlugin(PanelDelegate delegate) {
            this.delegate = delegate;
        }

        @Override
        public void buttonPressed(Object buttonId) {
            delegate.handleButton(buttonId);
        }

        @Override
        public void processInput(List<InputEventAPI> events) {
            if (events == null) return;
            for (InputEventAPI e : events) {
                if (e.isConsumed() || !e.isKeyDownEvent() || e.isRepeat()) continue;
                int key = e.getEventValue();
                boolean toggleKey = key == Keyboard.KEY_F7 && e.isCtrlDown() && e.isShiftDown();
                if (key == Keyboard.KEY_ESCAPE || toggleKey) {
                    e.consume();
                    delegate.dismiss();
                    return;
                }
            }
        }
    }
}
