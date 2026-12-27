package io.github.nanamimanatsu.fieldprobe;


import io.github.nanamimanatsu.mceft.FieldLabels;
import io.github.nanamimanatsu.mceft.motion.MotionKeys;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

import java.util.Locale;

/** Navigation uses only the actor's current equipment permission and facing. */
final class FieldNotebook {
    private final CarriedNavigation.Selection page = new CarriedNavigation.Selection();
    private final FieldLabels labels = new FieldLabels();
    private int direction;

    void update(CarriedNavigation access, float yaw, MotionKeys keys) {
        page.update(access);
        page.shortcut(keys.takeShortcut());
        direction = CarriedNavigation.bearing(yaw);
    }

    void open(Minecraft mc) {
        page.bag(true);
        mc.setScreen(new PaperScreen(page));
    }

    void clear() {
        var mc = Minecraft.getInstance();
        if (mc.screen instanceof PaperScreen sheet) sheet.onClose();
        page.update(CarriedNavigation.EMPTY);
        labels.clear();
    }

    CarriedNavigation.Selection page() { return page; }
    int direction() { return direction; }

    void render(RenderGuiEvent.Post event) {
        if (!page.compass() || Minecraft.getInstance().screen != null || !FieldInput.owns()) return;
        GuiGraphics g = event.getGuiGraphics();
        var pose = g.pose();
        pose.pushPose();
        try {
            pose.translate(g.guiWidth() / 2f, 0, 0);
            float scale = Math.min(g.guiWidth() / 640f, g.guiHeight() / 360f);
            pose.scale(scale, scale, 1);
            // Reserve the top line for the host's connection status.
            pose.translate(0, 16, 0);
            g.fill(-90, 15, 90, 65, 0xe4121e21);
            g.fill(-90, 15, 90, 16, 0xff9ca290);
            for (int d = -40; d <= 40; d++) {
                int heading = Math.floorMod(direction + d, 360);
                if (heading % 5 != 0) continue;
                int x = d * 2;
                g.fill(x, 26, x + 1, heading % 15 == 0 ? 36 : 31, 0xffa9b9b7);
            }
            g.fill(-1, 20, 2, 38, 0xffffc675);
            String cardinal = switch (((direction + 22) / 45) % 8) {
                case 0 -> "N"; case 1 -> "NE"; case 2 -> "E"; case 3 -> "SE";
                case 4 -> "S"; case 5 -> "SW"; case 6 -> "W"; default -> "NW";
            };
            labels.draw(g, cardinal, -10, 42, 15, 0xffffc675, true);
            labels.draw(g, String.format(Locale.ROOT, "%03d°", direction), 0, 42, 15, 0xffeef2eb, false);
        } finally {
            pose.popPose();
        }
    }
}
