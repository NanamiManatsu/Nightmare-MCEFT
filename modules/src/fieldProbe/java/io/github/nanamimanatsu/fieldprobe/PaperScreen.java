package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.FieldLabels;
import io.github.nanamimanatsu.mceft.StashScreen;
import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.domain.Placement;
import io.github.nanamimanatsu.mceft.storage.Loot;
import io.github.nanamimanatsu.mceft.storage.QuickSlots;
import io.github.nanamimanatsu.mceft.storage.StashService.View;
import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;
import java.util.UUID;

/** Shared equipment view plus a static plan. The plan has no world, roster, markers or live door state. */
final class PaperScreen extends StashScreen {
    private static final int INK = 0xff283e3c, ACCENT = 0xff945132, RULE = 0xff919b88;
    private final CarriedNavigation.Selection page;
    private final FieldLabels labels = new FieldLabels();
    private final PaperZoom zoom = new PaperZoom();

    private final FieldShortcuts shortcuts;

    PaperScreen(CarriedNavigation.Selection page, FieldShortcuts shortcuts, List<String> captions) {
        super(Component.literal("装备"), shortcuts::view);
        keyNames(captions);
        this.page = page;
        this.shortcuts = shortcuts;
    }

    @Override protected void moveCarried(View origin, Entry item, UUID parent, Placement.Grid grid) {
        if (!FieldInput.owns() || showMap() || origin != shortcuts.view() || minecraft.screen != this
                || !minecraft.isWindowActive() || minecraft.getOverlay() != null) return;
        PacketDistributor.sendToServer(new PeerProtocol.GridMove(origin.session(),
                new Loot.Rearrange(origin.version(), new ItemId(item.id()), new ItemId(parent), grid)));
    }

    void cancelGrip() { cancelDrag(); }

    @Override protected boolean hasChart() { return page.access().chart() == CarriedNavigation.Chart.DEPOT; }
    @Override protected boolean showMap() { return page.map(); }
    @Override protected QuickSlots bindings() { return shortcuts.slots(); }
    @Override protected boolean canBind(Entry item) { return shortcuts.accepts(item); }
    @Override protected void setShortcut(int key, Entry item, boolean remove) {
        shortcuts.change(key,item,remove);
    }
    @Override protected void map(boolean on) {
        if (page.map() != on) zoom.reset();
        page.showPlan(on);
    }
    @Override protected String mapHint() {
        return switch (page.access().chart()) {
            case NONE -> "未携带地图";
            case OTHER -> "这张地图不适用于当前区域";
            case DEPOT -> "";
        };
    }
    int[] bagWindowPoint(int x, int y) {
        return atPoint((1920 - 322) / 2 + x, (logicalHeight() - 221) / 2 + 26 + y);
    }
    int[] sixthSlot() { return atPoint(1080, logicalHeight()-89); }

    int[] chartTab() { return tabCenter(true); }
    int[] atPoint(int x, int y) { return new int[]{screenX(x), screenY(y)}; }

    @Override protected boolean chartClick(int x, int y) {
        return zoom.press(x, y, logicalHeight());
    }

    @Override public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (!showMap()) return super.mouseDragged(mx, my, button, dx, dy);
        if (button == 0) zoom.drag(logicalX(mx), logicalY(my), logicalHeight());
        return true;
    }

    @Override public boolean mouseReleased(double mx, double my, int button) {
        zoom.release();
        return showMap() || super.mouseReleased(mx, my, button);
    }

    @Override protected boolean chartScroll(int x, int y, double delta) {
        return zoom.wheel(x, y, delta, logicalHeight());
    }

    @Override public void removed() {
        labels.clear();
        page.bag(false);
        super.removed();
    }

    private void text(GuiGraphics g, String text, int x, int y, int size, int color) {
        labels.draw(g, text, x, y, size, color, false);
    }

    @Override protected void chart(GuiGraphics g, int mx, int my, int height) {
        g.fill(12, 48, 1908, height - 14, 0xc5030506);
        g.renderOutline(12, 48, 1896, height - 62, 0xff3e4c52);
        // The scissor stack works in GUI units, independent of the virtual canvas pose.
        g.enableScissor(screenX(14), screenY(50), screenX(1906), screenY(height - 16));
        var pose = g.pose();
        pose.pushPose();
        try {
            pose.translate(960 + zoom.x(), PaperZoom.center(height) + zoom.y(), 0);
            pose.scale(zoom.scale(), zoom.scale(), 1);
            pose.translate(-320, -196, 0);
            g.fill(30, 56, 610, 336, 0x8f080907);
            drawDepot(g);
        } finally {
            pose.popPose();
            g.disableScissor();
        }
        int x = PaperZoom.LEFT, top = PaperZoom.top(height);
        g.fill(x - 3, top - 3, x + 23, top + 239, 0xd00b0e10);
        g.fill(x + 8, top + 24, x + 12, top + 212, 0xff414547);
        int pos = top + zoom.knob();
        g.fill(x + 4, pos - 6, x + 16, pos + 6, 0xffb8c7ce);
        for (int offset : new int[]{0, 216}) {
            int y = top + offset;
            boolean hot = mx >= x && mx < x + 20 && my >= y && my < y + 20;
            g.fill(x, y, x + 20, y + 20, hot ? 0xff606c72 : 0xff282d31);
            g.fill(x + 4, y + 9, x + 16, y + 11, 0xffc8d5d7);
            if (offset == 0) g.fill(x + 9, y + 4, x + 11, y + 16, 0xffc8d5d7);
        }
    }

    // Original schematic for FieldTemplate.DEPOT revision 1. Three grid squares separate the
    // western yard from the hall. The route crosses the gap in the wall and the low ceiling.
    private void drawDepot(GuiGraphics g) {
        g.fill(32, 58, 608, 334, 0xffdedcc5);
        text(g, "转运仓", 50, 69, 18, INK);
        text(g, "平面图    /    01", 130, 74, 12, INK);
        g.fill(50, 99, 590, 100, INK);
        int x = 54, y = 117, unit = 26;
        int wall = x + 3 * unit, east = x + 11 * unit;
        g.fill(wall, y, east, y + 7 * unit, 0xffc6c9b4);
        for (int i = 0; i <= 15; i++) g.fill(x + i * unit, y, x + i * unit + 1, y + 7 * unit, 0x40919b88);
        for (int j = 0; j <= 7; j++) g.fill(x, y + j * unit, x + 15 * unit, y + j * unit + 1, 0x40919b88);
        g.renderOutline(x, y, 15 * unit + 1, 7 * unit + 1, RULE);
        g.fill(wall, y, wall + 6, y + 3 * unit, INK);
        g.fill(wall, y + 4 * unit, wall + 6, y + 5 * unit, INK);
        g.fill(wall, y + 6 * unit, wall + 6, y + 7 * unit, INK);
        g.renderOutline(wall, y + 5 * unit, 6, unit, INK);
        g.fill(wall - 3, y + 3 * unit, wall + 9, y + 3 * unit + 3, ACCENT);
        g.fill(wall - 3, y + 4 * unit - 3, wall + 9, y + 4 * unit, ACCENT);
        g.fill(x + 7 * unit, y + 3 * unit, x + 9 * unit, y + 4 * unit, 0xffc3ae88);
        for (int i = 0; i < 9; i++) {
            int u = x + 7 * unit + i * 6;
            g.fill(u, y + 3 * unit, u + 2, y + 4 * unit, 0xffa78d62);
        }
        for (int i = 0; i < 3; i++) {
            int u = x + 10 * unit + i * 8;
            g.fill(u, y + 3 * unit, u + 1, y + 4 * unit, INK);
        }
        text(g, "西院", 76, 199, 13, INK);
        text(g, "转运大厅", 208, 153, 15, INK);
        text(g, "东侧空地", 362, 199, 13, INK);
        text(g, "低顶", 248, 228, 12, ACCENT);
        text(g, "前门", 146, 201, 11, ACCENT);
        text(g, "窗", 146, 254, 11, INK);
        text(g, "台阶", 304, 174, 11, INK);
        g.fill(464, 117, 465, 299, RULE);
        text(g, "N", 522, 122, 14, INK);
        for (int i = 0; i < 22; i++) {
            g.fill(527 - i / 3, 148 + i, 528, 149 + i, INK);
            g.fill(528, 148 + i, 529 + i / 3, 149 + i, RULE);
        }
        g.fill(527, 164, 529, 189, INK);
        g.fill(485, 218, 500, 222, INK);
        text(g, "墙体", 513, 213, 12, INK);
        g.renderOutline(485, 241, 15, 6, INK);
        text(g, "窗户", 513, 237, 12, INK);
        g.fill(485, 265, 500, 273, 0xffa78d62);
        text(g, "限高区", 513, 261, 12, INK);
        text(g, "DEPOT     /     01", 50, 311, 10, INK);
    }
}
