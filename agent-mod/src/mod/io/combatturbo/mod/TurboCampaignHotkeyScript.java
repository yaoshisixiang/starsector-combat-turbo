package io.combatturbo.mod;

import com.fs.starfarer.api.EveryFrameScript;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CampaignUIAPI;
import java.util.Collections;
import java.util.List;
import org.lwjgl.input.Keyboard;

/**
 * Transient-only campaign hotkey listener for Ctrl + Shift + F7 and one-time startup alert.
 * Never persisted into player saves.
 */
final class TurboCampaignHotkeyScript implements EveryFrameScript {
    private static final float ALERT_DELAY_SECONDS = 1.0f;

    private boolean wasDown = false;
    private boolean alertChecked = false;
    private float elapsed = 0f;

    @Override
    public boolean isDone() {
        return false;
    }

    @Override
    public boolean runWhilePaused() {
        return true;
    }

    @Override
    public void advance(float amount) {
        if (!alertChecked) {
            elapsed += Math.max(0f, amount);
            if (elapsed >= ALERT_DELAY_SECONDS) {
                tryShowStartupAlert();
            }
        }
        if (!Keyboard.isCreated()) {
            wasDown = false;
            return;
        }
        boolean ctrl = Keyboard.isKeyDown(Keyboard.KEY_LCONTROL) || Keyboard.isKeyDown(Keyboard.KEY_RCONTROL);
        boolean shift = Keyboard.isKeyDown(Keyboard.KEY_LSHIFT) || Keyboard.isKeyDown(Keyboard.KEY_RSHIFT);
        boolean f7 = Keyboard.isKeyDown(Keyboard.KEY_F7);
        boolean down = ctrl && shift && f7;
        if (down && !wasDown) {
            try {
                if (Global.getSector() != null) {
                    CampaignUIAPI ui = Global.getSector().getCampaignUI();
                    if (ui != null
                        && !TurboControlDialogPlugin.isOpen()
                        && !ui.isShowingDialog()
                        && !ui.isShowingMenu()
                        && ui.getCurrentInteractionDialog() == null) {
                        ui.showInteractionDialog(new TurboControlDialogPlugin(), null);
                    }
                }
            } catch (RuntimeException | LinkageError ignored) {}
        }
        wasDown = down;
    }

    private void tryShowStartupAlert() {
        try {
            if (Global.getSector() == null) return;
            CampaignUIAPI ui = Global.getSector().getCampaignUI();
            if (ui == null || ui.isShowingDialog() || ui.isShowingMenu() || ui.getCurrentInteractionDialog() != null) {
                return;
            }
            alertChecked = true;
            TurboStateBridge.Status st = TurboStateBridge.readStatus();
            List<TurboStateBridge.ModConflict> conflicts = TurboStateBridge.readModConflicts();
            List<TurboStateBridge.ErrorHull> runtimeErrors = TurboStateBridge.readErrorHulls();
            TurboHullSuppressor.ScanSummary scan = TurboHullSuppressor.getLastStartupScan();
            List<String> brokenIds = scan == null ? Collections.emptyList() : scan.brokenHullIds;

            if (!TurboStateBridge.hasAlertableIssue(st, conflicts, runtimeErrors, brokenIds.size())) {
                return; // 100% silent when 0 conflicts and 0 red hulls exist.
            }
            String fp = TurboStateBridge.computeDiagFingerprint(st, conflicts, runtimeErrors, brokenIds);
            TurboStateBridge.DiagPrefs dp = TurboStateBridge.loadDiagPrefs();
            if (fp.equals(dp.ackDiagHash)) {
                return;
            }
            ui.showInteractionDialog(new TurboDiagAlertPlugin(st, conflicts, runtimeErrors, brokenIds, fp), null);
        } catch (RuntimeException | LinkageError ignored) {
            alertChecked = true;
        }
    }
}
