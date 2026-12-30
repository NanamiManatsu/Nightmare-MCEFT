package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.fieldprobe.mixin.FieldMouseFeed;
import io.github.nanamimanatsu.mceft.domain.Placement;
import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import net.minecraft.client.Minecraft;

import java.util.function.Consumer;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.check;
import static io.github.nanamimanatsu.fieldprobe.ManualCheck.tap;
import static org.lwjgl.glfw.GLFW.*;

/** Exercise the client mouse dispatcher, including the drag threshold and a held button across ticks. */
final class ManualDragCheck {
    private int age, step, since;
    private double oldX, oldY;

    private static void move(Minecraft mc, int[] p) {
        var w = mc.getWindow();
        ((FieldMouseFeed) mc.mouseHandler).field$moveEvent(w.getWindow(),
                p[0] * (double) w.getScreenWidth() / w.getGuiScaledWidth(),
                p[1] * (double) w.getScreenHeight() / w.getGuiScaledHeight());
    }

    private static void button(Minecraft mc, int action) {
        ((FieldMouseFeed) mc.mouseHandler).field$buttonEvent(mc.getWindow().getWindow(), 0, action, 0);
    }

    private static void grip(Minecraft mc, int[] from, int[] to) {
        move(mc, from);
        button(mc, GLFW_PRESS);
        move(mc, to);
    }

    private static Entry item(FieldNotebook book, String key) {
        return book.view().items().stream().filter(e -> e.template().key().equals("mceft:" + key))
                .findFirst().orElseThrow();
    }

    private static void checkCell(FieldNotebook book, String key, int x, int y, Placement.Rotation rotation) {
        var e = item(book, key);
        check(CampaignTeams.BAG.value().equals(e.container())
                && new Placement.Grid("main", x, y, rotation).equals(e.grid()), "lost field placement " + key);
    }

    boolean advance(Minecraft mc, FieldNotebook book, Consumer<String> capture) {
        if (step == 19) return true;
        if (++age - since < 4) return false;
        check(age - since < 120, "missing grid acknowledgement at " + step);
        var screen = (PaperScreen) mc.screen;
        var version = book.view().version();
        switch (step) {
            case 0 -> tap(GLFW_KEY_TAB);
            case 1 -> {
                check(version == 1 && book.view().items().size() == 4, "manual kit");
                oldX = mc.mouseHandler.xpos();
                oldY = mc.mouseHandler.ypos();
                grip(mc, screen.atPoint(819, 541), screen.atPoint(1078, 541)); // occupied side pocket
            }
            case 2 -> {
                capture.accept("blocked");
                button(mc, GLFW_RELEASE);
                grip(mc, screen.atPoint(819, 541), screen.atPoint(882, 541));
                FieldInput.window(false);
                button(mc, GLFW_RELEASE);
                FieldInput.window(true);
            }
            case 3 -> {
                grip(mc, screen.atPoint(819, 541), screen.atPoint(882, 541));
                tap(GLFW_KEY_TAB);
            }
            case 4 -> {
                check(screen == null, "bag did not close during drag");
                button(mc, GLFW_RELEASE);
                tap(GLFW_KEY_TAB);
            }
            case 5 -> {
                check(version == 1, "cancelled field move committed");
                // Grip the lower half of a 1x2 cell. The resulting anchor must be one row above the pointer.
                grip(mc, screen.atPoint(819, 604), screen.atPoint(945, 667));
            }
            case 6 -> {
                check(version == 1, "moved before release");
                capture.accept("grip");
                button(mc, GLFW_RELEASE);
            }
            case 7 -> {
                if (version < 2) return false;
                checkCell(book, "cell", 2, 1, Placement.Rotation.NORMAL);
                check(item(book, "cell").charge() == 72, "lost cell charge");
                // A complete press, move and release between rendered frames must work too.
                grip(mc, screen.atPoint(1078, 541), screen.sixthSlot());
                button(mc, GLFW_RELEASE);
            }
            case 8 -> {
                check(version == 2, "shortcut drag mutated inventory");
                check(book.page().access().compassSlot() == 6, "fast drag missed slot assignment");
                grip(mc, screen.atPoint(1078, 541), screen.atPoint(1008, 541));
                tap(GLFW_KEY_R);
                button(mc, GLFW_RELEASE);
            }
            case 9 -> {
                if (version < 3) return false;
                checkCell(book, "field_compass", 3, 0, Placement.Rotation.QUARTER_TURN);
                check(book.page().access().compassSlot() == 6, "binding lost after update");
                move(mc, screen.atPoint(720, 565));
                for (int i = 0; i < 2; i++) {
                    button(mc, GLFW_PRESS);
                    button(mc, GLFW_RELEASE);
                }
            }
            case 10 -> {
                capture.accept("window");
                grip(mc, screen.bagWindowPoint(290,94), screen.bagWindowPoint(94,94));
                button(mc, GLFW_RELEASE);
            }
            case 11 -> {
                if (version < 4) return false;
                checkCell(book, "depot_plan", 1, 1, Placement.Rotation.NORMAL);
                tap(GLFW_KEY_TAB);
            }
            case 12 -> {
                check(screen == null, "floating bag not closed");
                tap(GLFW_KEY_TAB);
            }
            case 13 -> {
                check(version == 4 && book.view().items().size() == 4, "reopen changed carried gear");
                checkCell(book, "cell", 2, 1, Placement.Rotation.NORMAL);
                checkCell(book, "field_compass", 3, 0, Placement.Rotation.QUARTER_TURN);
                checkCell(book, "depot_plan", 1, 1, Placement.Rotation.NORMAL);
                capture.accept("placed");
                ((FieldMouseFeed) mc.mouseHandler).field$moveEvent(mc.getWindow().getWindow(), oldX, oldY);
                tap(GLFW_KEY_TAB);
            }
            case 14 -> tap(GLFW_KEY_4);
            case 15 -> {
                check(!book.page().compass(), "old shortcut reappeared");
                tap(GLFW_KEY_6);
            }
            case 16 -> {
                check(book.page().compass(), "new shortcut did not follow the compass");
                capture.accept("rebound");
                tap(GLFW_KEY_6);
            }
            case 17 -> check(!book.page().compass() && mc.player.getInventory().isEmpty(), "host bag leaked");
            case 18 -> check(mc.screen == null, "movement still blocked");
            default -> throw new IllegalStateException("manual drag step");
        }
        step++;
        since = age;
        return false;
    }
}
