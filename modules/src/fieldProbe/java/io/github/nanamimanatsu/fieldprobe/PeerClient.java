package io.github.nanamimanatsu.fieldprobe;


import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.FieldFootsteps;
import io.github.nanamimanatsu.mceft.FieldPlayback;
import io.github.nanamimanatsu.mceft.motion.*;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.BlockPos;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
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
import java.util.EnumSet;
import java.util.UUID;

import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.*;
import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.Cue.*;

/** Only loaded by runPeerClient. Input replay goes through this client's selected profile. */
@Mod(value = "mceft_fields", dist = Dist.CLIENT)
public final class PeerClient {
    private static final Logger LOG = LogUtils.getLogger();
    private static final BlockPos DOOR = new BlockPos(3, 64, 7);
    private final String phase = System.getProperty("mceft.field.step");
    private final Path dir = Path.of(System.getProperty("mceft.peer.client"));
    private final int n = Integer.parseInt(System.getProperty("mceft.peer.seat"));
    private final boolean apart = phase.equals("apart");
    private final boolean owner = n == (phase.equals("second") ? 2 : 1);
    private final long until = Util.getMillis() + 215_000;
    private final EnumSet<Cue> pictures = EnumSet.noneOf(Cue.class);
    private final MotionKeys keys;
    private final FrameTrial frames = new FrameTrial();
    private final ControlExercise controls;
    private final ControlExercise pack;
    private final FieldNotebook book = new FieldNotebook();
    private final NavigationExercise navigation;
    private final JumpExercise jump;
    private final PeerObservation observation;
    private final boolean personal;
    private final ObservedBody observed = new ObservedBody();
    private Avatar avatar;
    private Bind binding;
    private Update view;
    private PilotHud hud;
    private final boolean waitOutside = Boolean.getBoolean("mceft.trial.waitOutside");
    private FieldPlayback ear;
    private String listening;
    private Cue cue;
    private UUID lobbyToken;
    private long serial, ms, eventTime, sequence;
    private int age, ticks, self, peer, duplicates;
    private boolean done, forward, bag, dropped, sat, rose, held, stale, sawPeer, opened, proved, lowEye;

    public PeerClient(IEventBus bus) throws IOException {
        NeoForge.EVENT_BUS.addListener(FieldNavigation::opening);
        NeoForge.EVENT_BUS.addListener(net.neoforged.bus.api.EventPriority.LOWEST, FieldNames::hide);
        var profiles = ControlFiles.load(Path.of(System.getProperty("mceft.motion.controls")));
        var selection = profiles.trial(true);
        personal = selection == ControlFiles.Selection.PERSONAL;
        keys = new MotionKeys(profiles.select(selection), ignored -> {});
        controls = phase.equals("controls") ? new ControlExercise(dir, keys, personal, phase, frames) : null;
        navigation = controls != null && Boolean.getBoolean("mceft.trial.paper")
                ? new NavigationExercise(dir, controls, keys, book) : null;
        jump = navigation != null && Boolean.getBoolean("mceft.trial.jump") ? new JumpExercise(dir, controls) : null;
        observation = Boolean.getBoolean("mceft.trial.observe") ? new PeerObservation(dir, n) : null;
        // Each client runs its own movement script. A background window must not borrow OS focus
        // for that script. Exercise actual user input independently on both distribution clients.
        pack = controls != null ? controls : Boolean.getBoolean("mceft.peer.pack") && !PeerHost.single(phase)
                ? new ControlExercise(dir, new MotionKeys(profiles.select(selection), ignored -> {}), personal, phase, frames)
                : null;
        frames.listen(jump != null && controls.editors != null && n == 1 && personal && !waitOutside,
                this::frameStage);
        if (phase.equals("manual")) {
            if (!personal || n != 1) throw new IllegalArgumentException("Manual field requires a single personal client");
            new ManualClient(bus, dir, keys);
            return;
        }
        if (TransferWire.enabled(phase)) {
            if (ReturnWire.enabled(phase)) new ReturnClient(bus, dir, phase, personal);
            else new TransferClient(bus, dir, phase, personal);
            return;
        }
        if (phase.equals("rejoin")) {
            new RecoveryClient(bus, dir, n, profiles.select(selection), selection, pack);
            return;
        }
        if (pack != null && controls == null) NeoForge.EVENT_BUS.addListener(this::facePeer);
        NeoForge.EVENT_BUS.addListener((net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent.LoggingOut event)
                -> stopAudio());
        LOG.info("C9 client {} {} profile={}", phase, n, selection);
        bus.addListener((RegisterPayloadHandlersEvent event) -> PeerProtocol.register(event, (p, m) -> {},
                this::bind, this::receive, this::sound, gear -> book.receive(binding, gear)));
        NeoForge.EVENT_BUS.addListener(book::render);
        hud = new PilotHud(bus, () -> binding, () -> view);
        NeoForge.EVENT_BUS.addListener(this::tick);
        NeoForge.EVENT_BUS.addListener((EntityEvent.Size event) -> {
            if (avatar != null) avatar.resize(event);
            observed.resize(event);
        });
    }

    private String frameStage() {
        if (cue == null) return null;
        if (cue == LOBBY) return proved ? "ENTRY" : "LOBBY";
        if (cue == HOME || cue == DONE) return age < 10 ? "RETURN" : "HOME";
        if (cue == RETURN || cue != ENTER && !FieldNavigation.inField()) return "RETURN";
        if (Minecraft.getInstance().screen instanceof PaperScreen) return "BAG";
        if (cue == ENTER) return "ENTRY";
        if (cue == CLOSED && jump.active()) return "JUMP";
        if (held || view.exitMs() > 0) return "EXTRACT";
        return forward ? "WALK" : "IDLE";
    }

    private void facePeer(net.neoforged.neoforge.client.event.ViewportEvent.ComputeCameraAngles event) {
        // Only aim the replay camera. The server checks the original host pose and inventory.
        if (cue == LOBBY || cue == HOME || cue == ENTER) aimAtPeer(event);
        if (cue == CLOSED && observation != null && observation.active() && !apart) {
            aimAtPeer(event);
            event.setPitch(18);
        }
    }

    static void aimAtPeer(net.neoforged.neoforge.client.event.ViewportEvent.ComputeCameraAngles event) {
        var mc = Minecraft.getInstance();
        if (mc.screen != null || mc.level == null || mc.player == null || mc.level.players().size() != 2) return;
        for (var peer : mc.level.players()) {
            if (peer == mc.player) continue;
            event.setYaw(peer.getX() < mc.player.getX() ? 90 : -90);
            event.setPitch(-22);
        }
    }

    static void leave(Minecraft mc) {
        mc.level.disconnect();
        mc.disconnect(new net.minecraft.client.gui.screens.TitleScreen());
        mc.stop();
    }

    private void bind(Bind m) {
        if (binding != null || cue != LOBBY) throw new IllegalStateException("Unexpected placement");
        binding = m;
        var receiver = new FieldFootsteps.Receiver(m.connection(), m.token(), m.actor(), m.raid(),
                m.dimension(), 0, false, true);
        ear = frames.audio() == null ? new FieldPlayback(receiver) : new FieldPlayback(receiver, frames.audio());
    }

    private void receive(Update update) {
        if (update.cue() == LOBBY) lobbyToken = update.token();
        if (update.cue().ordinal() >= ENTER.ordinal() && update.cue().ordinal() < RETURN.ordinal()) {
            if (!update.current(binding, ms)) return;
            ms = update.ms();
        }
        view = update;
    }

    private void sound(Sound m) {
        var mc = Minecraft.getInstance();
        if (ear == null || !listeningHere(mc)) return;
        // Apply a mute or bank swap before routing a packet delivered between client ticks.
        ear.update(mc);
        var contact = m.contact();
        if (!ear.receive(contact, ms)) {
            if (contact.sequence() != 1 || sequence != 1 || ++duplicates > 1)
                throw new IllegalStateException("Unexpected contact rejection");
            return;
        }
        if (contact.sequence() != ++sequence || apart && (!contact.own() || n != 1 && observation == null))
            throw new IllegalStateException("Unexpected contact");
        // Only the scripted single-player route needs a reproducible listening reference.
        if (controls != null && contact.own()) {
            LOG.info("M3 self step {} {} {} {} {}", contact.sequence(), contact.elapsedMs(),
                    contact.surface(), contact.gait(), contact.gain());
        }
        if (contact.own()) self++;
        else peer++;
    }

    private boolean listeningHere(Minecraft mc) {
        return binding != null && view != null && view.cue().ordinal() >= ENTER.ordinal()
                && view.cue().ordinal() < RETURN.ordinal() && mc.player != null && mc.level != null
                && mc.player == FieldPilot.listenerPlayer && mc.player.level() == mc.level
                && mc.level.dimension().location().toString().equals(binding.dimension());
    }

    private void release() {
        hud.clear();
        observed.clear();
        binding = null;
        if (navigation != null) navigation.release();
        else book.clear();
        if (pack != null) pack.release();
        if (avatar != null) {
            avatar.release();
            avatar = null;
            FieldPilot.local = null;
        }
        stopAudio();
        keys.focus(MotionKeys.Focus.OTHER);
    }

    private void stopAudio() {
        FieldPilot.listenerPlayer = null;
        if (ear == null) return;
        ear.close();
        listening = ear.evidence();
        ear = null;
    }

    private void picture(Minecraft mc, Cue key) throws IOException {
        if (!pictures.add(key)) return;
        frames.picture(mc, dir.resolve(key.name() + ".png"));
    }

    private void tick(ClientTickEvent.Post event) {
        if (done) return;
        var mc = Minecraft.getInstance();
        try {
            if (Util.getMillis() > until) throw new IllegalStateException("Client time limit");
            if (++ticks % 120 == 0) {
                LOG.info("C9 client {} waits {} view={} screen={} peers={} packets={} x={}", n, cue,
                        view == null ? null : view.cue(), mc.screen == null ? "-" : mc.screen.getClass().getSimpleName(),
                        mc.level == null ? -1 : mc.level.players().size(), serial, view == null ? null : view.x());
            }
            if (mc.screen instanceof net.minecraft.client.gui.screens.DisconnectedScreen)
                throw new IllegalStateException("Disconnected during " + cue);
            if (FieldPilot.listenerPlayer != null && !listeningHere(mc)) stopAudio();
            if (view == null || mc.player == null || mc.level == null || mc.getConnection() == null) return;
            if (age > 0 && age % 80 == 0) {
                var ground = mc.level.getBlockState(DOOR);
                var pos = mc.gameRenderer.getMainCamera().getPosition();
                LOG.info("C9 actual {} at {} roster={} visible={} empty={} hand={} chunk={} door={} camera={}",
                        cue, mc.level.dimension().location(), mc.getConnection().getOnlinePlayers().size(),
                        mc.level.players().size(), mc.player.getInventory().isEmpty(), mc.player.getMainHandItem().getCount(),
                        mc.level.hasChunkAt(DOOR), ground, pos);
                if (cue == ENTER || cue == HOME) picture(mc, cue);
            }
            if (cue != view.cue()) {
                cue = view.cue();
                age = 0;
                opened = false;
                proved = false;
                LOG.info("C9 client {} {} time={} x={} grams={} contacts={}/{}", n, cue, view.ms(), view.x(),
                        view.grams(), self, peer);
            }
            age++;
            if (cue == DONE) {
                boolean sounds = apart && n == 2 && observation == null ? duplicates + self + peer == 0
                        : duplicates == 1 && self > 0 && (apart || controls != null ? peer == 0 : peer > 0);
                if (avatar != null || observed.active() || !sounds || !stale || !apart && (controls == null && !sawPeer || !lowEye))
                    throw new IllegalStateException("Missing client evidence");
                frames.save(dir);
                if (navigation != null) navigation.verifyMeters();
                FieldPilot.checkContact(mc.player, false);
                Files.writeString(dir.resolve("contacts.tsv"), listening, StandardOpenOption.CREATE_NEW);
                if (controls != null) Files.writeString(dir.resolve("layers.tsv"), hud.evidence(), StandardOpenOption.CREATE_NEW);
                if (controls != null) Files.writeString(dir.resolve("maintenance.tsv"), hud.maintenanceEvidence(),
                        StandardOpenOption.CREATE_NEW);
                Files.writeString(dir.resolve("peer.ok"), phase, StandardOpenOption.CREATE_NEW);
                LOG.info("C9 peer PASS seat={} self={} other={} duplicates={} lowEye={} peerVisible={}",
                        n, self, peer, duplicates, lowEye, sawPeer);
                done = true;
                leave(mc);
            } else if (cue == RETURN) {
                release();
            } else if (cue == LOBBY || cue == HOME) {
                if (cue == HOME) {
                    if (age == 1) LOG.info("C9 home view yaw={} pitch={}", mc.player.getYRot(), mc.player.getXRot());
                    release();
                }
                // The same cue may remain visible while the acknowledgement is in flight.
                if (!proved && lobby(mc)) {
                    LOG.info("C9 confirmed {} yaw={} pitch={}", cue, mc.player.getYRot(), mc.player.getXRot());
                    proved = true;
                    send(Op.READY, MotionInput.STOP);
                }
            } else if (position(mc)) {
                input(mc);
            }
        } catch (Exception | AssertionError failure) {
            release();
            LOG.error("C9 client failed {}", n, failure);
            done = true;
            mc.stop();
        }
    }

    private boolean lobby(Minecraft mc) throws IOException {
        var p = mc.player;
        int population = controls == null ? 2 : 1;
        if (p.level().dimension() != Level.OVERWORLD || age < 5 || !p.getMainHandItem().is(Items.DIAMOND)
                || p.getMainHandItem().getCount() != 10 + n || !p.getOffhandItem().is(Items.BOOK)
                || !p.getInventory().getItem(38).is(Items.LEATHER_CHESTPLATE)
                || mc.getConnection().getOnlinePlayers().size() != population || mc.level.players().size() != population) return false;
        if (pack != null) return pack.host(mc, cue == HOME);
        if (!opened) {
            if (mc.screen != null) return false;
            mc.setScreen(new InventoryScreen(p));
            opened = true;
            age = 0;
        } else if (mc.screen instanceof InventoryScreen && age >= 5) {
            picture(mc, cue);
            mc.setScreen(null);
            return mc.screen == null;
        }
        return false;
    }

    private boolean position(Minecraft mc) throws IOException {
        var p = mc.player;
        if (binding == null || !p.level().dimension().location().toString().equals(binding.dimension())) {
            observed.clear();
            return false;
        }
        observed.apply(mc, binding, view);
        if (avatar == null || FieldPilot.local != p) {
            FieldPilot.local = p;
            if (ear != null) {
                FieldPilot.listenerPlayer = p;
                FieldPilot.checkContact(p, true);
            }
            avatar = new Avatar(p);
            if (pack != null) pack.enter(mc);
        }
        if (ear != null) ear.update(mc);
        if (pack != null) pack.update();
        if (controls != null) controls.sample(mc, view.x());
        p.setPos(view.x(), view.y(), view.z());
        p.setYRot(view.yaw());
        p.setYHeadRot(view.yaw());
        p.setXRot(view.pitch());
        p.setDeltaMovement(Vec3.ZERO);
        avatar.apply(view.height(), false, false);
        book.update(view.navigation(), view.yaw(), keys);
        if (controls != null) {
            if (controls.paused()) {
                if (age % 80 == 0) LOG.info("C15 replay paused in {} focus={} screen={} overlay={}",
                        cue, mc.isWindowActive(), mc.screen, mc.getOverlay());
                send(Op.SAMPLE, MotionInput.STOP);
                return false;
            }
            boolean interrupted = controls.interrupted();
            if (!interrupted && navigation != null && cue == APPROACH && forward) {
                navigation.interrupt(mc, view.x());
                interrupted = controls.interrupted();
            }
            if (interrupted && forward) {
                // Discard only the replay's stale W latch. The next step issues a new press if needed.
                walk(false);
                LOG.info("C15 replay released interrupted W at {} x={}", cue, view.x());
                send(Op.SAMPLE, MotionInput.STOP);
                return false;
            }
        }
        if (mc.screen != null && !(mc.screen instanceof PaperScreen)) return false;
        if (!mc.level.hasChunkAt(DOOR) || !p.getInventory().isEmpty()) return false;
        var actual = mc.level.getBlockState(DOOR);
        if (!actual.is(Blocks.OAK_DOOR) || actual.getValue(DoorBlock.OPEN) != view.door()) return false;
        var expected = apart || controls != null ? 1 : 2;
        var roster = mc.getConnection().getOnlinePlayers().size();
        var count = mc.level.players().size();
        if (cue == ENTER && (roster != expected || count != expected)) return false;
        if (apart && cue != ENTER && (roster != 1 || count != 1 || n == 2 && view.door()))
            throw new IllegalStateException("Foreign roster, entity or portal");
        if (!apart && count == 2) sawPeer = true;
        var camera = mc.gameRenderer.getMainCamera();
        double eye = camera.getPosition().y - view.y();
        if (cue == CROSS && view.height() < .1 && eye > 1 && eye < 1.32) lowEye = true;
        if (cue == ENTER && (!camera.isInitialized() || camera.getEntity() != p || eye < 1.35 || eye > 1.9)) return false;
        if (cue == CROSS && controls != null && (waitOutside ? view.ms() >= 28_000 : view.exitMs() >= 1000))
            picture(mc, RETURN);
        if ((cue == ENTER && age >= 10) || cue == REVEAL && age >= 8 || cue == OBSERVE && age >= 6
                || cue == CROSS && view.x() >= 6 && view.height() < .1) picture(mc, cue);
        if (pack != null && controls == null && cue == ENTER && age >= 6) pack.peerKeys(mc);
        if (!stale) {
            PacketDistributor.sendToServer(new Intent(lobbyToken, cue, ++serial,
                    new MotionInput(-1, 0, false, java.util.List.of()), -90, 0, Op.OPEN, 0));
            stale = true;
        }
        return true;
    }

    private long time() {
        if (controls != null) return controls.time();
        return eventTime = Math.max(eventTime + 1, Util.getMillis());
    }

    private void tap(String key) {
        if (controls != null) {
            controls.tap(switch (key) {
                case "C" -> org.lwjgl.glfw.GLFW.GLFW_KEY_C;
                case "Tab" -> org.lwjgl.glfw.GLFW.GLFW_KEY_TAB;
                default -> throw new IllegalArgumentException(key);
            });
            return;
        }
        keys.press(key, time());
        keys.release(key, time());
    }

    private void walk(boolean go) {
        if (forward == go) return;
        forward = go;
        if (controls != null) controls.walk(go);
        else if (go) keys.press("W", time());
        else keys.release("W", time());
    }

    private void open(boolean active) {
        if (bag == active) return;
        walk(false);
        tap("Tab");
        if (!keys.takeInventory()) throw new IllegalStateException("Missing inventory binding");
        if (!active) book.close(Minecraft.getInstance());
        bag = active;
        if (controls != null) controls.bag(active);
        else keys.focus(active ? MotionKeys.Focus.BAG : MotionKeys.Focus.FIELD);
    }

    private void discard() {
        if (personal) {
            keys.press("LeftControl", time());
            tap("Mouse1");
            keys.release("LeftControl", time());
        } else tap("Delete");
        if (!keys.takeDiscard()) throw new IllegalStateException("Missing discard binding");
        dropped = true;
    }

    private void input(Minecraft mc) throws IOException {
        Op op = Op.SAMPLE;
        double x = view.x();
        switch (cue) {
            case ENTER -> {
                if (age >= 12 && pictures.contains(ENTER)
                        && (navigation != null ? navigation.enter(mc, view.grams()) : controls == null || controls.checkKeys(mc)))
                    op = Op.READY;
            }
            case CLOSED -> {
                if (observation != null && observation.active()) {
                    observation.advance(mc, view, this::tap);
                } else if (jump != null && jump.active()) {
                    jump.advance(mc, view, active -> {
                        open(active);
                        if (active) book.open(mc);
                    });
                } else if (n == 1) {
                    walk(true);
                    if (x > 2.69 && age >= 23) op = Op.OPEN;
                }
            }
            case APPROACH -> {
                // Close to the visible, stationary teammate. A fixed absolute X can fall just
                // outside the 1.30-block search radius after a single extra movement tick.
                boolean stop = n == 1 ? x >= 5.52 : apart || view.start() && mc.level.players().stream()
                        .anyMatch(p -> p != mc.player && Math.abs(p.getX() - x) <= 1.24);
                if (stop) {
                    open(true);
                    if (controls != null) op = Op.BAG;
                    if (controls == null && owner && !apart && !dropped) {
                        discard();
                        op = Op.DROP;
                    }
                } else walk(view.start());
            }
            case OBSERVE -> {
                if (controls != null && age >= 4) {
                    controls.inspectBag(mc, x);
                    if (age == 4 && navigation == null) book.open(mc);
                }
                if (age >= (controls == null ? 10 : 14) && pictures.contains(OBSERVE)
                        && (navigation == null || navigation.observe(mc, view.grams()))) op = Op.SEEN;
            }
            case REVEAL -> {
                if (!bag || view.charge() != -1 && age > 1) throw new IllegalStateException("Unsearched charge");
                if (!owner) op = Op.SEARCH;
            }
            case TAKE -> {
                if (!bag || !owner && view.charge() != 72) throw new IllegalStateException("Missing contents");
                op = Op.TAKE;
            }
            case CROSS -> {
                open(false);
                if (!sat) {
                    tap("C");
                    sat = true;
                } else if (!rose && x >= 9.45) {
                    tap("C");
                    rose = true;
                }
                boolean empty = owner && controls == null;
                if (navigation != null) navigation.checkCarry(view.grams());
                if (age > 2 && (navigation == null && view.grams() != (empty ? 0 : 930)
                        || view.charge() != (empty ? -1 : 72)))
                    throw new IllegalStateException("Incorrect load on client");
                if (x >= (waitOutside ? 10.25 : n == 1 ? 13.5 : 12.3)) {
                    walk(false);
                    held = true;
                } else if (view.start() && (view.height() <= .1 || rose)) walk(true);
            }
        }
        var input = keys.sample(time());
        if (cue == CLOSED && jump != null && jump.active()) jump.record(mc, view, input);
        if (bag && op == Op.SAMPLE && mc.screen instanceof PaperScreen) op = Op.BAG;
        if (bag && !input.blocked()) throw new IllegalStateException("Bag did not stop walking");
        boolean wait = apart && n == 2 && (cue != CLOSED || observation == null);
        send(op, held || wait ? MotionInput.STOP : input);
    }

    private void send(Op op, MotionInput input) {
        PacketDistributor.sendToServer(new Intent(view.token(), cue, ++serial, input, -90, 0, op, view.version()));
    }
}
