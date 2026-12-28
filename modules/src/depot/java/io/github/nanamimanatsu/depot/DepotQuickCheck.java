package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.DepotBridge;
import io.github.nanamimanatsu.mceft.motion.Loadout;
import io.github.nanamimanatsu.mceft.motion.MotionDriver;
import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import net.minecraft.client.Minecraft;

import java.util.function.Consumer;

import static io.github.nanamimanatsu.depot.DepotCheck.*;
import static org.lwjgl.glfw.GLFW.*;

/** Use the real inventory session before walking the ITEM route, then restore its loadout. */
final class DepotQuickCheck {
    private int stage, next;
    private Entry original;

    private void check(boolean ok, String message) {
        if (!ok) throw new IllegalStateException("Field quick use " + stage + " · " + message);
    }

    boolean step(Minecraft mc, MotionDriver.Frame frame, Consumer<String> capture) {
        if (frame.tick() < next || DepotBridge.waiting()) return false;
        var view = DepotBridge.view();
        var rig = Loadout.item(view,"mceft:field_rig");
        var flask = Loadout.item(view,"mceft:flask");
        int key = view.quickSlots().key(flask.id());
        check(!"rejected".equals(DepotBridge.status()), "inventory rejected");
        check(mc.player.getInventory().selected == 2, "vanilla item selection");
        check(original == null || original.id().equals(flask.id()), "instance changed");
        check(flask.durability() == 100 && flask.remaining() == (stage < 11 ? 60 : 53), "resource or durability");
        switch (stage) {
            case 0 -> {
                original = flask;
                check(key < 0 && flask.container() == null, "unexpected starting binding");
                DepotBridge.command("equip " + rig.id());
            }
            case 1 -> {
                check("rig".equals(rig.slot()), "missing rig");
                DepotBridge.command("move " + flask.id() + " " + rig.id() + " main 0 0 0");
            }
            case 2 -> {
                check(rig.id().equals(flask.container()), "wrong parent");
                tap(GLFW_KEY_TAB);
            }
            case 3 -> {
                check(mc.screen != null && frame.input().blocked(), "bag missing");
                var window = mc.getWindow();
                var pos = DepotBridge.center(flask);
                ((DepotWheel)mc.mouseHandler).depot$move(window.getWindow(),
                        (pos[0]+.5)*window.getScreenWidth()/mc.screen.width,
                        (pos[1]+.5)*window.getScreenHeight()/mc.screen.height);
            }
            case 4 -> tap(GLFW_KEY_4);
            case 5 -> {
                check(key == 4 && frame.input().blocked(), "hover binding");
                tap(GLFW_KEY_TAB);
                mc.gui.getChat().clearMessages(false);
            }
            case 6 -> {
                check(mc.screen == null && key == 4 && !frame.input().blocked(), "bound after bag");
                capture.accept("quickField");
                key(GLFW_KEY_4,GLFW_PRESS);
            }
            case 7 -> {
                check(mc.screen == null && key == 4, "used before release");
                key(GLFW_KEY_4,GLFW_RELEASE);
            }
            case 8 -> {
                check(mc.screen != null && frame.input().blocked(), "amount missing");
                capture.accept("quickAmount");
            }
            case 9 -> tap(GLFW_KEY_ESCAPE);
            case 10 -> {
                check(mc.screen == null && !frame.input().blocked(), "cancel did not resume");
                tap(GLFW_KEY_4);
                check(mc.screen != null && mc.screen.charTyped('7',0), "quantity input");
                tap(GLFW_KEY_ENTER);
            }
            case 11 -> {
                check(mc.screen == null && key == 4 && !frame.input().blocked(), "use did not resume");
                mc.gui.getChat().clearMessages(false);
                capture.accept("quickSpent");
            }
            case 12 -> DepotBridge.command("move " + flask.id() + " root main " +
                    original.grid().x() + " " + original.grid().y() + " 0");
            case 13 -> {
                check(key < 0 && flask.container() == null, "stale binding");
                tap(GLFW_KEY_4);
                check(mc.screen == null, "used inaccessible flask");
                DepotBridge.command("unequip " + rig.id());
            }
            case 14 -> {
                check(rig.slot() == null && frame.carry().grams() == 0, "restore equipment");
                return true;
            }
            default -> throw new IllegalStateException("Quick use sequence ended");
        }
        stage++;
        next = frame.tick() + 5;
        return false;
    }
}
