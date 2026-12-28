package io.github.nanamimanatsu.mceft;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;

import java.util.Locale;
import java.util.Set;

import static net.neoforged.neoforge.client.gui.VanillaGuiLayers.*;

/** Draw only while this client controls the field body. Host hooks, chat and subtitles stay installed. */
public final class TrailHud {
    private static final Set<ResourceLocation> HOST = Set.of(CROSSHAIR, HOTBAR, JUMP_METER, EXPERIENCE_BAR,
            PLAYER_HEALTH, ARMOR_LEVEL, FOOD_LEVEL, VEHICLE_HEALTH, AIR_LEVEL, SELECTED_ITEM_NAME, EXPERIENCE_LEVEL);
    private static final int PALE = 0xead8dacf, SHADOW = 0x9a071012;
    private final StashText labels = new StashText();
    private ResourceLocation silhouettes;
    private int generation = -1;

    public static void hide(RenderGuiLayerEvent.Pre event, boolean active) {
        if (active && HOST.contains(event.getName())) event.setCanceled(true);
    }

    public void clear() {
        if (silhouettes != null) Minecraft.getInstance().getTextureManager().release(silhouettes);
        silhouettes = null;
        labels.clear();
    }

    private static void meter(GuiGraphics g, int top, int height, double now, double limit, int color) {
        if (!(limit > 0)) return;
        g.fill(34, top - 1, 250, top + height + 1, SHADOW);
        int width = Math.round((float) Math.clamp(now / limit, 0, 1) * 214);
        if (width > 0) g.fill(35, top, 35 + width, top + height, now <= 15 ? 0xffff875d : color);
    }

    public void draw(GuiGraphics g, double height, boolean prone, boolean sprint, double pace,
                     double stamina, double capacity, double hands, double handsCapacity, long remainingMs) {
        var mc = Minecraft.getInstance();
        if (mc.screen != null || mc.options.hideGui || capacity <= 0 || mc.player == null) return;
        if (generation != StashIcons.generation()) {
            clear();
            generation = StashIcons.generation();
        }
        var pose = g.pose();
        float scale = Math.min(g.guiWidth() / 1920f, g.guiHeight() / 1080f);
        int px = StashType.pixels(18, scale * (float) mc.getWindow().getGuiScale());
        if (silhouettes == null) {
            silhouettes = GearArt.upload(StanceGlyph.atlas());
            // Resolve desktop fonts on entry, before the first timed extraction frame.
            labels.prepare("正在撤离", px);
            labels.prepare("10.0", px);
        }
        float canvas = g.guiWidth() / scale;
        pose.pushPose();
        try {
            pose.translate(0, g.guiHeight(), 0);
            pose.scale(scale, scale, 1);
            int stance = io.github.nanamimanatsu.mceft.motion.MotionBody.icon(height);
            int cell = StanceGlyph.SIZE;
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            g.blit(silhouettes, 45, -151, 87, 87, (prone ? 7 : stance) * cell, 0,
                    cell, cell, cell * StanceGlyph.COUNT, cell);
            RenderSystem.disableBlend();

            // The notches show selected pace. Only the two solid gauges represent stamina.
            for (int i = 0; i < 7; i++) {
                int y = -77 - i * 10;
                boolean selected = !prone && i == stance;
                g.fill(33, y - 1, 45, y + 4, SHADOW);
                g.fill(34, y, selected ? 48 : 41, y + 3, selected ? PALE : 0x909da19d);
            }
            g.fill(34, -61, 187, -53, SHADOW);
            int width = sprint ? 151 : Math.round((float) Math.clamp(pace, 0, 1) * 151);
            if (width > 0) g.fill(35, -60, 35 + width, -54, sprint ? 0xffbbd554 : PALE);
            for (int i = 1; i < 15; i++) g.fill(35 + i * 10, -60, 36 + i * 10, -54, 0x90070c0c);
            meter(g, -49, 4, hands, handsCapacity, 0xff8bc7df);
            meter(g, -41, 7, stamina, capacity, 0xffacceb1);
            if (remainingMs >= 0) {
                int x = Math.round(canvas / 2);
                String remaining = String.format(Locale.ROOT, "%.1f", remainingMs / 1000.);
                g.fill(x - 113, -132, x + 113, -98, 0xc0264517);
                labels.draw(g, mc.font, "正在撤离", x - 87, -124, px, 0xffd8eed2, false, true);
                labels.draw(g, mc.font, remaining, x + 86, -124, px, 0xffefffd8, true, true);
            }
        } finally {
            pose.popPose();
        }
    }
}
