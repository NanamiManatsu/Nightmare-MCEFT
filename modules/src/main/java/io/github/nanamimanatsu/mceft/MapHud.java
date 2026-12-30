package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.SoundBank;
import io.github.nanamimanatsu.mceft.audio.step.StepMixer;
import io.github.nanamimanatsu.mceft.environment.RouteLayout;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Gate;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Phase;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

/** A presentation of the last server decision. No client-side extraction timer. */
record MapHud(String room, String title, String detail, String value, int accent, float filled) {
    private static final int CYAN = 0xff80d6e4;
    private static final int GREEN = 0xffa5ed8b;
    private static final int AMBER = 0xffffbd69;

    static String contact(StepChannel step, SoundBank bank) {
        var layers = new java.util.StringJoiner(" + ");
        var mix = step.mix();
        if (mix.primary() > 0)
            layers.add(layer(StepMixer.key(step.surface(), step.gait()), mix.primary(), bank));
        if (mix.secondary() > 0)
            layers.add(layer(StepMixer.secondaryKey(step.surface(), step.gait()), mix.secondary(), bank));
        if (mix.gear() > 0) layers.add(layer(StepMixer.gearKey(step.gait()), mix.gear(), bank));
        return layers.toString();
    }

    private static String layer(String key, int level, SoundBank bank) {
        return key + " " + level + "%" + (bank.has(key) ? "" : "（缺少采样）");
    }

    static MapHud describe(MapChannel.State state, String room, boolean cancelled, double x, double y, double z) {
        return describe(RouteLayout.demo(), state, room, cancelled, x, y, z);
    }

    static MapHud describe(RouteLayout layout, MapChannel.State state, String room, boolean cancelled,
                           double x, double y, double z) {
        var anchor = state.anchor();
        var progress = state.progress();
        if (progress.phase() == Phase.SEEK_SPAWN) {
            var west = anchor.center(layout.gate(Gate.WEST).spawn());
            var east = anchor.center(layout.gate(Gate.EAST).spawn());
            boolean nearWest = west.distance(x, y, z) <= east.distance(x, y, z);
            return new MapHud(room, "进入任一出生区", (nearWest ? "最近西门  " : "最近东门  ")
                    + (nearWest ? west : east).coordinates(), "待分组", CYAN, 0);
        }
        var gate = progress.exit();
        var target = layout.gate(gate);
        String name = gate == Gate.WEST ? "西门" : "东门";
        if (progress.phase() == Phase.COUNTDOWN) {
            long tenths = (progress.remainingMs() + 99) / 100;
            return new MapHud(room, name + "  /  正在撤离", "留在区域内，离开将取消计时",
                    tenths / 10 + "." + tenths % 10 + " 秒", GREEN,
                    1 - (float) progress.remainingMs() / target.holdMs());
        }
        var point = anchor.center(target.exit());
        String title = cancelled ? "撤离取消  /  返回" + name : "前往" + name + "  /  停留 " + target.holdMs() / 1000 + " 秒";
        return new MapHud(room, title, "X " + point.x() + "   Y " + point.y() + "   Z " + point.z(),
                (int) Math.ceil(point.distance(x, y, z)) + " 格", cancelled ? AMBER : CYAN, 0);
    }

    void draw(GuiGraphics g, Font font) {
        int x = 8, y = 9;
        int labels = font.width(title) + font.width(value) + 44;
        int w = Math.min(g.guiWidth() - 16, Math.max(Math.max(210, font.width(detail) + 20), font.width(room) + labels));
        String shown = font.plainSubstrByWidth(room, Math.max(0, w - labels));
        int left = x + 10, right = x + w - 9;
        g.fill(x, y, x + w, y + 33, 0xe40b1319);
        g.fill(x, y, x + 2, y + 33, accent);
        g.fill(x + 2, y, x + w, y + 1, 0x566e8590);
        int separator = left + font.width(shown) + 7;
        g.drawString(font, shown, left, y + 6, accent, false);
        g.fill(separator, y + 6, separator + 1, y + 15, 0xff52636b);
        g.drawString(font, title, separator + 8, y + 6, 0xfff1f5f7, false);
        g.drawString(font, value, right - font.width(value), y + 6, accent, false);
        g.drawString(font, detail, left, y + 19, 0xffb3c5cd, false);
        if (filled > 0) {
            g.fill(x + 2, y + 31, x + w, y + 33, 0xff35443d);
            g.fill(x + 2, y + 31, x + 2 + Math.round((w - 2) * filled), y + 33, accent);
        }
    }
}
