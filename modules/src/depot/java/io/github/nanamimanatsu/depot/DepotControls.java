package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.DepotBridge;
import io.github.nanamimanatsu.mceft.motion.MotionKeys;
import io.github.nanamimanatsu.mceft.motion.MotionKeys.Key;
import net.minecraft.client.CameraType;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.EntityEvent;

import static org.lwjgl.glfw.GLFW.*;

/** All hooks except the server's size event are scoped to this one local player during a visit. */
public final class DepotControls {
    private static final Minecraft MC = Minecraft.getInstance();
    private static DepotControls active;
    private final MotionKeys keys = new MotionKeys();
    private final LocalPlayer player;
    private final CameraType original;
    private final Avatar avatar;
    private final DepotSession session;
    private Screen bag;
    private double previousLean, lean;
    private boolean focused = Depot.CHECK || MC.isWindowActive();

    private DepotControls(DepotSession session) {
        this.session = session;
        player = MC.player;
        avatar = new Avatar(player);
        original = MC.options.getCameraType();
        MC.options.setCameraType(CameraType.FIRST_PERSON);
        KeyMapping.releaseAll();
        player.setDeltaMovement(Vec3.ZERO);
    }

    static void start(DepotSession session) {
        active = new DepotControls(session);
        session.active = true;
    }

    static void stop() {
        var old = active;
        if (old == null) return;
        if (old.bag != null && MC.screen == old.bag) MC.setScreen(null);
        active = null;
        old.avatar.release();
        MC.options.setCameraType(old.original);
        KeyMapping.releaseAll();
    }

    static void resize(EntityEvent.Size event) {
        if (active != null) active.avatar.resize(event);
    }

    static void send() {
        if (active != null) {
            active.keys.block(!active.focused || MC.screen != null); // Screen focus always wins.
            active.flush();
        }
    }

    private void flush() {
        session.input.offer(keys.sample(), player.getYRot(), player.getXRot());
    }

    public static boolean owns(Player player) {
        return active != null && active.player == player && MC.player == player && !active.session.cancelled;
    }

    public static boolean retainBag(Object screen) {
        if (active == null || active.bag != screen) return false;
        active.bag = null;
        return true;
    }

    public static void windowFocus(boolean focused) {
        // A replay supplies its own focus transitions. It never needs to take OS focus back.
        if (!Depot.CHECK) focus(focused);
    }

    static void focus(boolean focused) {
        if (active == null) return;
        active.focused = focused;
        active.keys.block(!focused || MC.screen != null);
        if (!focused) active.flush();
    }

    private static Key binding(int key) {
        return switch (key) {
            case GLFW_KEY_W -> Key.W;
            case GLFW_KEY_A -> Key.A;
            case GLFW_KEY_S -> Key.S;
            case GLFW_KEY_D -> Key.D;
            case GLFW_KEY_C -> Key.C;
            case GLFW_KEY_Q -> Key.Q;
            case GLFW_KEY_E -> Key.E;
            case GLFW_KEY_CAPS_LOCK -> Key.CAPS;
            case GLFW_KEY_LEFT_SHIFT -> Key.SHIFT;
            case GLFW_KEY_LEFT_ALT -> Key.ALT;
            default -> null;
        };
    }

    public static boolean key(long window, int key, int action) {
        if (window != MC.getWindow().getWindow() || MC.player == null) return false;
        if (MC.screen == null && Depot.shortcut(key, action)) return true;
        if (!owns(MC.player)) return false;
        if (key == GLFW_KEY_TAB && (MC.screen == null || MC.screen == active.bag)) {
            if (action == GLFW_PRESS && active.focused) {
                if (MC.screen == null) {
                    active.keys.block(true);
                    active.flush();
                    active.bag = DepotBridge.bag();
                    MC.setScreen(active.bag);
                } else {
                    active.bag.onClose();
                }
            }
            return true;
        }
        Key mapped = binding(key);
        if (mapped != null) {
            active.keys.block(MC.screen != null || !active.focused);
            if (action == GLFW_PRESS) active.keys.press(mapped);
            if (action == GLFW_RELEASE) active.keys.release(mapped);
        }
        if (MC.screen != null) return false;
        // Keep pause, chat, screenshots and system controls. Do not forward gameplay keys to vanilla.
        return key != GLFW_KEY_ESCAPE && key != GLFW_KEY_T && key != GLFW_KEY_SLASH
                && key != GLFW_KEY_F1 && key != GLFW_KEY_F2 && key != GLFW_KEY_F3 && key != GLFW_KEY_F11;
    }

    public static boolean scroll(long window, double amount) {
        if (window != MC.getWindow().getWindow() || !owns(MC.player) || MC.screen != null) return false;
        if (active.focused) active.keys.scroll(amount);
        return true;
    }

    public static boolean travel(Player player) {
        if (!owns(player)) return false;
        var frame = active.session.frame;
        active.previousLean = active.lean;
        if (frame != null) {
            var pos = frame.feet();
            active.lean = frame.body().lean();
            active.avatar.apply(frame.body().height(), frame.body().sprint());
            player.setPos(pos.x, pos.y, pos.z);
            player.setOnGround(frame.ground());
            player.calculateEntityAnimation(false);
        }
        player.setDeltaMovement(Vec3.ZERO);
        return true;
    }

    public static Vec3 offset(Vec3 eye, float yaw, float partialTick) {
        if (active == null) return Vec3.ZERO;
        double value = active.previousLean + (active.lean - active.previousLean) * partialTick;
        return Avatar.shift(yaw, Avatar.limit(active.player, eye, yaw, value));
    }
}
