package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.DepotBridge;
import io.github.nanamimanatsu.mceft.TrailHud;
import io.github.nanamimanatsu.mceft.QuickBar;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Phase;
import io.github.nanamimanatsu.mceft.motion.MotionBody;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderGuiLayerEvent;

import java.util.Locale;

final class DepotHud {
    private static final int WHITE = 0xffeaf1ed, MUTED = 0xffafbfbe, GREEN = 0xffa4df88, GOLD = 0xffffca70;

    private static final TrailHud GAUGES = new TrailHud();
    private static final QuickBar QUICK = new QuickBar();

    static void hideHost(RenderGuiLayerEvent.Pre event) {
        var mc = Minecraft.getInstance();
        TrailHud.hide(event, mc.isLocalServer() && DepotControls.owns(mc.player));
    }

    static void clear() { GAUGES.clear(); QUICK.clear(); }

    static void draw(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.screen != null || mc.player == null || !mc.isLocalServer() || mc.options.hideGui) return;
        var g = event.getGuiGraphics();
        var run = Depot.session;
        int y = g.guiHeight() - 145;
        if (run == null || run.frame == null) {
            if (!Depot.CHECK) {
                text(g, 10, y + 24, GOLD, Depot.message);
                text(g, 10, y + 36, WHITE, "F6  开始 " + Depot.route.label + "    F7  切换样本    F8  退出    F3  数据");
            }
            return;
        }
        var frame = run.frame;
        MotionBody.State state = frame.body();
        if (!DepotControls.owns(mc.player)) return;
        var visit = DepotBridge.visit();
        var inventory = DepotBridge.view();
        if (inventory != null) QUICK.draw(g,DepotControls.slotLabels(),inventory,inventory.quickSlots(),-1);
        GAUGES.draw(g, state.height(), state.prone(), state.sprint(), state.walkSpeed() / frame.carry().walkBase(),
                state.stamina(), state.capacity(), frame.traversal().hands(), frame.traversal().handsCapacity(),
                visit != null && visit.phase() == Phase.COUNTDOWN ? visit.remaining() : -1);
        if (Depot.CHECK && !run.demonstration.isEmpty()) {
            int x = (g.guiWidth() - mc.font.width(run.demonstration)) / 2;
            g.fill(x - 6, 34, g.guiWidth() - x + 6, 52, 0xd00c1215);
            text(g, x, 39, WHITE, run.demonstration);
        }
        if (!mc.getDebugOverlay().showDebugScreen()) return;
        int stanceHeight = (int) Math.ceil(151 * Math.min(g.guiWidth() / 1920., g.guiHeight() / 1080.));
        y = Math.max(6, g.guiHeight() - stanceHeight - 109);
        g.fill(7, y, 182, y + 101, 0xd00c1215);
        g.fill(7, y, 9, y + 101, state.obstructed() ? GOLD : GREEN);
        text(g, 15, y + 6, WHITE, "DEPOT   /   " + run.route.label + "   ·   " + DepotControls.label());
        text(g, 15, y + 20, MUTED, String.format(Locale.ROOT, "%.2f kg   力量 %d   耐力 %d",
                frame.carry().grams() / 1000.0, frame.carry().strength(), frame.carry().endurance()));
        text(g, 15, y + 34, WHITE, state.sprint() ? "冲刺" : "步速");
        int bars = Math.round((float) (state.walkSpeed() * 20));
        for (int i = 0; i < 15; i++) g.fill(41 + i * 5, y + 35, 45 + i * 5, y + 41, i < bars ? GREEN : 0xff405052);
        text(g, 123, y + 34, state.obstructed() ? GOLD : WHITE, state.prone() ? "卧姿" : "姿态 " + (state.icon() + 1) + "/7");
        gauge(g, y + 48, "手部", frame.traversal().hands(), frame.traversal().handsCapacity(), 0xff8bc7df);
        gauge(g, y + 62, "身体", state.stamina(), state.capacity(), 0xffacceb1);
        String contact = visit == null || visit.step() == null ? "—" : visit.step().sequence() + "  " + visit.step().floor();
        text(g, 15, y + 76, MUTED, String.format(Locale.ROOT, "%.2f 格   落脚 %s", frame.distance(), contact));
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
        text(g, 15, y + 88, GOLD, hint);
        if (!Depot.CHECK) {
            int x = g.guiWidth() - 172;
            int top = g.guiWidth() < 420 ? 48 : 10;
            text(g, x, top, WHITE, "滚轮 调速   C + 滚轮 调姿");
            text(g, x, top + 13, WHITE, "C 蹲起   Q / E 侧倾   Tab 开包");
            text(g, x, top + 26, WHITE, "左 Shift 冲刺   Caps Lock 慢走");
            text(g, x, top + 39, GOLD, "F8 退出路线");
        }
    }

    private static void gauge(GuiGraphics g, int y, String label, double value, double limit, int color) {
        text(g, 15, y, WHITE, label);
        g.fill(41, y + 1, 111, y + 7, 0xff405052);
        g.fill(41, y + 1, 41 + (int) Math.round(70 * value / limit), y + 7, value <= 15 ? GOLD : color);
        text(g, 115, y, WHITE, String.format(Locale.ROOT, "%.1f/%.1f", value, limit));
    }

    private static void text(GuiGraphics graphics, int x, int y, int color, String value) {
        graphics.drawString(Minecraft.getInstance().font, value, x, y, color);
    }

    private DepotHud() {}
}
