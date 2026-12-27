package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.motion.MotionDevice;
import io.github.nanamimanatsu.mceft.motion.MotionKeys;
import net.minecraft.Util;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;

import static org.lwjgl.glfw.GLFW.*;

/** Input belongs to a single live field player, never to a key in the host options file. */
public final class FieldInput implements AutoCloseable {
    private static FieldInput current;
    private final LocalPlayer player;
    private final MotionKeys keys;
    private boolean bag, paused, unfocused;
    private long last;

    FieldInput(LocalPlayer player, MotionKeys keys) {
        if (current != null || player == null || player != FieldPilot.local)
            throw new IllegalStateException("No unique active pilot");
        this.player = player;
        this.keys = keys;
        unfocused = !Minecraft.getInstance().isWindowActive();
        keys.focus(MotionKeys.Focus.FIELD);
        KeyMapping.releaseAll();
        current = this;
        update();
    }

    long time() { return last = Math.max(last + 1, Util.getMillis()); }

    public static boolean owns() {
        var mc = Minecraft.getInstance();
        return current != null && mc != null && mc.player == current.player && FieldPilot.local == current.player
                && mc.level != null && mc.level.dimension().location().getNamespace().equals("mceft_fields");
    }

    private static FieldInput active(long handle) {
        if (!owns()) return null;
        var mc = Minecraft.getInstance();
        return mc.getWindow().getWindow() == handle && mc.screen == null && mc.getOverlay() == null ? current : null;
    }

    void bag(boolean value) {
        bag = value;
        update();
    }

    public static void window(boolean active) {
        if (!owns()) return;
        current.unfocused = !active;
        current.update();
    }

    void update() {
        var mc = Minecraft.getInstance();
        boolean blocked = unfocused || !owns() || mc.screen != null || mc.getOverlay() != null;
        if (paused != blocked) KeyMapping.releaseAll();
        paused = blocked;
        keys.focus(paused ? MotionKeys.Focus.OTHER : bag ? MotionKeys.Focus.BAG : MotionKeys.Focus.FIELD);
    }

    private boolean edge(String name, int action) {
        if (action == GLFW_RELEASE && name != null) keys.release(name, time());
        if (action == GLFW_PRESS && name != null) keys.press(name, time());
        return true;
    }

    public static boolean keyboard(long window, int code, int action) {
        var input = active(window);
        if (input == null || code == GLFW_KEY_ESCAPE || code == GLFW_KEY_F11 || code == GLFW_KEY_F2) return false;
        return input.edge(MotionDevice.key(code), action);
    }

    public static boolean mouse(long window, int button, int action) {
        var input = active(window);
        return input != null && input.edge(MotionDevice.button(button), action);
    }

    public static boolean wheel(long window, double vertical) {
        var input = active(window);
        if (input == null) return false;
        input.keys.scroll(vertical, input.time());
        return true;
    }

    @Override public void close() {
        if (current == this) {
            current = null;
            keys.focus(MotionKeys.Focus.OTHER);
            KeyMapping.releaseAll();
        }
    }
}
