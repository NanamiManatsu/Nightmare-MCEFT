package io.github.nanamimanatsu.fieldprobe;


import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.motion.*;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.UUID;

import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.*;
import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.Cue.*;
import static org.lwjgl.glfw.GLFW.*;

/** Two views of the same physical keys. No keyboard mapping is edited, even temporarily. */
public final class RecoveryClient {
    private static final Logger LOG = LogUtils.getLogger();
    private static RecoveryClient control;

    private final Minecraft mc = Minecraft.getInstance();
    private final Path dir;
    private final int n;
    private final ControlProfile profile;
    private final ControlExercise pack;
    private boolean scriptKey;
    private MotionKeys keys;
    private final long until = Util.getMillis() + 215_000;
    private long clock, serial, disconnected;
    private Bind binding;
    private Update view;
    private PilotHud hud;
    private Cue stage;
    private Avatar avatar;
    private int age, step, ticks;
    private boolean reconnecting, readyToLose, passedHost, passedKeys, replayed, done;
    private double stoppedAt;
    private long previous;

    RecoveryClient(IEventBus bus, Path dir, int n, ControlProfile profile, ControlFiles.Selection selection,
                   ControlExercise pack) {
        this.pack = pack;
        if (pack != null) NeoForge.EVENT_BUS.addListener(
                (net.neoforged.neoforge.client.event.ViewportEvent.ComputeCameraAngles event) -> {
                    if (stage == LOBBY || stage == HOME) PeerClient.aimAtPeer(event);
                });
        this.dir = dir;
        this.n = n;
        this.profile = profile;
        keys = new MotionKeys(profile, ignored -> {});
        keys.focus(MotionKeys.Focus.OTHER);
        LOG.info("C10 client {} profile={}", n, selection);
        bus.addListener((RegisterPayloadHandlersEvent event) -> PeerProtocol.register(event, (p, m) -> {},
                this::bind, this::receive, ignored -> { throw new IllegalStateException("Unexpected feed"); },
                ignored -> { throw new IllegalStateException("Unexpected carried gear"); }));
        hud = new PilotHud(bus, () -> binding, () -> view);
        NeoForge.EVENT_BUS.addListener(this::tick);
        NeoForge.EVENT_BUS.addListener((EntityEvent.Size event) -> {
            if (avatar != null) avatar.resize(event);
        });
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }

    private void bind(Bind next) {
        if (binding != null) {
            require(n == 1 && stage == BACK && binding.actor().equals(next.actor()) && binding.raid().equals(next.raid())
                    && binding.dimension().equals(next.dimension()) && !binding.connection().equals(next.connection())
                    && !binding.token().equals(next.token()), "stale/foreign subscription");
            // A late held direction must not reach the body on the new connection.
            PacketDistributor.sendToServer(new Intent(binding.token(), RESUME, ++serial,
                    new MotionInput(-1, 0, false, List.of()), 90, 0, Op.SAMPLE, 0));
            replayed = true;
        }
        // A key-up in a disconnected screen belongs to vanilla. Start with a clean input router.
        keys = new MotionKeys(profile, ignored -> {});
        keys.focus(MotionKeys.Focus.OTHER);
        binding = next;
    }

    private void receive(Update message) {
        if (message.cue() == RUN || message.cue() == RESUME) {
            require(binding != null && binding.token().equals(message.token()) && message.ms() >= previous,
                    "wrong live subscription");
            previous = message.ms();
        }
        view = message;
    }

    private long time() { return clock = Math.max(clock + 1, Util.getMillis()); }

    public static boolean key(long window, int code, int action) {
        var target = control;
        // Background windows do not drive the live player's keyboard. Only this replay's
        // own calls may drive its independent script while FieldInput guards actual hardware.
        if (target == null || target.pack != null && !target.scriptKey || window != target.mc.getWindow().getWindow()
                || target.mc.player != FieldPilot.local || target.mc.screen != null) return false;
        var key = MotionDevice.key(code);
        if (key == null || code == GLFW_KEY_ESCAPE || code == GLFW_KEY_F11 || code == GLFW_KEY_F2) return false;
        if (action == GLFW_PRESS) target.keys.press(key, target.time());
        if (action == GLFW_RELEASE) target.keys.release(key, target.time());
        return true;
    }

    private void key(int code, int action) {
        scriptKey = true;
        try {
            mc.keyboardHandler.keyPress(mc.getWindow().getWindow(), code, 0, action, 0);
        } finally {
            scriptKey = false;
        }
    }

    private void tap(int code) {
        key(code, GLFW_PRESS);
        key(code, GLFW_RELEASE);
    }

    private void release() {
        hud.clear();
        control = null;
        if (pack != null) pack.release();
        keys.focus(MotionKeys.Focus.OTHER);
        if (avatar != null) avatar.release();
        avatar = null;
        FieldPilot.local = null;
    }

    private void reconnect() {
        require(readyToLose && !reconnecting, "unexpected disconnect");
        long now = Util.getMillis();
        if (disconnected == 0) {
            release();
            view = null;
            disconnected = now;
            LOG.info("C10 client {} off socket", n);
        }
        // These delays exercise the two sides of the exit timer. Neither is a gameplay limit.
        if (now - disconnected < (n == 1 ? 1200 : 13500)) return;
        reconnecting = true;
        int port = Integer.parseInt(System.getProperty("mceft.peer.port"));
        require(port >= 1024 && port <= 65535, "invalid local port");
        var server = new ServerData("M3", "127.0.0.1:" + port, ServerData.Type.OTHER);
        ConnectScreen.startConnecting(new TitleScreen(), mc, new ServerAddress("127.0.0.1", port), server, false, null);
    }

    private void tick(ClientTickEvent.Post event) {
        if (done) return;
        try {
            require(Util.getMillis() < until, "client timeout");
            if (++ticks % 100 == 0) LOG.info("C10 client {} stage={} step={} screen={} x={} h={} lean={}", n, stage, step,
                    mc.screen == null ? "-" : mc.screen.getClass().getSimpleName(), view == null ? null : view.x(),
                    view == null ? 0 : view.height(), view == null ? 0 : view.lean());
            if (mc.screen instanceof DisconnectedScreen) {
                reconnect();
                return;
            }
            if (view == null || mc.player == null || mc.level == null || mc.getConnection() == null) return;
            if (stage != view.cue()) {
                if (stage == RESUME) require(step == 2, "no restored frame");
                stage = view.cue();
                step = age = 0;
                LOG.info("C10 client {} {} at {} ms={} hp={} stamina={}", n, stage, mc.level.dimension().location(),
                        view.ms(), mc.player.getHealth(), view.stamina());
                if (stage != RUN && stage != RESUME) release();
            }
            age++;
            if (stage == RUN || stage == RESUME) {
                field();
            } else if (stage == DONE) {
                require(passedKeys && passedHost && reconnecting && replayed == (n == 1)
                        && control == null && FieldPilot.local == null, "missing input or handoff");
                Files.writeString(dir.resolve("maintenance.tsv"), hud.maintenanceEvidence(), StandardOpenOption.CREATE_NEW);
                Files.writeString(dir.resolve("peer.ok"), "rejoin", StandardOpenOption.CREATE_NEW);
                LOG.info("C10 peer PASS seat={} roleSwap=true rejoined=true liveControl={}", n, replayed);
                done = true;
                PeerClient.leave(mc);
            } else if (world()) {
                send(Op.READY, MotionInput.STOP);
            }
        } catch (Exception | AssertionError ex) {
            LOG.error("C10 recovery client failed {}", n, ex);
            done = true;
            release();
            mc.stop();
        }
    }

    private boolean world() throws IOException {
        var p = mc.player;
        int expected = stage == HOST ? 1 : 2;
        if (mc.level.dimension() != Level.OVERWORLD || age < 5 || !p.getMainHandItem().is(Items.DIAMOND)
                || p.getMainHandItem().getCount() != 10 + n || !p.getOffhandItem().is(Items.BOOK)
                || !p.getInventory().getItem(38).is(Items.LEATHER_CHESTPLATE)) return false;
        if (stage != HOST || step == 0) {
            if (mc.getConnection().getOnlinePlayers().size() != expected || mc.level.players().size() != expected)
                return false;
        }
        if (pack != null && (stage == LOBBY || stage == HOME)) {
            if (step == 0 && pack.host(mc, stage == HOME)) step = 3;
            return step == 3;
        }
        if (stage == HOST && step == 0 && !p.getInventory().getItem(9).is(Items.APPLE)) return false;
        if (step == 0) {
            if (mc.screen != null) return false;
            require(control == null && !FieldPilot.drives(p), "native control blocked");
            key(GLFW_KEY_TAB, GLFW_PRESS);
            require(mc.options.keyPlayerList.isDown() && !keys.takeInventory(), "Tab stolen in host");
            key(GLFW_KEY_TAB, GLFW_RELEASE);
            if (pack != null && stage == HOST) {
                pack.seeHost(mc, false);
                step = -1;
                age = 0;
                return false;
            }
            tap(GLFW_KEY_E);
            step++;
            age = 0;
        } else if (step == -1 && age >= 8) {
            pack.seeHost(mc, true);
            tap(GLFW_KEY_E);
            step = 1;
            age = 0;
        } else if (step == 1 && mc.screen instanceof InventoryScreen && age > 3) {
            picture();
            if (stage == HOST) {
                move(9, 10);
                send(Op.SEEN, MotionInput.STOP);
            }
            step++;
        } else if (step == 2 && mc.screen instanceof InventoryScreen && age > 5) {
            if (stage == HOST) {
                require(p.getInventory().getItem(10).getCount() == 2, "missing host items");
                move(10, 9);
                passedHost = true;
            }
            mc.player.closeContainer();
            step++;
        }
        return step == 3 && mc.screen == null;
    }

    private void move(int from, int to) {
        var menu = mc.player.inventoryMenu;
        for (int slot : new int[]{from, to})
            mc.gameMode.handleInventoryMouseClick(menu.containerId, slot, 0, ClickType.PICKUP, mc.player);
        require(menu.getCarried().isEmpty(), "unexpected cursor");
    }

    private void field() throws IOException {
        var player = mc.player;
        if (mc.screen != null || !mc.level.dimension().location().toString().equals(binding.dimension())) return;
        if (avatar == null) {
            FieldPilot.local = player;
            avatar = new Avatar(player);
            keys.focus(MotionKeys.Focus.FIELD);
            control = this;
            if (pack != null) pack.enter(mc);
        }
        if (pack != null) {
            pack.update();
            if (age >= 8) pack.peerKeys(mc);
        }
        player.setPos(view.x(), view.y(), view.z());
        player.setYRot(view.yaw());
        player.setXRot(view.pitch());
        player.setDeltaMovement(Vec3.ZERO);
        avatar.apply(view.height(), false, false);
        if (!player.getInventory().isEmpty() || mc.level.players().size() != 1
                || mc.getConnection().getOnlinePlayers().size() != 1) {
            require(age < 50, "foreign host inventory or player");
            return;
        }
        if (stage == RESUME) {
            require(view.x() >= 12 && view.height() < .01 && view.grams() == 930 && view.charge() == 72
                    && view.exitMs() > 0 && view.stamina() > 60, "missing restored body");
            if (step == 0) {
                stoppedAt = view.x();
                step++;
            }
            if (age >= 15) require(mc.player.getHealth() == 14, "old health");
            if (step == 1 && age >= 16) {
                picture();
                key(GLFW_KEY_W, GLFW_PRESS);
                require(keys.sample(time()).forward() == 1, "first new W lost");
                key(GLFW_KEY_W, GLFW_RELEASE);
                step++;
            }
            require(view.x() == stoppedAt && keys.sample(time()).forward() == 0, "stuck W after login");
            send(Op.SAMPLE, MotionInput.IDLE);
            return;
        }
        if (age < 10) return;
        if (step == 0) {
            key(GLFW_KEY_E, GLFW_PRESS);
            step++;
        } else if (step == 1 && Math.abs(view.lean()) > .2) {
            key(GLFW_KEY_E, GLFW_RELEASE);
            require(!mc.options.keyInventory.isDown(), "E reached the native inventory");
            key(GLFW_KEY_TAB, GLFW_PRESS);
            require(!mc.options.keyPlayerList.isDown() && keys.takeInventory(), "wrong field Tab");
            key(GLFW_KEY_TAB, GLFW_RELEASE);
            keys.focus(MotionKeys.Focus.BAG);
            require(keys.sample(time()).blocked(), "no bag focus");
            step++;
        } else if (step == 2 && Math.abs(view.lean()) < .01) {
            tap(GLFW_KEY_TAB);
            require(keys.takeInventory(), "field bag close missing");
            keys.focus(MotionKeys.Focus.FIELD);
            tap(GLFW_KEY_C);
            passedKeys = true;
            step++;
        } else if (step == 3 && view.height() < .01 && Math.abs(view.lean()) < .01) {
            picture();
            key(GLFW_KEY_W, GLFW_PRESS);
            step++;
        }
        var input = keys.sample(time());
        if (step == 4 && view.exitMs() >= 100) readyToLose = true;
        send(readyToLose ? Op.READY : Op.SAMPLE, input);
    }

    private void picture() throws IOException {
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(dir.resolve(stage.name() + ".png"));
        }
    }

    private void send(Op op, MotionInput input) {
        PacketDistributor.sendToServer(new Intent(view.token(), stage, ++serial, input, -90, 0, op, 0));
    }
}
