package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.DepotBridge;
import io.github.nanamimanatsu.mceft.motion.MotionKeys;
import io.github.nanamimanatsu.mceft.motion.ControlFiles;
import io.github.nanamimanatsu.mceft.motion.MotionInput;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.Path;

import static io.github.nanamimanatsu.mceft.motion.ControlFiles.Selection.*;
import static io.github.nanamimanatsu.mceft.motion.MotionKeys.Focus.*;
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
    private static final ControlFiles.Library PROFILES = library();
    private final MotionKeys keys;
    private ControlFiles.Selection current;
    private MotionKeys.Focus previousFocus;
    private final LocalPlayer player;
    private final CameraType original;
    private final Avatar avatar;
    private final DepotSession session;
    private Screen bag;
    private double previousLean, lean;
    private boolean focused = Depot.CHECK || MC.isWindowActive();

    private DepotControls(DepotSession session) {
        this.session = session;
        current = PROFILES.trial(Depot.CHECK);
        keys = new MotionKeys(PROFILES.select(current), session.trace::signal);
        session.trace.record(session.trace.now(), "profile", current.name());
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
        old.session.trace.save();
    }

    static void resize(EntityEvent.Size event) {
        if (active != null) active.avatar.resize(event);
    }

    static void send() {
        if (active != null) {
            active.syncFocus();
            active.flush();
        }
    }

    private void flush() {
        session.input.offer(keys.sample(session.trace.now()), player.getYRot(), player.getXRot());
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
        active.syncFocus();
    }

    private static ControlFiles.Library library() {
        try {
            var result = ControlFiles.load(Path.of(System.getProperty("mceft.motion.controls")));
            if (result.personal().isEmpty()) {
                if (Depot.CHECK) throw new IllegalStateException("P unavailable. Cannot certify a personal replay.");
                Depot.LOG.warn("No local control profiles. Using project defaults for this manual trial.");
            }
            return result;
        } catch (IOException ex) {
            throw new IllegalStateException("Trial controls failed verification", ex);
        }
    }

    static String label() { return active == null ? "" : active.current == PERSONAL ? "P" : "B"; }

    private void select(ControlFiles.Selection which) {
        if (which == PERSONAL && PROFILES.personal().isEmpty()) {
            MC.gui.setOverlayMessage(Component.literal("未找到个人按键方案"), false);
            return;
        }
        session.input.offer(MotionInput.STOP, player.getYRot(), player.getXRot());
        keys.select(PROFILES.select(which));
        current = which;
        session.trace.record(session.trace.now(), "profile", current.name());
    }

    private void syncFocus() {
        var focus = !focused ? OTHER : MC.screen == null ? FIELD : MC.screen == bag ? BAG : OTHER;
        if (previousFocus != focus) {
            session.trace.record(session.trace.now(), "focus", focus.name());
            keys.focus(focus);
            previousFocus = focus;
            if (focus != FIELD) flush();
        }
    }

    private boolean edge(String key, int action) {
        syncFocus();
        if (key == null || action == GLFW_REPEAT) return false;
        long ms = session.trace.now();
        if (previousFocus == FIELD) session.trace.record(ms, action == GLFW_PRESS ? "down" : "up", key);
        if (action == GLFW_PRESS) keys.press(key, ms);
        if (action == GLFW_RELEASE) keys.release(key, ms);
        if (keys.takeInventory()) {
            if (MC.screen == null) {
                bag = DepotBridge.bag();
                MC.setScreen(bag);
            } else if (MC.screen == bag) {
                bag.onClose();
            }
            syncFocus();
            return true;
        }
        if (keys.takeDiscard() && MC.screen == bag && bag instanceof DepotBag probe) {
            int[] pos = DepotBridge.pointer(bag);
            var target = probe.depot$target(pos[0], pos[1]);
            session.trace.probe(ms, target == null ? null : target.template().key());
            if (target != null) {
                player.displayClientMessage(Component.literal("试验场仅验证丢弃输入，物品保留"), true);
                return true;
            }
            // Leave Delete to editable fields. An empty Ctrl+right-click must not open a menu.
            return !"Delete".equals(key);
        }
        return false;
    }

    public static boolean key(long window, int key, int action) {
        if (window != MC.getWindow().getWindow() || MC.player == null) return false;
        if (MC.screen == null && Depot.shortcut(key, action)) return true;
        if (!owns(MC.player)) return false;
        if (MC.screen == null && (key == GLFW_KEY_F9 || key == GLFW_KEY_F10)) {
            if (action == GLFW_PRESS && active.focused) active.select(key == GLFW_KEY_F9 ? PERSONAL : DEFAULT);
            return true;
        }
        if (active.edge(DepotDevice.key(key), action)) return true;
        if (MC.screen != null) return false;
        return key != GLFW_KEY_ESCAPE && key != GLFW_KEY_T && key != GLFW_KEY_SLASH
                && key != GLFW_KEY_F1 && key != GLFW_KEY_F2 && key != GLFW_KEY_F3 && key != GLFW_KEY_F11;
    }

    public static boolean button(long window, int button, int action) {
        if (window != MC.getWindow().getWindow() || !owns(MC.player)) return false;
        return active.edge(DepotDevice.button(button), action) || MC.screen == null;
    }

    public static boolean scroll(long window, double amount) {
        if (window != MC.getWindow().getWindow() || !owns(MC.player) || MC.screen != null) return false;
        active.syncFocus();
        if (active.focused) {
            long ms = active.session.trace.now();
            active.session.trace.record(ms, "wheel", Double.toString(amount));
            active.keys.scroll(amount, ms);
        }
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
