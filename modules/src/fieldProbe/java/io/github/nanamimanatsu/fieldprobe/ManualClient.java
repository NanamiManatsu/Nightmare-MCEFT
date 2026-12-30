package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.FieldFootsteps;
import io.github.nanamimanatsu.mceft.FieldPlayback;
import io.github.nanamimanatsu.mceft.motion.Avatar;
import io.github.nanamimanatsu.mceft.motion.HeadLook;
import io.github.nanamimanatsu.mceft.motion.MotionInput;
import io.github.nanamimanatsu.mceft.motion.MotionKeys;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.nio.file.Path;

import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.*;
import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.Cue.*;

/** Physical input only. The optional verifier is created solely for a tagged, disposable smoke run. */
public final class ManualClient {
    private static ManualClient active;
    private final MotionKeys keys;
    private final PilotHud hud;
    private final FieldNotebook book = new FieldNotebook();
    private final HeadLook head = new HeadLook();
    private final ManualViewTrack path = new ManualViewTrack();
    private final ManualCheck check;
    private Bind binding;
    private Update view;
    private MotionInput sent = MotionInput.STOP;
    private FieldInput input;
    private Avatar avatar;
    private FieldPlayback ear;
    private CameraType perspective;
    private ConfirmScreen confirmation;
    private boolean bag, leave, home;
    private long serial, cameraTime;
    private float previousLean, lean;

    ManualClient(IEventBus bus, Path dir, MotionKeys keys) {
        this.keys = keys;
        check = ManualCheck.requested(dir);
        keys.focus(MotionKeys.Focus.OTHER);
        bus.addListener((RegisterPayloadHandlersEvent event) -> PeerProtocol.register(event, (p, m) -> {},
                this::bind, this::update, this::sound, gear -> book.receive(binding, gear)));
        hud = new PilotHud(bus, () -> binding, () -> view);
        NeoForge.EVENT_BUS.addListener(book::render);
        NeoForge.EVENT_BUS.addListener(this::tick);
        NeoForge.EVENT_BUS.addListener(this::steer);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> {
            if (view == null && binding == null) return;
            release();
            view = null;
            Minecraft.getInstance().stop();
        });
        NeoForge.EVENT_BUS.addListener((EntityEvent.Size event) -> {
            if (avatar != null) avatar.resize(event);
        });
    }

    private void bind(Bind next) {
        if (binding != null || home) throw new IllegalStateException("Duplicate manual field");
        binding = next;
        var receiver = new FieldFootsteps.Receiver(next.connection(), next.token(), next.actor(), next.raid(),
                next.dimension(), 0, false, true);
        ear = check != null && check.audio != null
                ? new FieldPlayback(receiver, check.audio) : new FieldPlayback(receiver);
    }

    private void update(Update next) {
        if (home) return;
        boolean current = switch (next.cue()) {
            case LOBBY -> binding == null;
            case HOME -> next.current(binding, 0);
            case ENTER, CROSS -> next.current(binding, view == null ? 0 : view.ms());
            default -> false;
        };
        if (!current) return;
        view = next;
        if (check != null && check.motion != null && next.cue() == CROSS) check.motion.mark("receive", next);
        if (check != null && check.jump != null && next.cue() == CROSS) check.jump.record(next, "receive", 0, 0);
        if (check != null && check.sound != null && next.cue() == CROSS) check.sound.record(next);
        if (next.cue() == CROSS && input != null)
            path.accept(next.ms(), System.nanoTime(), new Vec3(next.x(), next.y(), next.z()), next.gauges().jump());
        else path.clear();
    }

    private boolean here(Minecraft mc) {
        return binding != null && mc.level != null && mc.player != null
                && mc.player.level() == mc.level
                && mc.level.dimension().location().toString().equals(binding.dimension());
    }

    private void sound(Sound sound) {
        var mc = Minecraft.getInstance();
        if (ear != null && here(mc) && input != null && view.cue() == CROSS) {
            ear.update(mc);
            if (ear.receive(sound.contact(), view.ms()) && check != null && check.audio != null)
                check.heard(sound.contact());
        }
    }

    private void enter(Minecraft mc) {
        FieldPilot.local = FieldPilot.listenerPlayer = mc.player;
        perspective = mc.options.getCameraType();
        mc.options.setCameraType(CameraType.FIRST_PERSON);
        avatar = new Avatar(mc.player);
        input = new FieldInput(mc.player, keys);
        active = this;
        mc.player.setYRot(view.yaw());
        mc.player.setXRot(view.pitch());
        mc.gui.setOverlayMessage(Component.literal("转运仓试走   Tab 装备    4 指南针    F8 结束试走"), false);
        LogUtils.getLogger().info("Manual field active, profile=PERSONAL, verification={}", check != null);
    }

    private void release() {
        var mc = Minecraft.getInstance();
        if (active == this) active = null;
        if (confirmation != null && mc.screen == confirmation) mc.setScreen(null);
        confirmation = null;
        if (input != null) {
            input.close();
            input = null;
        }
        hud.clear();
        book.clear();
        if (avatar != null) {
            avatar.release();
            avatar = null;
            FieldPilot.local = FieldPilot.listenerPlayer = null;
            mc.options.setCameraType(perspective);
        }
        if (ear != null) {
            ear.close();
            LogUtils.getLogger().info("Manual field contacts {}", ear.evidence());
            ear = null;
        }
        binding = null;
        head.reset();
        path.clear();
    }

    private void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (view == null || mc.level == null || mc.player == null || mc.getConnection() == null) return;
        if (view.cue() == LOBBY) {
            if (mc.level.dimension() == Level.OVERWORLD && mc.screen == null && mc.getOverlay() == null)
                send(Op.READY, MotionInput.STOP);
            return;
        }
        if (view.cue() == HOME) {
            if (!home) {
                release();
                home = true;
                mc.player.displayClientMessage(Component.literal("试走已结束，已恢复主世界操作。断开连接可关闭试验专服。"), false);
                LogUtils.getLogger().info("Manual field home, controls released");
            }
            if (check != null && mc.level.dimension() == Level.OVERWORLD) check.home(mc);
            return;
        }
        if (!here(mc) || book.view() == null) return;
        if (input == null) enter(mc);
        var p = mc.player;
        p.setPos(view.x(), view.y(), view.z());
        p.setDeltaMovement(Vec3.ZERO);
        avatar.apply(view.height(), view.gauges().sprint(), view.gauges().prone());
        previousLean = lean;
        lean = view.lean();
        ear.update(mc);
        input.update();
        if (view.cue() == ENTER) {
            if (mc.screen == null && mc.getOverlay() == null) send(Op.READY, MotionInput.STOP);
            return;
        }
        if (check != null) check.step(mc, view, book);
        if (!here(mc) || input == null) return;
        if (bag && !(mc.screen instanceof PaperScreen)) bag(mc, false);
        if (!input.paused() && keys.takeInventory()) bag(mc, !bag);
        book.update(view.navigation(), p.getYRot(), keys);
        var frame = keys.sample(input.time());
        if (input.takeInterruption() || leave || input.paused() || bag) frame = MotionInput.STOP;
        send(leave ? Op.LEAVE : bag ? Op.BAG : Op.SAMPLE, frame);
        if (check != null && check.motion != null) check.motion.mark("tick", view);
    }

    private void bag(Minecraft mc, boolean open) {
        bag = open;
        if (open) book.open(mc);
        else book.close(mc);
        input.bag(open);
    }

    // Coalesce all physical key edges in the frame. The regular tick still owns action
    // edges, interruption barriers, and the heartbeat. The server consumes one motion step.
    private void steer(RenderFrameEvent.Pre event) {
        if (active != this || view.cue() != CROSS || leave || !input.canSteer()) return;
        var mc = Minecraft.getInstance();
        if (!here(mc) || mc.getConnection() == null || mc.screen != null || mc.getOverlay() != null) return;
        if (check != null && check.motion != null) check.motion.steer(view);
        var axes = keys.direction();
        if (!axes.blocked() && (axes.forward() != sent.forward() || axes.right() != sent.right())) {
            send(Op.SAMPLE, axes);
            if (check != null && check.motion != null) check.motion.mark("steer", view);
        }
    }

    private void send(Op op, MotionInput keys) {
        sent = keys;
        var player = Minecraft.getInstance().player;
        for (var packet : ManualFrames.split(keys))
            PacketDistributor.sendToServer(new Intent(view.token(), view.cue(), ++serial, packet,
                    (float) HeadLook.shortest(player.getYRot()), Math.clamp(player.getXRot(), -90, 90), op, 0));
    }

    static boolean requestLeave() {
        var client = active;
        var mc = Minecraft.getInstance();
        if (client == null || client.view.cue() != CROSS || mc.screen != null || !FieldInput.owns()) return false;
        client.confirmation = new ConfirmScreen(client::decide,
                Component.literal("结束本次试走？"), Component.literal("放弃临时角色并返回主世界。原整合包和存档不受影响。"),
                Component.literal("结束试走"), Component.literal("继续"));
        mc.setScreen(client.confirmation);
        client.input.update();
        return true;
    }

    private void decide(boolean abandon) {
        var mc = Minecraft.getInstance();
        if (active != this || confirmation == null || mc.screen != confirmation) return;
        confirmation = null;
        mc.setScreen(null);
        leave = abandon;
        input.update();
    }

    public static boolean turn(LocalPlayer player, double x, double y) {
        var c = active;
        if (c == null || player != FieldPilot.local || !FieldInput.owns()) return false;
        if (c.input.paused() || Minecraft.getInstance().screen != null || !Double.isFinite(x) || !Double.isFinite(y)) return true;
        // Isolate the two scripted lanes from real cursor motion. Middle-look still uses its normal dispatcher.
        if (c.check != null && c.check.audio != null && !c.keys.looking()) return true;
        var a = c.keys.mouse(x, y);
        if (c.keys.looking()) c.head.turn(a.yaw() * .15, a.pitch() * .15, player.isSprinting(), player.getXRot());
        else {
            double yaw = a.yaw();
            if (c.view.gauges().prone()) {
                float from = player.getYRot();
                yaw = (c.avatar.turn(from, from + (float) (yaw * .15)) - from) / .15;
            }
            player.turn(yaw, a.pitch());
        }
        return true;
    }

    public static HeadLook.Angles look() {
        if (active == null || !FieldInput.owns()) return null;
        long now = System.nanoTime();
        active.head.advance(active.cameraTime == 0 ? 0 : (now - active.cameraTime) * 1e-9, active.keys.looking());
        active.cameraTime = now;
        return active.head.offset();
    }

    public static Vec3 eye(LocalPlayer player, Vec3 eye, float partial) {
        var c = active;
        if (c == null || c.view.cue() != CROSS || player != FieldPilot.local || !FieldInput.owns()) return eye;
        long now = System.nanoTime();
        var feet = c.path.sample(now);
        if (feet == null) return eye;
        // Replace just the tick-interpolated feet, retaining the host eye-height transition.
        var base = player.getPosition(partial);
        var delta = feet.subtract(base).add(0, c.path.dip(), 0);
        double square = delta.lengthSqr();
        boolean safe = square >= 1e-12 && square <= .64
                && player.level().noCollision(player, new AABB(eye, eye).inflate(.12).expandTowards(delta));
        if (c.check != null && c.check.motion != null)
            c.check.motion.frame(now, c.view.ms(), base, safe ? feet : base);
        var result = safe ? eye.add(delta) : eye;
        if (c.check != null && c.check.jump != null)
            c.check.jump.record(c.view, "frame", safe ? feet.y : base.y, result.y);
        return result;
    }

    public static double lean(float partial) {
        return active == null ? 0 : active.previousLean + (active.lean - active.previousLean) * partial;
    }
}
