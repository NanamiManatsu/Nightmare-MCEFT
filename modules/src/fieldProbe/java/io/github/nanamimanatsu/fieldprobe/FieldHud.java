package io.github.nanamimanatsu.fieldprobe;

import net.minecraft.client.gui.screens.Screen;

/** Client-only counters for the optional gameplay overlays on the isolated world pair. */
public enum FieldHud {
    MAGIC("majomagic", "com.majomagic.client.WheelScreen"),
    TRIAL("majotrial", "com.majotrial.client.WardenPanelScreen");

    static final boolean CHECK_EFFECTS = Boolean.getBoolean("mceft.trial.hostEffects");
    final String mod, panel;
    boolean transformed;
    int outside, blocked, hostLabels, fieldLabels, deniedPanels;

    FieldHud(String mod, String panel) {
        this.mod = mod;
        this.panel = panel;
    }

    // Observe the decoded synthetic identity only. Never retain names or the payload itself.
    public void identity(Object payload) {
        if (!CHECK_EFFECTS) return;
        try {
            transformed = payload != null && "hanna".equals(payload.getClass().getMethod("witchId").invoke(payload))
                    && Boolean.TRUE.equals(payload.getClass().getMethod("witchForm").invoke(payload));
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("C34 unexpected identity format", error);
        }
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
