package io.combatturbo.mod;

import com.fs.starfarer.api.EveryFrameScript;
import com.fs.starfarer.api.Global;
import com.fs.starfarer.api.campaign.CampaignUIAPI;
import org.lwjgl.input.Keyboard;

/**
 * Transient-only campaign hotkey listener for Ctrl + Shift + F7.
 * Never persisted into player saves.
 */
final class TurboCampaignHotkeyScript implements EveryFrameScript {
    private boolean wasDown = false;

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
}
