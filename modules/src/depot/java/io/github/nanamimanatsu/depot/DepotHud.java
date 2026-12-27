package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.DepotBridge;
import io.github.nanamimanatsu.mceft.motion.MotionBody;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

import java.util.Locale;

final class DepotHud {
    private static final int WHITE = 0xffeaf1ed, MUTED = 0xffafbfbe, GREEN = 0xffa4df88, GOLD = 0xffffca70;

    static void draw(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.screen != null || mc.player == null || !mc.isLocalServer()) return;
        var g = event.getGuiGraphics();
        var run = Depot.session;
        // Keep the panel above the vanilla hearts and hotbar if it cannot fit to their left.
        int y = g.guiHeight() - (g.guiWidth() < 560 ? 145 : 94);
        if (run == null || run.frame == null) {
            if (!Depot.CHECK) {
                text(g, 10, y + 24, GOLD, Depot.message);
                text(g, 10, y + 36, WHITE, "F6  开始 " + Depot.route.label + "    F7  切换样本");
            }
            return;
        }
        var frame = run.frame;
        MotionBody.State state = frame.body();
        var visit = DepotBridge.visit();
        g.fill(7, y, 182, y + 87, 0xd00c1215);
        g.fill(7, y, 9, y + 87, state.obstructed() ? GOLD : GREEN);
        text(g, 15, y + 6, WHITE, "DEPOT   /   " + run.route.label + "   ·   " + DepotControls.label());
        text(g, 15, y + 20, MUTED, String.format(Locale.ROOT, "%.2f kg   力量 %d   耐力 %d",
                frame.carry().grams() / 1000.0, frame.carry().strength(), frame.carry().endurance()));
        text(g, 15, y + 34, WHITE, state.sprint() ? "冲刺" : "步速");
        int bars = Math.round((float) (state.walkSpeed() * 20));
        for (int i = 0; i < 15; i++) g.fill(41 + i * 5, y + 35, 45 + i * 5, y + 41, i < bars ? GREEN : 0xff405052);
        text(g, 123, y + 34, state.obstructed() ? GOLD : WHITE, state.prone() ? "卧姿" : "姿态 " + (state.icon() + 1) + "/7");
        text(g, 15, y + 48, WHITE, "体力");
        g.fill(41, y + 49, 115, y + 55, 0xff405052);
        g.fill(41, y + 49, 41 + (int) (74 * state.stamina() / state.capacity()), y + 55, state.stamina() <= 15 ? GOLD : GREEN);
        text(g, 120, y + 48, WHITE, String.format(Locale.ROOT, "%.0f/%.1f", state.stamina(), state.capacity()));
        String contact = visit == null || visit.step() == null ? "—" : visit.step().sequence() + "  " + visit.step().floor();
        text(g, 15, y + 62, MUTED, String.format(Locale.ROOT, "%.2f 格   落脚 %s", frame.distance(), contact));
        String hint = switch (frame.traversal().phase()) {
            case WINDUP -> "准备起跳";
            case JUMP -> "跳跃";
            case CLIMB -> "攀爬";
            case VAULT -> "翻越";
            case FALL -> "下落";
            case FREE -> state.obstructed() ? "上方空间不足" : state.lean() < 0 ? "左倾"
                    : state.lean() > 0 ? "右倾" : state.stopped() ? "停步"
                    : run.route == DepotRoute.AIR ? "空格  /  起跳或越障" : "前门  /  低顶  /  台阶";
        };
        hint = switch (frame.lateral().phase()) {
            case CENTER -> "收回侧倾";
            case STEP -> "侧步";
            case ROLL -> "卧姿侧滚";
            case RETURN -> "回位";
            case SLIDE -> "滑步";
            case FREE -> hint;
        };
        text(g, 15, y + 74, GOLD, hint);
        if (!Depot.CHECK) {
            int x = g.guiWidth() - 172;
            int top = g.guiWidth() < 420 ? 48 : 10;
            text(g, x, top, WHITE, "滚轮 调速   C + 滚轮 调姿");
            text(g, x, top + 13, WHITE, "C 蹲起   Q / E 侧倾   Tab 开包");
            text(g, x, top + 26, WHITE, "左 Shift 冲刺   Caps Lock 慢走");
            text(g, x, top + 39, GOLD, "F8 退出路线");
        }
    }

    private static void text(GuiGraphics graphics, int x, int y, int color, String value) {
        graphics.drawString(Minecraft.getInstance().font, value, x, y, color);
    }

    private DepotHud() {}
}
