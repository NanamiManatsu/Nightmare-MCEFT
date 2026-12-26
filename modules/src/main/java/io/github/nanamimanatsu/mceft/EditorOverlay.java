package io.github.nanamimanatsu.mceft;

import com.mojang.blaze3d.vertex.VertexConsumer;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Kind;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Zone;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import java.util.ArrayList;
import java.util.List;

/** Editor-only preview. Geometry and text change with the draft, never with the frame rate. */
@EventBusSubscriber(modid = Mceft.ID, value = Dist.CLIENT)
public final class EditorOverlay {
    private static final int A = 0xffffda87, B = 0xffff92b5, WHITE = 0xfff0f6fa;
    private static final int[] COLORS = {0xff61e7e0, 0xffb0ed78, 0xffc9a5ff, 0xff84beff,
            0xffff9e61, 0xffffd54e, 0xffff7176, 0xfff58eef};
    private static final String[] LEGEND = {"出生", "撤离", "室内", "室外", "连接", "物资", "AI", "扩展"};
    private static EditorOverlay cached;

    private record Outline(AABB bounds, int color) {}
    private final EditorChannel.Preview preview;
    private final List<Outline> outlines = new ArrayList<>();
    private final String a, b, selection, size, typeLabel, profileLabel;
    private final int highlight;

    private EditorOverlay(EditorChannel.Preview preview) {
        this.preview = preview;
        a = position("A", preview.a());
        b = position("B", preview.b());
        AABB region = preview.a() != null && preview.b() != null
                ? AABB.encapsulatingFullBlocks(preview.a(), preview.b()) : null;
        var zones = preview.layout().zones();
        String label = "标注 " + zones.size();
        Zone marker = null;
        int accent = WHITE;
        for (int i = 0; i < zones.size(); i++) {
            var zone = zones.get(i);
            var box = zone.box();
            var bounds = new AABB(box.x0(), box.y0(), box.z0(), box.x1(), box.y1(), box.z1());
            int category = category(zone);
            // A point selected by looking at a solid block needs its outline outside the block.
            var outline = zone.kind() == Kind.MARKER ? bounds.inflate(.018 * (category - 4))
                    : bounds.deflate(.01 + .022 * category);
            outlines.add(new Outline(outline, COLORS[category]));
            if (bounds.equals(region) && (marker == null || zone.kind() == Kind.MARKER)) {
                if (zone.kind() == Kind.MARKER) marker = zone;
                label = "#" + (i + 1) + " / " + zones.size() + "   " + LEGEND[category] + "  " + zone.id();
                accent = COLORS[category];
            }
        }
        if (region != null && accent == WHITE) outlines.add(new Outline(region.deflate(.01), WHITE));
        if (preview.a() != null) outlines.add(new Outline(new AABB(preview.a()).inflate(.006), A));
        if (preview.b() != null) outlines.add(new Outline(new AABB(preview.b()).inflate(.006), B));
        selection = label;
        typeLabel = marker == null ? null : "类型 " + marker.markerType();
        profileLabel = marker == null ? null : "预设 " + marker.profile();
        highlight = accent;
        size = region == null ? (preview.a() == null ? "/mceftmap a" : "/mceftmap b")
                : (int) region.getXsize() + " × " + (int) region.getYsize() + " × " + (int) region.getZsize();
    }

    private static String position(String label, BlockPos point) {
        return label + "   " + (point == null ? "未选" : point.getX() + "  " + point.getY() + "  " + point.getZ());
    }

    private static int category(Zone zone) {
        return switch (zone.kind()) {
            case SPAWN -> 0;
            case EXIT -> 1;
            case INDOOR -> 2;
            case OUTDOOR -> 3;
            case DOOR, WINDOW, OPENING -> 4;
            case MARKER -> switch (zone.markerType()) {
                case "loot" -> 5;
                case "ai" -> 6;
                default -> 7;
            };
        };
    }

    private static EditorOverlay active(Minecraft mc) {
        var preview = Mceft.PREVIEW;
        if (preview == null || preview.layout() == null || mc.level == null || mc.options.hideGui
                || !preview.layout().dimension().equals(mc.level.dimension().location().toString())) {
            cached = null;
            return null;
        }
        if (cached == null || cached.preview != preview) cached = new EditorOverlay(preview);
        return cached;
    }

    @SubscribeEvent
    public static void drawWorld(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_BLOCK_ENTITIES) return;
        var mc = Minecraft.getInstance();
        var overlay = active(mc);
        if (overlay == null) return;
        var eye = event.getCamera().getPosition();
        // Vanilla flushes this depth-tested batch with the block selection outline.
        VertexConsumer lines = mc.renderBuffers().bufferSource().getBuffer(RenderType.lines());
        for (var outline : overlay.outlines) {
            var box = outline.bounds;
            if (!event.getFrustum().isVisible(box)) continue;
            int color = outline.color;
            LevelRenderer.renderLineBox(event.getPoseStack(), lines,
                    box.minX - eye.x, box.minY - eye.y, box.minZ - eye.z,
                    box.maxX - eye.x, box.maxY - eye.y, box.maxZ - eye.z,
                    (color >> 16 & 255) / 255f, (color >> 8 & 255) / 255f, (color & 255) / 255f, .93f);
        }
    }

    @SubscribeEvent
    public static void drawGui(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        var overlay = active(mc);
        if (overlay == null || mc.screen != null || mc.getDebugOverlay().showDebugScreen()) return;
        var trial = Mceft.MAP.state();
        overlay.panel(event.getGuiGraphics(), mc.font, trial != null && !trial.ended() ? 47 : 9);
    }

    private static String fit(Font font, String text, int width) {
        if (font.width(text) <= width) return text;
        int available = width - font.width("…");
        return available < 0 ? "" : font.plainSubstrByWidth(text, available) + "…";
    }

    private void panel(GuiGraphics g, Font font, int y) {
        int left = 18;
        int width = Math.min(g.guiWidth() - 36, Math.max(194, font.width(preview.name()) + 56));
        int right = left + width;
        boolean stack = font.width(a) + font.width(b) + 12 > width;
        int columns = width >= 272 ? 8 : 4;
        int summaryY = y + (stack ? 45 : 32);
        int legendY = summaryY + (typeLabel == null ? 15 : 28);
        int bottom = legendY + (columns == 8 ? 12 : 25);
        g.fill(8, y, right + 9, bottom, 0xe40b1319);
        g.fill(8, y, 10, bottom, COLORS[0]);
        g.fill(10, y, right + 9, y + 1, 0x566e8590);
        String status = preview.dirty() ? "未保存" : "已保存";
        g.drawString(font, fit(font, preview.name(), width - 42), left, y + 6, WHITE, false);
        g.drawString(font, status, right - font.width(status), y + 6, preview.dirty() ? A : COLORS[1], false);
        g.drawString(font, a, left, y + 19, A, false);
        g.drawString(font, b, stack ? left : right - font.width(b), stack ? y + 32 : y + 19, B, false);
        int space = width - font.width(size);
        g.drawString(font, fit(font, selection, space - 8), left, summaryY, highlight, false);
        g.drawString(font, size, left + space, summaryY, 0xffb3c5cd, false);
        if (typeLabel != null) {
            int typeWidth = Math.min((width - 10) / 2, font.width(typeLabel));
            int profileX = left + typeWidth + 10;
            g.drawString(font, fit(font, typeLabel, typeWidth), left, summaryY + 13, highlight, false);
            g.drawString(font, fit(font, profileLabel, right - profileX), profileX, summaryY + 13, WHITE, false);
        }
        g.fill(left, legendY - 4, right, legendY - 3, 0xff35444d);
        for (int i = 0; i < LEGEND.length; i++) {
            int x = left + (width - 27) * (i % columns) / (columns - 1);
            int row = legendY + 13 * (i / columns);
            g.fill(x, row + 2, x + 4, row + 6, COLORS[i]);
            g.drawString(font, LEGEND[i], x + 8, row, 0xffd5e3eb, false);
        }
    }
}
