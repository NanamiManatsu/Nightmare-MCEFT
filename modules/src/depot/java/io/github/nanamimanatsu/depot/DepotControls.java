package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.motion.Avatar;
import io.github.nanamimanatsu.mceft.DepotBridge;
import io.github.nanamimanatsu.mceft.motion.MotionKeys;
import io.github.nanamimanatsu.mceft.motion.MotionDevice;
import io.github.nanamimanatsu.mceft.motion.ControlFiles;
import io.github.nanamimanatsu.mceft.motion.MotionInput;
import io.github.nanamimanatsu.mceft.motion.HeadLook;
import io.github.nanamimanatsu.mceft.motion.Traversal;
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
import net.minecraft.world.phys.AABB;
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
    private double previousLean, lean, previousRoll, roll;
    private final StepView steps = new StepView();
    private final HeadLook head = new HeadLook();
    private long cameraTime;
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

    static java.util.List<String> slotLabels() { return active.keys.slotLabels(); }

    static String label() { return active == null ? "" : active.current == PERSONAL ? "P" : "B"; }

    private void select(ControlFiles.Selection which) {
        if (which == PERSONAL && PROFILES.personal().isEmpty()) {
            MC.gui.setOverlayMessage(Component.literal("未找到个人按键方案"), false);
            return;
        }
        session.input.offer(MotionInput.STOP, player.getYRot(), player.getXRot());
        keys.select(PROFILES.select(which));
        current = which;
        head.reset();
        session.trace.record(session.trace.now(), "profile", current.name());
    }

    private void syncFocus() {
        var focus = !focused ? OTHER : MC.screen == null ? FIELD : MC.screen == bag ? BAG : OTHER;
        if (previousFocus != focus) {
            session.trace.record(session.trace.now(), "focus", focus.name());
            keys.focus(focus);
            previousFocus = focus;
            if (focus != FIELD) {
                head.reset();
                flush();
            }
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
                bag = DepotBridge.bag(keys.slotLabels(), -1);
                MC.setScreen(bag);
            } else if (MC.screen == bag) {
                bag.onClose();
            }
            syncFocus();
            return true;
        }
        int binding = keys.takeBinding();
        if (binding >= 0 && MC.screen == bag && bag instanceof io.github.nanamimanatsu.mceft.StashScreen screen)
            return screen.bindHovered(binding);
        int shortcut = keys.takeShortcut();
        if (shortcut >= 0 && previousFocus == FIELD && MC.screen == null) {
            var view = DepotBridge.view();
            if (view != null && !DepotBridge.waiting() && view.quickSlots().resolve(shortcut,view.items()) != null) {
                bag = DepotBridge.bag(keys.slotLabels(), shortcut);
                MC.setScreen(bag);
                syncFocus();
            }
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
        if (active.edge(MotionDevice.key(key), action)) return true;
        if (MC.screen != null) return false;
        return key != GLFW_KEY_ESCAPE && key != GLFW_KEY_T && key != GLFW_KEY_SLASH
                && key != GLFW_KEY_F1 && key != GLFW_KEY_F2 && key != GLFW_KEY_F3 && key != GLFW_KEY_F11;
    }

    public static boolean button(long window, int button, int action) {
        if (window != MC.getWindow().getWindow() || !owns(MC.player)) return false;
        return active.edge(MotionDevice.button(button), action) || MC.screen == null;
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

    static double mouseScale() { return .15 * PROFILES.select(active.current).sensitivity() / .7; }

    public static void turn(LocalPlayer player, double x, double y) {
        if (!owns(player)) {
            player.turn(x, y);
            return;
        }
        if (!active.focused || MC.screen != null || !Double.isFinite(x) || !Double.isFinite(y)) return;
        var angles = active.keys.mouse(x, y);
        if (active.keys.looking()) {
            // The 0.15 conversion matches Entity.turn in this client. Only the camera receives it.
            active.head.turn(angles.yaw() * .15, angles.pitch() * .15, player.isSprinting(), player.getXRot());
        } else {
            double turn = angles.yaw();
            var frame = active.session.frame;
            if (frame != null && frame.body().prone()) {
                float from = player.getYRot();
                turn = (active.avatar.turn(from, from + (float) (turn * .15)) - from) / .15;
            }
            player.turn(turn, angles.pitch());
        }
    }

    public static HeadLook.Angles camera() {
        long now = System.nanoTime();
        double dt = active.cameraTime == 0 ? 0 : (now - active.cameraTime) * 1e-9;
        active.cameraTime = now;
        active.head.advance(dt, active.keys.looking());
        return active.head.offset();
    }

    public static boolean travel(Player player) {
        if (!owns(player)) return false;
        var frame = active.session.frame;
        active.previousLean = active.lean;
        active.previousRoll = active.roll;
        if (frame != null) {
            var pos = frame.feet();
            if (active.session.route == DepotRoute.GRADE)
                active.steps.sample(pos.y, frame.ground() && !frame.body().prone()
                        && frame.traversal().phase() == Traversal.Phase.FREE);
            active.lean = frame.body().lean();
            active.roll = frame.lateral().roll();
            active.avatar.apply(frame.body().height(), frame.body().sprint(), frame.body().prone());
            if (frame.turnBlocked()) player.setYRot(frame.baseYaw());
            player.setPos(pos.x, pos.y, pos.z);
            player.yBodyRot = frame.bodyYaw();
            player.setOnGround(frame.ground());
            player.calculateEntityAnimation(false);
        }
        player.setDeltaMovement(Vec3.ZERO);
        return true;
    }

    public static float roll(float partialTick) {
        return active == null ? 0 : (float) (45 * (active.previousRoll + (active.roll - active.previousRoll) * partialTick));
    }

    public static Vec3 offset(Vec3 eye, float yaw, float partialTick) {
        if (active == null) return Vec3.ZERO;
        double value = active.previousLean + (active.lean - active.previousLean) * partialTick;
        var side = Avatar.shift(yaw, Avatar.limit(active.player, eye, yaw, value));
        double dy = active.steps.correction(partialTick);
        if (dy == 0) return side;
        var path = new AABB(eye, eye).inflate(.12).expandTowards(side.add(0, dy, 0));
        return active.player.level().noCollision(active.player, path) ? side.add(0, dy, 0) : side;
    }
}
