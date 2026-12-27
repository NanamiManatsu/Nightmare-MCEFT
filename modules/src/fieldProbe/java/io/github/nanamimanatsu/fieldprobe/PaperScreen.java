package io.github.nanamimanatsu.fieldprobe;


import io.github.nanamimanatsu.mceft.FieldLabels;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The drawing accepts no world, roster, player, marker list or live door state. */
final class PaperScreen extends Screen {
    private static final int TEXT = 0xffe9eeea, MUTED = 0xff9baaa9, GOLD = 0xffe4c584;
    private static final int INK = 0xff283e3c, ACCENT = 0xff945132, RULE = 0xff919b88;
    private final CarriedNavigation.Selection page;
    private final FieldLabels labels = new FieldLabels();

    PaperScreen(CarriedNavigation.Selection page) {
        super(Component.literal("行囊与地图"));
        this.page = page;
    }

    private float scale() { return Math.min(width / 640f, height / 360f); }
    private int x(double mx) { return (int) Math.floor((mx - width * .5) / scale() + 320); }
    private int y(double my) { return (int) Math.floor((my - height * .5) / scale() + 180); }

    @Override public boolean isPauseScreen() { return false; }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        if (button != 0 || y(my) < 26 || y(my) >= 54) return false;
        int x = x(mx);
        if (x >= 570 && x < 608) onClose();
        else if (x >= 32 && x < 132) page.showPlan(false);
        else if (x >= 134 && x < 234) page.showPlan(true);
        else return false;
        return true;
    }

    @Override public void removed() {
        labels.clear();
        page.bag(false);
        super.removed();
    }

    private void text(GuiGraphics g, String text, int x, int y, int size, int color) {
        labels.draw(g, text, x, y, size, color, false);
    }

    private void tab(GuiGraphics g, int x, String title, boolean selected, boolean enabled, int mx, int my) {
        boolean hover = enabled && mx >= x && mx < x + 100 && my >= 26 && my < 54;
        g.fill(x, 26, x + 100, 54, selected ? 0xffdedbcc : hover ? 0xff465655 : 0xff273437);
        text(g, title, x + 14, 33, 13, selected ? 0xff121d1e : enabled ? TEXT : 0xff839090);
    }

    @Override public void render(GuiGraphics g, int mx, int my, float partialTick) {
        g.fill(0, 0, width, height, 0xe003090c);
        var pose = g.pose();
        pose.pushPose();
        try {
            pose.translate(width * .5, height * .5, 0);
            pose.scale(scale(), scale(), 1);
            pose.translate(-320, -180, 0);
            g.fill(28, 22, 612, 338, 0xff0e171a);
            g.renderOutline(28, 22, 584, 316, 0xff526364);
            int x = x(mx), y = y(my);
            tab(g, 32, "随身物品", !page.map(), true, x, y);
            tab(g, 134, "地图", page.map(), page.access().chart() == CarriedNavigation.Chart.DEPOT, x, y);
            g.fill(570, 26, 608, 54, x >= 570 && x < 608 && y >= 26 && y < 54 ? 0xff914536 : 0xff592721);
            text(g, "×", 583, 31, 16, TEXT);
            if (page.map()) drawDepot(g);
            else inventory(g);
        } finally {
            pose.popPose();
        }
    }

    private void inventory(GuiGraphics g) {
        var kit = page.access();
        text(g, "导航装备", 52, 82, 19, TEXT);
        g.fill(52, 117, 588, 118, 0xff3b4849);
        text(g, "纸质地图", 52, 139, 13, MUTED);
        text(g, switch (kit.chart()) {
            case NONE -> "未携带";
            case OTHER -> "货场平面图";
            case DEPOT -> "转运仓平面图";
        }, 187, 138, 15, TEXT);
        text(g, "指南针", 52, 190, 13, MUTED);
        text(g, kit.compassSlot() < 0 ? "未绑定" : "快捷栏   " + kit.compassSlot(), 187, 189, 15, TEXT);
        g.fill(52, 256, 588, 257, 0xff3b4849);
        text(g, switch (kit.chart()) {
            case NONE -> "需要携带转运仓平面图。";
            case OTHER -> "携带的地图不适用于此区域。";
            case DEPOT -> "选择上方的地图页查看平面图。";
        }, 52, 281, 13, GOLD);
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
