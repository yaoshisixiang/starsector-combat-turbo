package io.combatturbo.mod;

import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.BaseCustomUIPanelPlugin;
import com.fs.starfarer.api.campaign.CampaignUIAPI;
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
import com.fs.starfarer.api.ui.TooltipMakerAPI;
import com.fs.starfarer.api.util.Misc;
import java.awt.Color;
import java.util.List;
import java.util.Map;
import org.lwjgl.input.Keyboard;

/**
 * One-time startup diagnostic alert shown only when global conflicts or red broken/error hulls exist.
 * Clearly separates unisolatable global conflicts from per-ship isolated errors.
 */
final class TurboDiagAlertPlugin implements InteractionDialogPlugin {
    private static final String BTN_OPEN_INSPECTOR = "OPEN_INSPECTOR";
    private static final String BTN_ACK = "ACK_FINGERPRINT";
    private static final String BTN_CLOSE = "CLOSE";

    private final TurboStateBridge.Status status;
    private final List<TurboStateBridge.ModConflict> conflicts;
    private final List<TurboStateBridge.ErrorHull> runtimeErrors;
    private final List<String> brokenHullIds;
    private final String fingerprint;

    TurboDiagAlertPlugin(
        TurboStateBridge.Status status,
        List<TurboStateBridge.ModConflict> conflicts,
        List<TurboStateBridge.ErrorHull> runtimeErrors,
        List<String> brokenHullIds,
        String fingerprint
    ) {
        this.status = status;
        this.conflicts = conflicts;
        this.runtimeErrors = runtimeErrors;
        this.brokenHullIds = brokenHullIds;
        this.fingerprint = fingerprint;
    }

    @Override
    public void init(InteractionDialogAPI dialog) {
        float w = Math.min(720f, Math.max(540f, Global.getSettings().getScreenWidth() * 0.72f));
        float h = Math.min(520f, Math.max(380f, Global.getSettings().getScreenHeight() * 0.68f));
        dialog.showCustomVisualDialog(w, h, new AlertDelegate(dialog, w, h, this));
    }

    @Override public void optionSelected(String optionText, Object optionData) {}
    @Override public void optionMousedOver(String optionText, Object optionData) {}
    @Override public void advance(float amount) {}
    @Override public void backFromEngagement(EngagementResultAPI result) {}
    @Override public Object getContext() { return null; }
    @Override public Map<String, MemoryAPI> getMemoryMap() { return null; }

    private static final class AlertDelegate implements CustomVisualDialogDelegate {
        private final InteractionDialogAPI dialog;
        private final float width;
        private final float height;
        private final boolean cjk;
        private final TurboDiagAlertPlugin owner;
        private final AlertPlugin plugin;
        private DialogCallbacks callbacks;
        private boolean openInspectorOnDismiss = false;

        AlertDelegate(InteractionDialogAPI dialog, float width, float height, TurboDiagAlertPlugin owner) {
            this.dialog = dialog;
            this.width = width;
            this.height = height;
            this.cjk = TurboStateBridge.isCjk();
            this.owner = owner;
            this.plugin = new AlertPlugin(this);
        }

        @Override
        public void init(CustomPanelAPI panel, DialogCallbacks callbacks) {
            this.callbacks = callbacks;
            Color base = Misc.getBasePlayerColor();
            Color dark = Misc.getDarkPlayerColor();
            Color gray = Misc.getGrayColor();
            Color neg = Misc.getNegativeHighlightColor();
            Color hl = Misc.getHighlightColor();
            float innerW = width - 20f;

            TooltipMakerAPI header = panel.createUIElement(innerW, 36f, false);
            header.addSectionHeading(
                cjk ? "多核无损性能优化 · 启动自检提示" : "Combat Turbo · Startup Self-Test Alert",
                base, dark, Alignment.MID, 4f
            );
            panel.addUIElement(header).inTL(10f, 8f);

            TooltipMakerAPI body = panel.createUIElement(innerW, height - 116f, true);
            boolean hasGlobal = !owner.status.active || owner.status.failed > 0 || !owner.conflicts.isEmpty();
            boolean hasShipErrors = !owner.runtimeErrors.isEmpty() || !owner.brokenHullIds.isEmpty();

            body.addSectionHeading(
                cjk ? "【底层全局冲突（无法单船隔离，建议在启动器停用对应 Mod/Agent）】"
                    : "[Global Engine/Agent Conflicts (Cannot Isolate Per-Ship)]",
                neg, dark, Alignment.LMID, 4f
            );
            if (!hasGlobal) {
                body.addPara(cjk ? "无底层全局冲突。" : "No global engine/agent conflicts detected.", gray, 2f);
            } else {
                if (!owner.status.active) {
                    body.addPara(
                        cjk ? ("• Agent 未启用：" + owner.status.inactiveReason)
                            : ("• Agent inactive: " + owner.status.inactiveReason),
                        neg, 2f
                    );
                }
                if (owner.status.failed > 0) {
                    body.addPara(
                        cjk ? ("• 补丁校验失败数：" + owner.status.failed + "（已安全回退原字节码，详见 logs/combat-turbo.log）")
                            : ("• Patch verify failures: " + owner.status.failed + " (safely skipped; see logs/combat-turbo.log)"),
                        neg, 2f
                    );
                }
                for (TurboStateBridge.ModConflict c : owner.conflicts) {
                    body.addPara(
                        "• [" + c.scope + "] " + c.modOrJar + " -> " + c.target + ": " + c.reason,
                        neg, 2f
                    );
                }
            }

            body.addSpacer(8f);
            body.addSectionHeading(
                cjk ? "【单船级异常（已自动隔离回单核，可一键在内存禁刷该船）】"
                    : "[Per-Ship Errors (Isolated to Single-Core, Suppressible In-Memory)]",
                hl, dark, Alignment.LMID, 4f
            );
            if (!hasShipErrors) {
                body.addPara(cjk ? "无单船级异常。" : "No per-ship errors detected.", gray, 2f);
            } else {
                int shown = 0;
                for (TurboStateBridge.ErrorHull e : owner.runtimeErrors) {
                    if (shown >= 30) break;
                    body.addPara(
                        "• " + e.hullId + " — " + e.exceptionName + (e.message.isEmpty() ? "" : (" (" + e.message + ")")),
                        hl, 2f
                    );
                    shown++;
                }
                for (String hullId : owner.brokenHullIds) {
                    if (shown >= 40) break;
                    body.addPara(
                        cjk ? ("• " + hullId + " — 舰船系统引用缺失（可在图鉴面板内存禁刷）")
                            : ("• " + hullId + " — Missing ship system spec (suppressible in inspector)"),
                        hl, 2f
                    );
                    shown++;
                }
                int total = owner.runtimeErrors.size() + owner.brokenHullIds.size();
                if (total > shown) {
                    body.addPara(
                        cjk ? ("... 以及另外 " + (total - shown) + " 艘异常船，请打开舰船图鉴查看。")
                            : ("... and " + (total - shown) + " more; open Ship Inspector to review."),
                        gray, 2f
                    );
                }
            }
            panel.addUIElement(body).inTL(10f, 46f);

            TooltipMakerAPI footer = panel.createUIElement(innerW, 52f, false);
            ButtonAPI bOpen = footer.addButton(
                cjk ? "打开舰船多核图鉴" : "Open Ship Inspector",
                BTN_OPEN_INSPECTOR, base, dark, Alignment.MID, CutStyle.ALL, 170f, 26f, 6f
            );
            ButtonAPI bAck = footer.addButton(
                cjk ? "当前组合已知晓，不再自动弹出" : "Dismiss for This Setup",
                BTN_ACK, base, dark, Alignment.MID, CutStyle.ALL, 220f, 26f, 0f
            );
            ButtonAPI bClose = footer.addButton(
                cjk ? "关闭 (ESC)" : "Close (ESC)",
                BTN_CLOSE, base, dark, Alignment.MID, CutStyle.ALL, 115f, 26f, 0f
            );
            bClose.setShortcut(Keyboard.KEY_ESCAPE, false);
            bAck.getPosition().rightOfMid(bOpen, 10f);
            bClose.getPosition().rightOfMid(bAck, 10f);
            panel.addUIElement(footer).inBL(10f, 8f);
        }

        @Override public CustomUIPanelPlugin getCustomPanelPlugin() { return plugin; }
        @Override public float getNoiseAlpha() { return 0.35f; }
        @Override public void advance(float amount) {}

        @Override
        public void reportDismissed(int option) {
            try { dialog.dismiss(); } catch (RuntimeException ignored) {}
            if (openInspectorOnDismiss) {
                try {
                    if (Global.getSector() != null) {
                        CampaignUIAPI ui = Global.getSector().getCampaignUI();
                        if (ui != null && !TurboControlDialogPlugin.isOpen()) {
                            ui.showInteractionDialog(new TurboControlDialogPlugin(TurboControlDialogPlugin.TAB_HULLS), null);
                        }
                    }
                } catch (RuntimeException | LinkageError ignored) {}
            }
        }

        void handleButton(Object buttonId) {
            if (!(buttonId instanceof String id)) return;
            switch (id) {
                case BTN_OPEN_INSPECTOR -> {
                    openInspectorOnDismiss = true;
                    if (callbacks != null) callbacks.dismissDialog();
                }
                case BTN_ACK -> {
                    TurboStateBridge.DiagPrefs dp = TurboStateBridge.loadDiagPrefs();
                    TurboStateBridge.saveDiagPrefs(new TurboStateBridge.DiagPrefs(
                        dp.suppressedHulls, dp.allowSingleCoreSuppress, owner.fingerprint
                    ));
                    if (callbacks != null) callbacks.dismissDialog();
                }
                case BTN_CLOSE -> {
                    if (callbacks != null) callbacks.dismissDialog();
                }
                default -> {}
            }
        }

        void dismiss() {
            if (callbacks != null) callbacks.dismissDialog();
        }
    }

    private static final class AlertPlugin extends BaseCustomUIPanelPlugin {
        private final AlertDelegate delegate;
        AlertPlugin(AlertDelegate delegate) { this.delegate = delegate; }

        @Override public void buttonPressed(Object buttonId) { delegate.handleButton(buttonId); }

        @Override
        public void processInput(List<InputEventAPI> events) {
            if (events == null) return;
            for (InputEventAPI e : events) {
                if (e.isConsumed() || !e.isKeyDownEvent() || e.isRepeat()) continue;
                if (e.getEventValue() == Keyboard.KEY_ESCAPE) {
                    e.consume();
                    delegate.dismiss();
                    return;
                }
            }
        }
    }
}
