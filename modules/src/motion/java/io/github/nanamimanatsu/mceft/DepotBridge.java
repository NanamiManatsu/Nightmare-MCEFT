package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.environment.MapCourse.Phase;
import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import io.github.nanamimanatsu.mceft.storage.StashService.View;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

import java.util.UUID;

/** Only linked into runMotionClient. Reuse the normal client commands, UI and accepted step stream. */
public final class DepotBridge {
    private DepotBridge() {}

    public record Contact(long sequence, long millis, String floor, String gait) {}
    public record Visit(UUID subscription, Phase phase, long millis, long remaining, int door, Contact step) {}

    public static Visit visit() {
        var map = Mceft.MAP;
        var state = map.state();
        if (state == null || state.progress() == null) return null;
        var last = map.latestSelf();
        return new Visit(state.subscription(), state.progress().phase(), state.elapsedMs(), state.progress().remainingMs(),
                map.openness().getOrDefault("front", -1), last == null ? null : new Contact(last.sequence(),
                last.elapsedMs(), last.surface().key(), last.gait().name()));
    }

    public static void fieldHud(UUID subscription) { MapCommands.fieldHud(subscription); }
    public static UUID subscription() { return Mceft.MAP.subscription(); }
    public static View view() { return Mceft.INBOX.view(); }
    public static boolean waiting() { return Mceft.INBOX.waiting(); }
    public static String status() { return Mceft.INBOX.status(); }
    public static Screen bag(java.util.List<String> keys, int shortcut) {
        var screen = new StashScreen(true);
        screen.keyNames(keys);
        if (shortcut >= 0) screen.directUse(shortcut);
        return screen;
    }

    public static int[] pointer(Screen screen) {
        var mc = Minecraft.getInstance();
        var layout = StashLayout.fit(screen.width, screen.height);
        var window = mc.getWindow();
        return new int[] { layout.x(mc.mouseHandler.xpos() * screen.width / window.getScreenWidth()),
                layout.y(mc.mouseHandler.ypos() * screen.height / window.getScreenHeight()) };
    }

    public static int[] center(Entry item) {
        var screen = (StashScreen) Minecraft.getInstance().screen;
        var layout = StashLayout.fit(screen.width, screen.height);
        boolean packed = item.container() != null;
        boolean rig = packed && view().items().stream().anyMatch(
                i -> i.id().equals(item.container()) && "rig".equals(i.slot()));
        var panel = StashLayout.ContainerPanel.measure(rig ? 126 : 0,189,0);
        int left = packed ? StashLayout.gridLeft(rig ? "rig" : "bag") : StashLayout.X;
        int top = packed ? (rig ? panel.rig() : panel.bag()) + 20 : StashLayout.Y;
        int x = layout.screenX(left + item.grid().x() * StashLayout.CELL + StashLayout.CELL / 2);
        int y = layout.screenY(top + item.grid().y() * StashLayout.CELL + StashLayout.CELL / 2);
        return new int[] {x, y};
    }

    /** Scripted modifier, real hit testing, drag release and stash round trip. Not a hardware test. */
    public static void click(Entry item, int button, boolean ctrl) {
        var screen = (StashScreen) Minecraft.getInstance().screen;
        var target = center(item);
        int x = target[0], y = target[1];
        if (!screen.click(x, y, button, ctrl, false)) throw new IllegalStateException("Missed " + item.template().key());
        screen.mouseReleased(x, y, button);
    }

    public static void command(String operation) {
        Minecraft.getInstance().player.connection.sendCommand("mceft " + operation);
    }
}
