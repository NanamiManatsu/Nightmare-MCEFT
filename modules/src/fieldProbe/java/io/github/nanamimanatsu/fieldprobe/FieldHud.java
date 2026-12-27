package io.github.nanamimanatsu.fieldprobe;

import net.minecraft.client.gui.screens.Screen;

/** Client-only counters for the optional gameplay overlays on the isolated world pair. */
public enum FieldHud {
    MAGIC("majomagic", "com.majomagic.client.WheelScreen"),
    TRIAL("majotrial", "com.majotrial.client.WardenPanelScreen");

    final String mod, panel;
    int outside, blocked, hostLabels, fieldLabels, deniedPanels;

    FieldHud(String mod, String panel) {
        this.mod = mod;
        this.panel = panel;
    }

    public boolean pause() {
        if (FieldNavigation.inField()) {
            blocked++;
            return true;
        }
        outside++;
        return false;
    }

    public void label() {
        if (FieldNavigation.inField()) fieldLabels++;
        else hostLabels++;
    }

    static boolean deny(Screen screen) {
        String name = screen.getClass().getName();
        for (var hud : values()) {
            if (hud.panel.equals(name)) {
                hud.deniedPanels++;
                return true;
            }
        }
        return false;
    }
}
