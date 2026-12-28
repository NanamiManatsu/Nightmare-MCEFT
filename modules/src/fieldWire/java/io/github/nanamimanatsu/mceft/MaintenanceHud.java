package io.github.nanamimanatsu.mceft;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

import java.util.Locale;

/** Field-only heads-up notice. The ordinary exit progress remains at the bottom. */
public final class MaintenanceHud {
    private final StashText labels = new StashText();
    private int generation = -1;
    private long seconds;
    private String time;

    public void clear() { labels.clear(); }

    public boolean draw(GuiGraphics g, long remainingMs) {
        var mc = Minecraft.getInstance();
        if (remainingMs <= 0 || mc.options.hideGui || mc.screen != null || mc.player == null) return false;
        if (generation != StashIcons.generation()) {
            clear();
            generation = StashIcons.generation();
        }
        long now = (remainingMs + 999) / 1000;
        if (now != seconds) {
            seconds = now;
            time = String.format(Locale.ROOT, "%02d:%02d", now / 60, now % 60);
        }
        var pose = g.pose();
        float scale = Math.min(g.guiWidth() / 1920f, g.guiHeight() / 1080f);
        int px = StashType.pixels(20, scale * (float) mc.getWindow().getGuiScale());
        pose.pushPose();
        try {
            pose.translate(g.guiWidth(), 0, 0);
            pose.scale(scale, scale, 1);
            g.fill(-426, 36, -42, 79, 0xdb13191a);
            g.fill(-426, 36, -421, 79, 0xffd9a254);
            g.fill(-135, 36, -42, 79, 0xca472f19);
            labels.draw(g, mc.font, "计划维护  到时存活即撤离", -406, 48, px, 0xffefe7d8, false, true);
            labels.draw(g, mc.font, time, -58, 48, px, 0xffffd294, true, true);
        } finally {
            pose.popPose();
        }
        return true;
    }
}
