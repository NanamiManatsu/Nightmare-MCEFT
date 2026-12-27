package io.github.nanamimanatsu.packprobe;

import io.github.nanamimanatsu.packprobe.mixin.MouseFeed;
import net.minecraft.client.Minecraft;

import static org.lwjgl.glfw.GLFW.*;

/** Feed only the isolated game's own handlers. Never synthesize OS input. */
public final class StashMouse {
    private static long target;
    private static int modifier;
    private final Minecraft mc;
    private final MouseFeed mouse;

    StashMouse(Minecraft mc) {
        this.mc = mc;
        mouse = (MouseFeed) mc.mouseHandler;
    }

    public static boolean sampled(long handle, int key) {
        return modifier != 0 && key == modifier && handle == target;
    }

    record Point(double x, double y) {}

    void move(Point at) {
        var screen = mc.screen;
        var window = mc.getWindow();
        double scale = Math.min(screen.width / 1920.0, screen.height / 1080.0);
        double x = (screen.width - 1920 * scale) / 2 + scale * at.x();
        double y = Math.max(0, (screen.height - 1200 * scale) / 2) + scale * at.y();
        mouse.mceftCheck$move(window.getWindow(), x * window.getScreenWidth() / screen.width,
                y * window.getScreenHeight() / screen.height);
        mc.mouseHandler.handleAccumulatedMovement();
    }

    void button(int button, int action, int key) {
        int mods = switch (key) {
            case GLFW_KEY_LEFT_CONTROL, GLFW_KEY_RIGHT_CONTROL -> GLFW_MOD_CONTROL;
            case GLFW_KEY_LEFT_ALT, GLFW_KEY_RIGHT_ALT -> GLFW_MOD_ALT;
            case 0 -> 0;
            default -> throw new IllegalArgumentException("Unexpected modifier");
        };
        target = mc.getWindow().getWindow();
        modifier = key;
        try {
            mouse.mceftCheck$button(target, button, action, mods);
        } finally {
            modifier = 0;
            target = 0;
        }
    }

    void click(Point at, int button, int key) {
        move(at);
        button(button, GLFW_PRESS, key);
        button(button, GLFW_RELEASE, key);
    }

    void drag(Point from, Point to, int key) {
        move(from);
        button(0, GLFW_PRESS, key);
        move(to);
    }

    void release(int key) {
        button(0, GLFW_RELEASE, key);
    }
}
