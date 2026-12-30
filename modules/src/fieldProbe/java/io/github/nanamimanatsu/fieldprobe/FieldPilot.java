package io.github.nanamimanatsu.fieldprobe;


import io.github.nanamimanatsu.mceft.FieldFootsteps;
import io.github.nanamimanatsu.mceft.motion.*;
import io.github.nanamimanatsu.mceft.storage.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldStore.Listener;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.EntityEvent;

import java.util.IdentityHashMap;
import java.util.Map;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;

/** Server thread only. A body belongs to a live player object, not just to an account UUID. */
public final class FieldPilot {
    private static final Map<ServerPlayer, FieldPilot> pilots = new IdentityHashMap<>();
    private final AdmissionStore store;
    private final ServerPlayer player;
    private final TrialGround site;
    private final MotionDriver driver;
    private boolean routed;
    private MotionMailbox inputs;
    private PeerPresses presses;
    private long last;
    private Listener listener;
    private Listener notified;
    private boolean inventoryOpen;
    private int lastGridTick = -1;
    final Session session;
    final FieldFootsteps.Feet feet;
    MotionDriver.Frame frame;

    record Rest(FieldRun.Key key, long atMs, MotionDriver.Rest body) {}

    FieldPilot(AdmissionStore store, ServerPlayer player, Session session, FieldRun run, TrialGround site) {
        check(PlayerBoundary.inside(player) && !pilots.containsKey(player), "invalid pilot");
        this.store = store;
        this.player = player;
        this.site = site;
        this.session = session;
        player.setYRot(-90);
        player.setXRot(0);
        player.setDeltaMovement(Vec3.ZERO);
        subscribe(run);
        check(site.level == player.serverLevel(), "pilot in wrong level");
        var saved = site.resting.remove(listener.actor());
        if (saved == null) {
            driver = new MotionDriver(player, carry(), 60);
        } else {
            check(saved.key().equals(run.key()) && saved.atMs() == run.scene().elapsedMs(), "stale motion state");
            driver = saved.body().resume(player);
            inputs = new MotionMailbox(player.getYRot());
            inputs.offer(MotionInput.STOP, player.getYRot(), player.getXRot());
        }
        feet = new FieldFootsteps.Feet(player);
        pilots.put(player, this);
        if (saved != null) driver.restorePose();
    }

    Listener listener() { return listener; }

    // Send directly after a live view, including the first one after a reconnect.
    void notifyMaintenance(FieldRun run) {
        if (!run.maintenance() || listener.equals(notified)) return;
        check(listener.key().equals(run.key()) && run.phase() == FieldRun.Phase.RUNNING
                && run.scene().body(listener.actor()).outcome() == FieldRun.Outcome.ALIVE
                && PlayerBoundary.controller(run.key(), listener.actor()) == player, "stale maintenance recipient");
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                new MaintenanceNotice(listener.connection(), listener.subscription(), run.key().raid(),
                        run.clock().announcedMs(), run.deadlineMs()));
        notified = listener;
    }

    Listener subscribe(FieldRun run) {
        var presence = await(store.fields().presence(session)).orElseThrow();
        check(presence.controls() && presence.stamp().equals(run.stamp())
                && PlayerBoundary.controller(run.key(), presence.self().participation()) == player, "pilot changed");
        boolean replacing = listener != null;
        listener = await(store.fields().subscribe(session, run.key()));
        inputs = new MotionMailbox(player.getYRot());
        presses = new PeerPresses();
        if (replacing) {
            driver.resetInput();
            inputs.offer(MotionInput.STOP, player.getYRot(), player.getXRot());
        }
        inventoryOpen = false;
        lastGridTick = -1;
        last = 0;
        return listener;
    }

    static void resize(EntityEvent.Size event) {
        var pilot = pilots.get(event.getEntity());
        if (pilot != null) pilot.driver.resize(event);
    }

    static Player local;
    static Player listenerPlayer;

    void routeSteps() {
        check(pilots.get(player) == this, "no active pilot for footsteps");
        routed = true;
        checkContact(player, true);
    }

    public static boolean ownsSteps(Player player) {
        if (player.level().isClientSide())
            return listenerPlayer != null && listenerPlayer == local && listenerPlayer.level() == player.level();
        var pilot = pilots.get(player);
        return pilot != null && pilot.routed;
    }

    static void checkContact(Player player, boolean isolated) {
        boolean[] passed = {false};
        io.github.nanamimanatsu.mceft.StepRouting.vanillaContact(player, () -> passed[0] = true);
        check(passed[0] != isolated, "wrong vanilla contact routing");
    }

    public static boolean drives(Player player) { return player == local || pilots.containsKey(player); }

    static void suspend(ServerPlayer player, TrialGround site) {
        var pilot = pilots.remove(player);
        if (pilot == null) return;
        var run = site.read();
        var listener = pilot.listener;
        if (!listener.key().equals(run.key()) || run.phase() != FieldRun.Phase.RUNNING
                || run.scene().body(listener.actor()).outcome() != FieldRun.Outcome.ALIVE) {
            pilot.driver.release();
            return;
        }
        var rest = new Rest(run.key(), run.scene().elapsedMs(), pilot.driver.suspend());
        check(site.resting.putIfAbsent(listener.actor(), rest) == null, "duplicate offline motion");
    }

    static void detach(ServerPlayer player) {
        var pilot = pilots.remove(player);
        if (pilot != null) pilot.driver.release();
    }

    boolean offer(PeerProtocol.Intent m) {
        if (!listener.subscription().equals(m.token()) || !offer(listener, m.serial(), m.input(), m.yaw(), m.pitch())) {
            return false;
        }
        inventoryOpen = m.op() == PeerProtocol.Op.BAG && m.input().blocked();
        return true;
    }

    static void rearrange(ServerPlayer player, PeerProtocol.GridMove request) {
        var server = player.serverLevel().getServer();
        if (!server.isSameThread() || server.isStopped()) return;
        var pilot = pilots.get(player);
        if (pilot == null || !pilot.inventoryOpen || pilot.lastGridTick == server.getTickCount()) return;
        var source = pilot.listener;
        if (!source.subscription().equals(request.token()) || player.serverLevel() != pilot.site.level
                || PlayerBoundary.controller(source.key(), source.actor()) != player) return;
        pilot.lastGridTick = server.getTickCount();
        var store = pilot.store;
        Admission.InRaid current;
        try {
            current = await(store.loot().rearrange(pilot.session, source, request.change()));
        } catch (java.util.concurrent.CompletionException failure) {
            if (!(failure.getCause() instanceof Admission.Rejected rejection)) throw failure;
            // Nothing was moved locally. Only a stale view needs a replacement.
            if (rejection.reason() != Admission.Reason.VERSION_CHANGED
                    || !(await(store.view(pilot.session)) instanceof Admission.InRaid refresh)
                    || !refresh.receipt().participation().equals(source.actor())) return;
            current = refresh;
        }
        net.neoforged.neoforge.network.PacketDistributor.sendToPlayer(player,
                CarriedGear.from(current, source.key().raid(), source.actor(), source.subscription()));
    }

    boolean offer(Listener source, long sequence, MotionInput input, float yaw, float pitch) {
        if (pilots.get(player) != this || !listener.equals(source) || sequence <= last) return false;
        inputs.offer(input, yaw, pitch);
        last = sequence;
        return true;
    }

    private Carry carry() {
        return carry(((Admission.InRaid) await(store.view(session))).carried());
    }

    static Carry carry(Admission.Stock stock) {
        int grams = 0;
        for (var entry : stock.entries()) {
            var item = entry.item();
            grams = Math.addExact(grams, Math.multiplyExact(item.template().weightGrams(), item.quantity()));
        }
        return new Carry(grams, 0, 10);
    }

    FieldRun.Point measure(FieldRun run) {
        check(pilots.get(player) == this && listener.key().equals(run.key())
                && PlayerBoundary.controller(run.key(), listener.actor()) == player
                && await(store.fields().accepts(run.stamp(), listener)), "stale pilot");
        frame = driver.advance(presses.sample(inputs.take(), run.scene().elapsedMs()), carry(),
                site.occupiedByOthers(run, listener.actor()));
        feet.update(frame);
        var pos = frame.feet();
        return new FieldRun.Point(pos.x, pos.y, pos.z);
    }
}
