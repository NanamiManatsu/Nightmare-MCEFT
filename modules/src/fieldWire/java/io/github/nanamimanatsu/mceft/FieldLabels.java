package io.github.nanamimanatsu.mceft;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import io.github.nanamimanatsu.mceft.domain.ItemTemplate;

/** Share full-resolution stash glyphs with the isolated screen, scoped to its lifetime. */
public final class FieldLabels {
    private final StashText text = new StashText();

    public void draw(GuiGraphics g, String label, int x, int y, int size, int color, boolean right) {
        var mc = Minecraft.getInstance();
        float scale = g.pose().last().pose().m00() * (float) mc.getWindow().getGuiScale();
        text.draw(g, mc.font, label, x, y, StashType.pixels(size, scale), color, right, false);
    }

    public void prepare(GuiGraphics g, ItemTemplate template) { StashIcons.prepare(g, template); }
    public void icon(GuiGraphics g, ItemTemplate template, int x, int y, int size) {
        StashIcons.draw(g, template, x, y, size);
    }
    public void clear() { text.clear(); }
}
