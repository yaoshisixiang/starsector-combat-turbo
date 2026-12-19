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
import java.util.List;
import java.util.Map;
import org.lwjgl.input.Keyboard;

/**
 * Campaign-side native control panel opened via Ctrl + Shift + F7.
 * Uses only Starsector APIs present in both 0.98a-RC8 and 0.98.5a-RC10.
 */
final class TurboControlDialogPlugin implements InteractionDialogPlugin {
    private static final String BTN_TOGGLE_AI = "TOGGLE_AI_LIVE";
    private static final String BTN_SAVE = "SAVE";
    private static final String BTN_RESET = "RESET";
    private static final String BTN_DUMP = "DUMP";
    private static final String BTN_CLOSE = "CLOSE";

    private static volatile boolean open = false;

    static boolean isOpen() {
        return open;
    }

    @Override
    public void init(InteractionDialogAPI dialog) {
        open = true;
        float w = Math.min(760f, Math.max(560f, Global.getSettings().getScreenWidth() * 0.78f));
        float h = Math.min(620f, Math.max(480f, Global.getSettings().getScreenHeight() * 0.80f));
        dialog.showCustomVisualDialog(w, h, new PanelDelegate(dialog, w, h));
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
        private TooltipMakerAPI scrollEl;
        private TooltipMakerAPI headerEl;
        private TooltipMakerAPI footerEl;

        private ButtonAPI chkMaster;
        private ButtonAPI chkAi;
        private ButtonAPI chkCombat;
        private ButtonAPI chkCampaign;
        private ButtonAPI chkDiag;
        private ButtonAPI chkExp;

        private TurboStateBridge.UserPrefs draftPrefs;
        private String feedbackMsg = "";
        private Color feedbackColor = Misc.getHighlightColor();

        PanelDelegate(InteractionDialogAPI dialog, float width, float height) {
            this.dialog = dialog;
            this.width = width;
            this.height = height;
            this.cjk = TurboStateBridge.isCjk();
            this.plugin = new PanelPlugin(this);
        }

        @Override
        public void init(CustomPanelAPI panel, DialogCallbacks callbacks) {
            this.root = panel;
            this.callbacks = callbacks;
            this.draftPrefs = TurboStateBridge.loadUserPrefs();
            rebuild();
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
                chkDiag.isChecked(),
                chkExp.isChecked()
            );
        }

        private void rebuild() {
            if (root == null) return;
            if (headerEl != null) root.removeComponent(headerEl);
            if (scrollEl != null) root.removeComponent(scrollEl);
            if (footerEl != null) root.removeComponent(footerEl);

            TurboStateBridge.Status st = TurboStateBridge.readStatus();
            Color base = Misc.getBasePlayerColor();
            Color dark = Misc.getDarkPlayerColor();
            Color gray = Misc.getGrayColor();
            Color pos = Misc.getPositiveHighlightColor();
            Color neg = Misc.getNegativeHighlightColor();
            Color hl = Misc.getHighlightColor();

            float innerW = width - 20f;

            // Header
            headerEl = root.createUIElement(innerW, 38f, false);
            String title = cjk
                ? "多核无损性能优化 · 控制面板  [Ctrl+Shift+F7]"
                : "Starsector Multicore Optimizer  [Ctrl+Shift+F7]";
            headerEl.addSectionHeading(title, base, dark, Alignment.MID, 4f);
            root.addUIElement(headerEl).inTL(10f, 8f);

            // Scrollable body
            float bodyH = height - 122f;
            scrollEl = root.createUIElement(innerW, bodyH, true);

            String statusHeading = cjk ? "运行状态（只读）" : "Runtime Status (Read-Only)";
            scrollEl.addSectionHeading(statusHeading, base, dark, Alignment.LMID, 2f);

            if (st.active) {
                String verLabel = st.version.isEmpty() ? "" : (" v" + st.version);
                scrollEl.addPara(
                    cjk ? ("Agent 状态：已挂载激活" + verLabel) : ("Agent Status: ACTIVE" + verLabel),
                    4f, pos, st.version.isEmpty() ? "ACTIVE" : ("v" + st.version)
                );
            } else {
                String reason = st.inactiveReason == null ? "unknown" : st.inactiveReason;
                scrollEl.addPara(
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
            scrollEl.addPara(patchLine, patchColor, 3f);

            if (st.active && st.cflhStrictDotted) {
                String jv = System.getProperty("java.version", "");
                String warnText = cjk
                    ? ("Java 版本保护：当前 JVM（" + (jv.isEmpty() ? "严格校验模式" : ("Java " + jv))
                        + "）对 -javaagent 强制校验原版混淆字段名，已自动跳过含点号的核心类以防止崩溃。如需启用全部 31 项优化（含 6 核 AI 并行），请使用 Java 17 / 21 / 23 / 24。")
                    : ("Java Guard: This JVM (" + (jv.isEmpty() ? "strict CFLH mode" : ("Java " + jv))
                        + ") strictly enforces field/method name verification for -javaagent; dotted obfuscated core classes were skipped safely to prevent crashes. Use Java 17 / 21 / 23 / 24 for all 31 patches.");
                scrollEl.addPara(warnText, neg, 3f);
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
            scrollEl.addPara(aiText, aiColor, 3f);

            String cfgLine = cjk
                ? ("配置来源：" + (st.userConfigLoaded ? ("已加载用户覆盖 " + st.userConfigPath) : "模组内置默认配置"))
                : ("Config Source: " + (st.userConfigLoaded ? ("User override loaded (" + st.userConfigPath + ")") : "Built-in mod defaults"));
            scrollEl.addPara(cfgLine, gray, 3f);

            if (!st.configWarning.isEmpty()) {
                scrollEl.addPara((cjk ? "配置警告：" : "Config Warning: ") + st.configWarning, neg, 3f);
            }

            if (st.active && st.aiRequested) {
                String toggleLabel = st.aiPaused
                    ? (cjk ? "立即恢复多核 AI 并行（免重启）" : "Resume Multi-core AI Now (No Restart)")
                    : (cjk ? "立即暂停多核 AI 并行（免重启）" : "Pause Multi-core AI Now (No Restart)");
                ButtonAPI toggleBtn = scrollEl.addButton(
                    toggleLabel, BTN_TOGGLE_AI, base, dark, Alignment.MID, CutStyle.ALL, 300f, 24f, 6f
                );
                toggleBtn.setEnabled(true);
            }

            scrollEl.addSpacer(8f);
            scrollEl.addSectionHeading(
                cjk ? "配置分组开关（保存后需重启游戏生效）" : "Feature Groups (Restart Required After Save)",
                base, dark, Alignment.LMID, 4f
            );

            float chkW = innerW - 28f;
            chkMaster = addOption(
                scrollEl, chkW, draftPrefs.masterEnabled, "OPT_MASTER",
                cjk ? "启用性能优化总开关" : "Enable Optimizer (Master Switch)",
                cjk ? "关闭后下次启动保留全部原版代码，不执行任何字节码补丁。" : "Turns off all bytecode patches on next launch while keeping the mod loaded."
            );
            chkAi = addOption(
                scrollEl, chkW, draftPrefs.aiParallelEnabled, "OPT_AI",
                cjk ? "多核原版战斗 AI 并行调度（含全部 12 项并发保护）" : "Multi-core Vanilla Combat AI (+ 12 concurrency guards)",
                cjk ? "不削减 AI 思考频率、不改变军官性格；若与 AI Tweaks 混装建议开启仅玩家辅助。" : "Zero AI throttling and full officer personality fidelity; coexists safely with mods."
            );
            chkCombat = addOption(
                scrollEl, chkW, draftPrefs.combatCoreEnabled, "OPT_COMBAT",
                cjk ? "战斗核心无损优化组（15 项默认补丁）" : "Core Combat Optimizations (15 default-on patches)",
                cjk ? "涵盖碰撞网格、战争迷雾缓存、监听筛选、攻击路径、渲染测距与去装箱等。" : "Includes collision grid, FoW cache, listener filter, attack AI fastpath, and boxing fixes."
            );
            chkCampaign = addOption(
                scrollEl, chkW, draftPrefs.campaignCoreEnabled, "OPT_CAMPAIGN",
                cjk ? "大地图核心分配优化组（3 项默认补丁）" : "Core Campaign Allocation Optimizations (3 default-on patches)",
                cjk ? "减少市场、实体脚本空集合与内存规则遍历的无用对象分配与 GC 抖动。" : "Eliminates wasted allocations in markets, empty entity scripts, and memory lookups."
            );
            chkDiag = addOption(
                scrollEl, chkW, draftPrefs.diagnosticsEnabled, "OPT_DIAG",
                cjk ? "诊断遥测与 Mod 耗时分析（默认关闭）" : "Diagnostics Telemetry & Mod Profiler (default off)",
                cjk ? "启用 method-timing、telemetry 与 mod-profiler；仅在排查性能时建议打开。" : "Enables method-timing, telemetry, and mod-profiler; intended for troubleshooting."
            );
            chkExp = addOption(
                scrollEl, chkW, draftPrefs.experimentalEnabled, "OPT_EXP",
                cjk ? "实验性可选优化组（默认关闭）" : "Experimental Optional Patches (default off)",
                cjk ? "启用大地图可选缓存及 Wave 5 渲染批处理（渲染批处理仅限 0.98a-RC8）。" : "Optional campaign caches and Wave 5 render batching (render batching is 0.98a-RC8 only)."
            );

            root.addUIElement(scrollEl).inTL(10f, 44f);

            // Footer with feedback banner and action buttons
            footerEl = root.createUIElement(innerW, 68f, false);
            if (!feedbackMsg.isEmpty()) {
                footerEl.addPara(feedbackMsg, feedbackColor, 2f);
            } else {
                String hint = cjk
                    ? "提示：大地图按 Ctrl+Shift+F7 开关此面板，按 ESC 关闭；用户配置保存在 saves/common，覆盖更新 Mod 不丢失。"
                    : "Tip: Press Ctrl+Shift+F7 on the campaign map to toggle this panel, or ESC to close. Settings persist in saves/common.";
                footerEl.addPara(hint, gray, 2f);
            }

            float btnH = 26f;
            float gap = 10f;
            ButtonAPI bSave = footerEl.addButton(
                cjk ? "保存设置" : "Save Settings", BTN_SAVE, base, dark, Alignment.MID, CutStyle.ALL, 130f, btnH, 8f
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

            // Position action buttons in a single horizontal row
            PositionAPI pSave = bSave.getPosition();
            pSave.setYAlignOffset(0f);
            bReset.getPosition().rightOfMid(bSave, gap);
            bDump.getPosition().rightOfMid(bReset, gap);
            bClose.getPosition().rightOfMid(bDump, gap);

            root.addUIElement(footerEl).inBL(10f, 8f);
        }

        private ButtonAPI addOption(TooltipMakerAPI el, float widthPx, boolean checked, String id, String label, String desc) {
            ButtonAPI btn = el.addCheckbox(widthPx, 22f, label, id, ButtonAPI.UICheckboxSize.SMALL, 6f);
            btn.setChecked(checked);
            el.addPara("    " + desc, Misc.getGrayColor(), 1f);
            return btn;
        }

        void handleButton(Object buttonId) {
            if (!(buttonId instanceof String id)) return;
            switch (id) {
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
                    feedbackMsg = cjk
                        ? "已清除用户覆盖并恢复默认配置，重启游戏后生效。"
                        : "User override cleared; defaults restored. Restart Starsector to apply.";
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
