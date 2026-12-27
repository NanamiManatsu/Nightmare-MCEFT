package io.github.nanamimanatsu.fieldprobe;


import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.fieldprobe.mixin.FieldKeyRead;
import io.github.nanamimanatsu.fieldprobe.mixin.FieldMouseFeed;
import io.github.nanamimanatsu.mceft.motion.MotionInput;
import io.github.nanamimanatsu.mceft.motion.MotionKeys;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.neoforged.fml.ModList;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;

import static io.github.nanamimanatsu.mceft.motion.MotionInput.Action.*;
import static org.lwjgl.glfw.GLFW.*;

/** Invoke callbacks only on the isolated client. Verify every mapping, including keys with no action here. */
final class ControlExercise {
    private final Path dir;
    private final MotionKeys keys;
    private FieldInput input;
    private int hostStep, delay, tested;
    private String saved;
    private double stopped = Double.NaN;
    private boolean checkedBag;

    ControlExercise(Path dir, MotionKeys keys, boolean personal) {
        require(personal && dir.equals(Path.of("").toAbsolutePath()) && Files.isRegularFile(dir.resolveSibling("field")),
                "Use the isolated launcher with the personal test profile");
        this.dir = dir;
        this.keys = keys;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("C15 " + reason);
    }

    private static String settings(Minecraft mc) {
        return String.join("\n", Arrays.stream(mc.options.keyMappings)
                .map(k -> k.getName() + "\t" + k.getKey().getName()).sorted().toList());
    }

    private static String queues(Minecraft mc) {
        return String.join("\t", Arrays.stream(mc.options.keyMappings).map(k -> {
            var raw = (FieldKeyRead) k;
            return k.getName() + "=" + raw.field$held() + "/" + raw.field$pending();
        }).sorted().toList());
    }

    private static void key(int code, int action) {
        var mc = Minecraft.getInstance();
        mc.keyboardHandler.keyPress(mc.getWindow().getWindow(), code, 0, action, 0);
    }

    void walk(boolean down) { key(GLFW_KEY_W, down ? GLFW_PRESS : GLFW_RELEASE); }

    void tap(int code) {
        key(code, GLFW_PRESS);
        key(code, GLFW_RELEASE);
    }

    private static void button(int button, int action, int mods) {
        var mc = Minecraft.getInstance();
        ((FieldMouseFeed) mc.mouseHandler).field$buttonEvent(mc.getWindow().getWindow(), button, action, mods);
    }

    private static void scroll(double amount) {
        var mc = Minecraft.getInstance();
        ((FieldMouseFeed) mc.mouseHandler).field$scrollEvent(mc.getWindow().getWindow(), 0, amount);
    }

    private void picture(Minecraft mc, String title) throws IOException {
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(dir.resolve(title + ".png"));
        }
    }

    private void write(String file, String content) throws IOException {
        Files.writeString(dir.resolve(file), content + "\n", StandardOpenOption.CREATE_NEW);
    }

    boolean host(Minecraft mc, boolean after) throws IOException {
        if (delay-- > 0) return false;
        if (hostStep == 0) {
            if (mc.screen != null || mc.getOverlay() != null || !after && mc.player.tickCount < 220) return false;
            require(!FieldInput.owns(), "still routing field keys");
            if (!after) {
                saved = settings(mc);
                write("keys.tsv", saved);
                write("mods.tsv", String.join("\n", ModList.get().getMods().stream()
                        .map(m -> m.getModId() + "\t" + m.getVersion()).sorted().toList()));
            }
            require(saved.equals(settings(mc)) && mc.mouseHandler.isMouseGrabbed(), "host input not restored");
            picture(mc, after ? "returned" : "outside");
            int selected = mc.player.getInventory().selected;
            scroll(1);
            require(mc.player.getInventory().selected != selected, "host wheel blocked");
            scroll(-1);
            require(mc.player.getInventory().selected == selected, "host wheel did not reverse");
            var before = queues(mc);
            key(GLFW_KEY_R, GLFW_PRESS);
            require(!before.equals(queues(mc)), "host R blocked");
            key(GLFW_KEY_R, GLFW_RELEASE);
        } else if (hostStep == 1) {
            require(mc.screen != null && mc.screen.getClass().getName().endsWith("$GuapiScreen"), "CAD did not open");
            mc.screen.onClose();
            tap(GLFW_KEY_E);
        } else if (hostStep == 2) {
            require(mc.screen instanceof InventoryScreen, "host inventory blocked");
            picture(mc, after ? "HOME" : "LOBBY");
            mc.player.closeContainer();
        } else {
            require(mc.screen == null && mc.mouseHandler.isMouseGrabbed() && saved.equals(settings(mc)), "mouse or keys changed");
            if (after) {
                require(checkedBag && tested > 5, "incomplete controls");
                write("controls.ok", "PERSONAL host field bag host");
            }
            return true;
        }
        delay = 6;
        hostStep++;
        return false;
    }

    void enter(Minecraft mc) {
        require(input == null, "double activation");
        input = new FieldInput(mc.player, keys);
        hostStep = 0;
    }

    void release() {
        if (input != null) {
            input.close();
            input = null;
        }
    }

    void update() { input.update(); }
    void bag(boolean open) { input.bag(open); }
    long time() { return input.time(); }

    boolean checkKeys(Minecraft mc) {
        require(FieldInput.owns() && mc.screen == null, "lost focus to external mod");
        if (!mc.isWindowActive()) return false;
        if (++tested == 1) {
            int slot = mc.player.getInventory().selected;
            var host = queues(mc);
            for (int code : new int[] {GLFW_KEY_R, GLFW_KEY_U, GLFW_KEY_M, GLFW_KEY_KP_ADD, GLFW_KEY_E,
                    GLFW_KEY_I, GLFW_KEY_RIGHT_SHIFT, GLFW_KEY_1, GLFW_KEY_T}) {
                key(code, GLFW_PRESS);
                require(host.equals(queues(mc)), "key leaked on press " + code);
                key(code, GLFW_REPEAT);
                key(code, GLFW_RELEASE);
                require(host.equals(queues(mc)), "key leaked on release " + code);
            }
            button(2, GLFW_PRESS, 0);
            require(keys.looking(), "middle mouse did not engage");
            button(2, GLFW_RELEASE, 0);
            require(!keys.looking(), "middle mouse held after release");
            scroll(-.5);
            scroll(-.5);
            scroll(1);
            var sample = keys.sample(time());
            require(sample.actions().equals(List.of(RIGHT, SLOWER, FASTER)), "expected lean and wheel " + sample);
            require(mc.player.getInventory().selected == slot && host.equals(queues(mc)), "host wheel or buttons leaked");
            // Press W across a focus boundary. Neither the previous press nor an OS repeat should move the body.
            walk(true);
            boolean focused = mc.isWindowActive();
            try {
                mc.setWindowActive(false);
                require(keys.sample(time()).equals(MotionInput.STOP), "focus loss did not block movement");
                mc.setWindowActive(true);
            } finally {
                mc.setWindowActive(focused);
            }
            key(GLFW_KEY_W, GLFW_REPEAT);
            require(keys.sample(time()).equals(MotionInput.IDLE), "stuck key after focus change");
            walk(false);
            LogUtils.getLogger().info("C15 field queues unchanged, personal lean, wheel, middle mouse and focus passed");
        }
        return tested >= 12;
    }

    void inspectBag(Minecraft mc, double x) {
        if (Double.isNaN(stopped)) {
            stopped = x;
            var before = queues(mc);
            walk(true);
            tap(GLFW_KEY_DELETE);
            require(!keys.takeDiscard(), "default discard in personal profile");
            key(GLFW_KEY_LEFT_CONTROL, GLFW_PRESS);
            button(1, GLFW_PRESS, GLFW_MOD_CONTROL);
            button(1, GLFW_RELEASE, GLFW_MOD_CONTROL);
            key(GLFW_KEY_LEFT_CONTROL, GLFW_RELEASE);
            require(keys.takeDiscard() && !keys.takeDiscard() && before.equals(queues(mc)), "discard chord not isolated");
            walk(false);
        }
        require(Math.abs(stopped - x) < .001 && keys.sample(time()).equals(MotionInput.STOP), "moving with bag open");
        checkedBag = true;
    }
}
