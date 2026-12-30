package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.FieldFootsteps;
import io.github.nanamimanatsu.mceft.storage.Admission;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore;
import io.github.nanamimanatsu.mceft.storage.FieldRun;
import io.github.nanamimanatsu.mceft.storage.FieldTemplate;
import io.github.nanamimanatsu.mceft.storage.Maintenance;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.network.PacketDistributor;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.await;
import static io.github.nanamimanatsu.fieldprobe.FieldProbe.check;
import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.*;
import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.Cue.*;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Phase.*;

/** One disposable local round. There is no scripted lane, fake input, or checkpoint timeout. */
final class ManualTrial implements PeerHost.Live {
    static final long DURATION_MS = 30 * 60_000L;
    private final MinecraftServer server;
    private final Path closed;
    private final AdmissionStore store;
    private final TrialGround ground, unused;
    private final CampaignTeams accounts;
    private final UUID owner;
    private ServerPlayer player;
    private FieldRun run;
    private PlayerBoundary lease;
    private FieldPilot pilot;
    private FieldFootsteps steps;
    private CarriedNavigation navigation;
    private Maintenance.Warning warning;
    private Cue cue = LOBBY;
    private UUID token = UUID.randomUUID();
    private long serial;
    private int grams, charge;
    private boolean ready, leave;

    ManualTrial(MinecraftServer server, Path dir, AdmissionStore store, TrialGround west, TrialGround east) {
        this.server = server;
        this.store = store;
        ground = west;
        unused = east;
        closed = dir.resolveSibling("manual.closed");
        accounts = PeerHost.accounts(store, "manual");
        owner = accounts.account().apply(1);
    }

    @Override public boolean running() {
        return run != null && run.phase() == RUNNING;
    }

    @Override public void refreshMaintenance() {
        run = MaintenanceCommands.refresh(ground, run);
    }

    @Override public void intent(ServerPlayer sender, Intent intent) {
        if (sender != player || !token.equals(intent.token()) || cue != intent.cue()
                || intent.serial() <= serial || !server.isSameThread()) return;
        serial = intent.serial();
        if (cue == LOBBY || cue == ENTER) {
            ready |= intent.op() == Op.READY;
        } else if (cue == CROSS && running()) {
            if (intent.op() == Op.LEAVE && intent.input().blocked()) leave = true;
            if (intent.op() == Op.SAMPLE && !leave)
                pilot.offer(pilot.listener(), serial, intent.input(), intent.yaw(), intent.pitch());
        }
    }

    @Override public boolean test(String phase) {
        var connected = server.getPlayerList().getPlayer(owner);
        if (player == null) {
            if (connected == null) return Files.exists(closed);
            player = connected;
        }
        if (connected != player) {
            // PlayerList.remove has already detached the controller and restored the offline body.
            if (running()) retire();
            return true;
        }
        if (cue == LOBBY && ready && ground.loaded() && unused.loaded()) enter();
        else if (cue == ENTER && ready) cue = CROSS;
        else if (cue == CROSS) advance();
        if (cue == LOBBY || cue == HOME) {
            PacketDistributor.sendToPlayer(player, Update.lobby(token, cue));
        } else {
            if (cue == ENTER) player.serverLevel().getChunkSource().move(player);
            publish();
        }
        return false;
    }

    private void enter() {
        new BoundaryPlayers(server).seed(player, 1, owner);
        ground.initialize();
        unused.initialize();
        surround();
        var pair = accounts.pair(1, 1);
        var fields = store.fields();
        run = new TrialTeams(store).enter(pair, ground);
        run = await(fields.move(pair.leader(), run.stamp(), new FieldRun.Point(1.12, 64, 7.5)));
        run = await(fields.move(pair.partner(), run.stamp(), new FieldRun.Point(.6, 64, 5.5)));
        run = await(fields.environment(run.stamp(), FieldRun.Weather.CLEAR, true, false, false));
        ground.project(run);
        ground.endInspection();
        unused.endInspection();
        lease = PlayerBoundary.enter(player, store, pair.leader(), ground, run.key());
        pilot = new FieldPilot(store, player, pair.leader(), run, ground);
        pilot.routeSteps();
        pilot.measure(run);
        steps = new FieldFootsteps(run.key());
        var listener = pilot.listener();
        token = listener.subscription();
        warning = await(store.maintenance().warn(pilot.session, run.key(), listener.actor()));
        PacketDistributor.sendToPlayer(player, new Bind(listener.connection(), token,
                listener.actor(), run.key().raid(), ground.site));
        // This exercise lets the user inspect and bind slots. It never mutates the carried stock.
        var current = (Admission.InRaid) await(store.view(pilot.session));
        grams = FieldPilot.carry(current.carried()).grams();
        charge = current.carried().entries().stream().filter(e -> e.item().id().equals(CampaignTeams.CELL))
                .mapToInt(e -> e.item().chargePercent().orElseThrow()).findFirst().orElseThrow();
        navigation = CarriedNavigation.from(current, pair.plan().map(), NavigationLoadout.NEEDLE, NavigationLoadout.SLOT);
        PacketDistributor.sendToPlayer(player, CarriedGear.from(current, run.key().raid(), listener.actor(), token));
        ready = false;
        cue = ENTER;
        LogUtils.getLogger().info("Manual field entered, duration={} ms, grams={}", run.deadlineMs(), grams);
    }

    private void surround() {
        // The source map is one lane on a void level. Enclose the outside, leaving its audit volume intact.
        var a = FieldTemplate.AREA;
        for (var p : BlockPos.betweenClosed(a.x0() - 1, a.y0(), a.z0() - 1, a.x1(), a.y1(), a.z1())) {
            if (a.contains(p.getX(), p.getY(), p.getZ())) continue;
            ground.level.setBlock(p, (p.getY() == a.y1() ? Blocks.GLASS : Blocks.STONE_BRICKS)
                    .defaultBlockState(), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
        }
    }

    private void advance() {
        var listener = pilot.listener();
        if (leave) {
            run = await(store.maintenance().abandon(run.stamp(), new Maintenance.Confirm(pilot.session, warning)));
        } else {
            var position = pilot.measure(run);
            run = ground.drive(run, Map.of(pilot.session, position));
        }
        var body = run.scene().body(listener.actor());
        if (body.outcome() != FieldRun.Outcome.ALIVE) {
            check(body.recorded() && lease.finish(), "manual trial failed to return");
            FieldPilot.checkContact(player, false);
            player.connection.send(new ClientboundSetCarriedItemPacket(2));
            BoundaryPlayers.checkHome(player, 1, false, -.5, owner);
            LogUtils.getLogger().info("Manual field returned, outcome={} ms={}", body.outcome(), run.scene().elapsedMs());
            retire();
            cue = HOME;
            return;
        }
        for (var event : steps.route(run, await(store.fields().listeners(run.key())), Map.of(listener, pilot.feet))) {
            check(event.recipient().equals(listener), "unexpected manual listener");
            PacketDistributor.sendToPlayer(player, new Sound(new FieldFootsteps.Contact(event.payload())));
        }
    }

    private void publish() {
        var frame = pilot.frame;
        var scene = run.scene();
        var body = scene.body(pilot.listener().actor());
        int elapsed = body.enteredMs() < 0 ? -1 : Math.toIntExact(scene.elapsedMs() - body.enteredMs());
        PacketDistributor.sendToPlayer(player, new Update(token, cue, scene.elapsedMs(),
                frame.feet().x, frame.feet().y, frame.feet().z, frame.baseYaw(), player.getXRot(),
                (float) frame.body().height(), (float) frame.body().lean(), (float) frame.body().stamina(),
                grams, charge, 0, scene.open(), true, elapsed, Posture.NONE, navigation, Gauges.from(frame)));
        pilot.notifyMaintenance(run);
    }

    private void retire() {
        var fields = store.fields();
        if (running()) {
            ground.verify(run);
            run = await(fields.advance(run.stamp(), run.deadlineMs()));
        }
        run = ground.reset(await(fields.beginCleanup(run.stamp())));
        check(run.phase() == RETIRED && ground.clean() && await(fields.listeners(run.key())).isEmpty(),
                "manual field still active");
    }
}
