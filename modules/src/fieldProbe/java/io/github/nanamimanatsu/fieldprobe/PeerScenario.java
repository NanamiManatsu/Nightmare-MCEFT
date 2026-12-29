package io.github.nanamimanatsu.fieldprobe;


import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.FieldFootsteps;
import io.github.nanamimanatsu.mceft.motion.MotionInput;
import io.github.nanamimanatsu.mceft.storage.*;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;
import io.github.nanamimanatsu.mceft.storage.FieldStore.Listener;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.*;
import java.util.concurrent.CompletionException;

import static io.github.nanamimanatsu.fieldprobe.CampaignTeams.*;
import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;
import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.*;
import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.Cue.*;

/** Two independent game connections. The loopback harness can ask a client to perform a task,
 * but it never supplies the actor's input, pickup request or arrival position on its behalf. */
final class PeerScenario implements PeerHost.Live {
    private static final Logger LOG = LogUtils.getLogger();
    private final MinecraftServer server;
    private final Path directory;
    private final JumpAudit jump;
    private final MaintenanceExercise maintenance;
    private final LoopbackVolume volume;
    private final ObserverAudit observation;
    private final AdmissionStore store;
    private final FieldStore fields;
    private final TrialGround west, east;
    private final boolean apart, second, solo;
    private final Seat a, b, giver, receiver;
    private final List<Seat> peers;
    private final CampaignTeams people;
    private final String phase;
    private Cue cue = LOBBY;
    private int age;
    private Room one, two;
    private Loot.Target target;
    private long started = -1;

    PeerScenario(MinecraftServer server, Path dir, String phase, AdmissionStore store, TrialGround west, TrialGround east) {
        this.server = server;
        directory = dir;
        this.store = store;
        this.phase = phase;
        this.west = west;
        this.east = east;
        fields = store.fields();
        apart = phase.equals("apart");
        second = phase.equals("second");
        people = PeerHost.accounts(store, phase);
        a = new Seat(1, 1);
        b = new Seat(2, apart ? 3 : 2);
        solo = phase.equals("controls");
        check(!HostEffects.LINKED || solo, "C34 single controls only");
        volume = Boolean.getBoolean("mceft.trial.traffic") ? new LoopbackVolume() : null;
        check(volume == null || solo && server.getMaxPlayers() == 1, "C38 single controls only");
        jump = solo && Boolean.getBoolean("mceft.trial.jump") ? new JumpAudit() : null;
        maintenance = solo && MaintenanceExercise.enabled() ? new MaintenanceExercise(server, store) : null;
        observation = !solo && Boolean.getBoolean("mceft.trial.observe") ? new ObserverAudit() : null;
        peers = solo ? List.of(a) : List.of(a, b);
        giver = second ? b : a;
        receiver = second ? a : b;
    }

    @Override public boolean running() {
        return one != null && one.run.phase() == FieldRun.Phase.RUNNING;
    }

    @Override public void refreshMaintenance() {
        one.run = MaintenanceCommands.refresh(one.site, one.run);
        if (two != null) two.run = MaintenanceCommands.refresh(two.site, two.run);
    }

    @Override public void intent(ServerPlayer p, Intent msg) {
        if (!server.isRunning() || server.isStopped()) return;
        check(server.isSameThread(), "off-thread input");
        for (var peer : peers) if (peer.player == p) peer.receive(msg);
    }

    private final class Seat {
        final int n;
        final UUID profile;
        UUID token = UUID.randomUUID();
        ServerPlayer player;
        Room room;
        FieldPilot pilot;
        PlayerBoundary lease;
        long serial, publishedGear = -1;
        double homeX;
        boolean ready, dropped, searched, exited, seen, passedRoof, slab, stopped, bagOpened;
        int self, other, stale;
        boolean rejectedProbe;
        Loot.Move claim;

        Seat(int n, int account) {
            this.n = n;
            profile = people.account().apply(account);
        }

        boolean joined() {
            if (player != null) return true;
            var p = server.getPlayerList().getPlayer(profile);
            if (p == null || !p.connection.isAcceptingMessages()) return false;
            player = p;
            if (second) {
                homeX = savedX(false);
                checkHost();
            } else new BoundaryPlayers(server).seed(p, n, profile);
            if (HostEffects.LINKED) HostEffects.seed(p, 1);
            p.connection.send(new ClientboundSetCarriedItemPacket(2));
            p.inventoryMenu.broadcastFullState();
            LOG.info("C9 host {} loaded, restored={}", n, second);
            return true;
        }

        double savedX(boolean write) {
            // The other login may have nudged this player before the host was frozen.
            var file = directory.resolve("host" + n + ".position");
            try {
                if (write) Files.writeString(file, Double.toString(player.getX()), StandardOpenOption.CREATE_NEW);
                double x = Double.parseDouble(Files.readString(file));
                check(Math.abs(x - (n - 1.5)) < .3, "left host pad");
                return x;
            } catch (IOException e) {
                throw new IllegalStateException("No trial return mark", e);
            }
        }

        void checkHost() { BoundaryPlayers.checkHome(player, n, false, homeX, profile); }

        void bind(Room location, Session session) {
            if (!second) homeX = savedX(true);
            checkHost();
            if (HostEffects.LINKED) HostEffects.linked(player, "before");
            room = location;
            room.seats.add(this);
            FieldPilot.checkContact(player, false);
            lease = PlayerBoundary.enter(player, store, session, room.site, room.run.key());
            pilot = new FieldPilot(store, player, session, room.run, room.site);
            pilot.routeSteps();
            pilot.measure(room.run);
            var listener = pilot.listener();
            token = listener.subscription();
            PacketDistributor.sendToPlayer(player, new Bind(listener.connection(), token,
                    listener.actor(), room.run.key().raid(), room.site.site));
        }

        Stock carried() { return ((InRaid) await(store.view(pilot.session))).carried(); }
        double x() { return pilot.frame.feet().x; }
        Body body() { return room.run.scene().body(pilot.listener().actor()); }
        long version() { return target == null ? 0 : target.rootVersion(); }

        void receive(Intent m) {
            if (!token.equals(m.token())) {
                rejectedProbe |= m.op() == Op.OPEN && m.input().forward() == -1;
                stale++;
                return;
            }
            if (m.cue() != cue || m.serial() <= serial || exited && cue != HOME) return;
            serial = m.serial();
            if (cue == LOBBY || cue == HOME || cue == ENTER) {
                if (m.op() == Op.READY) ready = true;
                return;
            }
            if (pilot == null || cue == DONE) return;
            if (!pilot.offer(pilot.listener(), serial, m.input(), m.yaw(), m.pitch())) return;
            stopped = m.input().blocked();
            if (m.op() == Op.SAMPLE) return;
            switch (m.op()) {
                case OPEN -> {
                    if (this == a && cue == CLOSED && x() > 2.65 && !body().recorded()) {
                        room.run = await(fields.environment(room.run.stamp(), Weather.RAIN, true, false, false));
                        room.site.project(room.run);
                        mark(APPROACH);
                    }
                }
                case DROP -> {
                    if (this == giver && !apart && cue == APPROACH && stopped) dropped = true;
                }
                case SEARCH -> {
                    if (this == receiver && cue == REVEAL && stopped && !searched && version() == m.version()) {
                        await(store.loot().begin(pilot.session, pilot.listener().actor(), target)).orElseThrow();
                        started = room.run.scene().elapsedMs();
                        searched = true;
                    }
                }
                case TAKE -> {
                    if (cue == TAKE && stopped && claim == null && version() == m.version()) {
                        claim = new Loot.Move(UUID.randomUUID(), room.run.key(), Loot.Direction.TAKE, BAG,
                                target.version(), carried().version(), m.version());
                    }
                }
                case BAG -> {
                    // Focus loss also blocks input. It cannot count as inspecting the bag.
                    if (solo && cue == APPROACH && stopped && x() > 5) bagOpened = true;
                }
                case SEEN -> {
                    if (cue == OBSERVE) seen = true;
                }
            }
        }

        Posture observed() {
            // Do not reveal entities not already paired by vanilla, even in the same room.
            for (var actor : room.seats) {
                if (actor == this || actor.exited || actor.player.serverLevel() != player.serverLevel()
                        || actor.player.isInvisibleTo(player) || actor.body().outcome() != Outcome.ALIVE
                        || !player.serverLevel().getChunkSource().chunkMap.getPlayersWatching(actor.player).contains(player))
                    continue;
                var f = actor.pilot.frame;
                return new Posture(actor.player.getId(), (float) f.body().height(), f.ground());
            }
            return Posture.NONE;
        }

        void send() {
            if (player == null) return;
            if (cue == LOBBY || cue == HOME || cue == DONE || exited) {
                PacketDistributor.sendToPlayer(player, Update.lobby(token, cue == CROSS ? RETURN : cue));
                return;
            }
            var f = pilot.frame;
            var s = room.run.scene();
            // A successful drop or pickup can change ownership after this tick's motion sample.
            var state = (InRaid) await(store.view(pilot.session));
            var stock = state.carried();
            if (stock.version() != publishedGear) {
                PacketDistributor.sendToPlayer(player, CarriedGear.from(state, room.run.key().raid(),
                        pilot.listener().actor(), token));
                publishedGear = stock.version();
            }
            var load = FieldPilot.carry(stock);
            var navigation = CarriedNavigation.from(state, room.pair.plan().map(), NavigationLoadout.NEEDLE, NavigationLoadout.SLOT);
            int charge = stock.entries().stream().filter(e -> e.item().id().equals(CELL))
                    .mapToInt(e -> e.item().chargePercent().orElseThrow()).findFirst().orElse(-1);
            if (this == receiver && cue == TAKE) {
                charge = await(store.loot().nearby(pilot.session, room.run.key())).revealed()
                        .getFirst().item().chargePercent().orElseThrow();
            }
            boolean start = this == a || !apart && (cue == CROSS ? a.x() > 10.75 : a.stopped && a.x() > 5);
            int exit = body().enteredMs() < 0 ? -1 : (int) (s.elapsedMs() - body().enteredMs());
            PacketDistributor.sendToPlayer(player, new Update(token, cue, s.elapsedMs(), f.feet().x, f.feet().y,
                    f.feet().z, f.baseYaw(), player.getXRot(), (float) f.body().height(),
                    (float) f.body().lean(), (float) f.body().stamina(), load.grams(), charge, version(),
                    s.open(), start, exit, observed(), navigation, Gauges.from(f)));
            pilot.notifyMaintenance(room.run);
        }

        void returned() {
            if (exited || body().outcome() == Outcome.ALIVE) return;
            var s = room.run.scene();
            if (!apart) {
                boolean timeout = body().outcome() == Outcome.MAINTENANCE_EXIT && room.run.maintenance()
                        && room.run.remainingMs() == 0 && body().enteredMs() == -1;
                boolean walkedOut = body().outcome() == Outcome.EXTRACTED && s.elapsedMs() - body().enteredMs() == 10_000;
                check((timeout || walkedOut) && body().recorded() && passedRoof && slab, "incomplete traversal");
                var home = (Preparation) await(store.view(pilot.session));
                if (solo || this == receiver) intact(home.equipment());
                else check(home.equipment().entries().isEmpty(), "pack duplicated");
                if (this == b) check(home.stash().entries().size() == 6, "stash changed");
            }
            if (volume != null) volume.mark("HOME");
            if (HostEffects.LINKED) HostEffects.linked(player, "field");
            check(lease.finish() && !FieldPilot.drives(player), "movement still active");
            FieldPilot.checkContact(player, false);
            player.connection.send(new ClientboundSetCarriedItemPacket(2));
            checkHost();
            exited = true;
            token = UUID.randomUUID();
            LOG.info("C9 returned seat={} time={} result={} own={} peer={} rejected={}", n,
                    s.elapsedMs(), body().outcome(), self, other, stale);
        }
    }

    private final class Room {
        final TrialGround site;
        final FieldFootsteps footsteps;
        final List<Seat> seats = new ArrayList<>();
        final TrialTeams.Pair pair;
        FieldRun run;

        Room(TrialGround site, int leader) {
            this.site = site;
            pair = people.pair(leader, second ? 2 : 1);
            run = new TrialTeams(store).enter(pair, site);
            run = await(fields.move(pair.leader(), run.stamp(), new Point(observation == null ? 1.12 : 2.4, 64, 7.5)));
            if (!apart) run = await(fields.move(pair.partner(), run.stamp(), new Point(.5, 64, 7.5)));
            site.project(run);
            footsteps = new FieldFootsteps(run.key());
        }

        void step() {
            if (run.maintenance() && run.remainingMs() <= 50) site.verify(run);
            var measured = new LinkedHashMap<Session, Point>();
            var sources = new LinkedHashMap<Listener, FieldFootsteps.Feet>();
            for (var peer : seats) {
                if (peer.exited) continue;
                var pilot = peer.pilot;
                var p = pilot.measure(run);
                check(!pilot.frame.inWall() && Math.abs(p.z() - 7.5) <= .05, "off route " + p);
                peer.passedRoof |= p.x() > 7.5 && p.x() < 8.5 && pilot.frame.collider() <= 1.5;
                peer.slab |= p.y() == 64.5;
                measured.put(pilot.session, p);
                sources.put(pilot.listener(), pilot.feet);
            }
            run = site.drive(run, measured);
            if (run.maintenance() && run.phase() == FieldRun.Phase.SEALED) {
                seats.forEach(Seat::returned);
                return;
            }
            check(run.phase() == FieldRun.Phase.RUNNING, "route timed out");
            for (var step : footsteps.route(run, await(fields.listeners(run.key())), sources)) {
                var peer = seats.stream().filter(p -> p.pilot.listener().equals(step.recipient())).findFirst().orElseThrow();
                if (step.own()) peer.self++;
                else peer.other++;
                var sound = new Sound(new FieldFootsteps.Contact(step.payload()));
                PacketDistributor.sendToPlayer(peer.player, sound);
                if (step.sequence() == 1) PacketDistributor.sendToPlayer(peer.player, sound);
            }
            if (jump != null && cue == CLOSED) jump.record(run.scene().elapsedMs(), a.pilot.frame, a.self);
            if (observation != null && cue == CLOSED) for (var peer : seats) {
                observation.record(run.scene().elapsedMs(), peer.n, peer.pilot.frame, peer.self, peer.other);
            }
            seats.forEach(Seat::returned);
        }

        void close() {
            if (run.phase() == FieldRun.Phase.RUNNING) {
                site.verify(run);
                run = await(fields.advance(run.stamp(), run.deadlineMs()));
            }
            seats.forEach(Seat::returned);
            var state = site.reset(await(fields.beginCleanup(run.stamp())));
            check(state.phase() == FieldRun.Phase.RETIRED && site.clean()
                    && await(fields.listeners(run.key())).isEmpty(), "room not clean");
        }
    }

    private void enter() {
        if (volume != null) volume.mark("ENTER");
        if (!second) {
            west.initialize();
            east.initialize();
        } else {
            check(west.read().phase() == FieldRun.Phase.RETIRED && west.clean() && east.clean(), "previous room still dirty");
            for (var ground : List.of(west, east)) await(fields.verify(ground.read().stamp(), true));
        }
        one = new Room(west, 1);
        if (apart) two = new Room(east, 3);
        west.endInspection();
        east.endInspection();
        a.bind(one, one.pair.leader());
        if (apart) b.bind(two, two.pair.leader());
        else if (!solo) b.bind(one, one.pair.partner());
        if (!apart) {
            intact(giver.carried());
            if (!solo) check(receiver.carried().entries().isEmpty(), "unexpected carried kit");
        }
        mark(ENTER);
        if (maintenance != null) maintenance.begin(() -> one.run);
    }

    private void drop() {
        var stock = giver.carried();
        var loot = store.loot();
        var actor = giver.pilot.listener().actor();
        var held = stock.entries().stream().filter(e -> e.item().id().equals(BAG)).findFirst().orElseThrow();
        await(loot.move(giver.pilot.session, actor, new Loot.Move(UUID.randomUUID(), one.run.key(),
                Loot.Direction.DROP, BAG, held.item().version(), stock.version(), 0)));
        var g = await(loot.nearby(receiver.pilot.session, one.run.key()));
        check(g.revealed().isEmpty() && g.drops().size() == 1, "unsearched or out-of-reach pack");
        target = new Loot.Target(g.key(), g.ground(), g.version(), BAG, g.drops().getFirst().entry().item().version());
        mark(REVEAL);
    }

    private void contest() {
        var loot = store.loot();
        // Hold both client intents at the same revision and choose a repeatable submission order.
        // The store itself has no notion of a designated winner.
        var first = loot.move(receiver.pilot.session, receiver.pilot.listener().actor(), receiver.claim);
        var later = loot.move(giver.pilot.session, giver.pilot.listener().actor(), giver.claim);
        var receipt = await(first);
        try {
            await(later);
            throw new IllegalStateException("second pickup accepted");
        } catch (CompletionException e) {
            if (!(e.getCause() instanceof Admission.Rejected r) || r.reason() != Reason.VERSION_CHANGED) throw e;
        }
        check(await(loot.move(receiver.pilot.session, receiver.pilot.listener().actor(), receiver.claim)).equals(receipt),
                "lost receipt");
        intact(receiver.carried());
        check(giver.carried().entries().isEmpty(), "former owner kept a copy");
        LOG.info("C9 contest {} winner={} loser=VERSION_CHANGED charge=72 original=true", phase, receiver.n);
        mark(CROSS);
    }

    private void mark(Cue next) {
        LOG.info("C9 {} -> {} t={} x={}/{}", cue, next, one == null ? 0 : one.run.scene().elapsedMs(),
                a.pilot == null ? 0 : a.x(), b.pilot == null ? 0 : b.x());
        if (volume != null) {
            if (next == DONE) volume.finish(directory);
            else volume.mark(next.name());
        }
        cue = next;
        for (var p : peers) p.ready = false;
        age = 0;
    }

    private void home() {
        check(a.rejectedProbe && (solo || b.rejectedProbe), "missing old-token probes");
        if (solo) {
            check(a.self > 0 && a.other == 0, "unexpected solo contacts");
        } else if (apart) {
            check(a.self > 0 && a.other == 0 && b.self == (observation == null ? 0 : 2) && b.other == 0 && one.run.scene().open()
                    && !two.run.scene().open() && one.run.scene().elapsedMs() == two.run.scene().elapsedMs(),
                    "cross-field observation");
        } else check(a.self > 0 && b.self > 0 && a.self == b.other && a.other == b.self, "missing peer contacts");
        if (jump != null) jump.finish(directory);
        if (observation != null) observation.finish(directory, phase);
        one.close();
        if (maintenance != null) maintenance.finish(one.run);
        if (apart) two.close();
        mark(HOME);
    }

    @Override public boolean test(String name) {
        age++;
        if (age % 100 == 0) {
            LOG.info("C9 waiting {} age={} ready={}/{} x={}/{}", cue, age, a.ready, b.ready,
                    a.pilot == null ? 0 : a.x(), b.pilot == null ? 0 : b.x());
        }
        if (cue == DONE) return age > 30;
        boolean joined = a.joined() & (solo || b.joined());
        if (!joined) return false;
        if (volume != null) volume.attach(a.player.connection.getConnection().channel(), server.getCompressionThreshold());
        for (var p : peers) check(server.getPlayerList().getPlayer(p.profile) == p.player, "lost peer");
        int limit = cue == LOBBY ? 4800 : cue == CROSS && maintenance != null ? 660 : 490;
        check(age < limit, "peer checkpoint timeout " + cue);
        boolean both = a.ready && (solo || b.ready);
        if (cue != LOBBY && cue != ENTER && cue != HOME) {
            one.step();
            if (maintenance != null) maintenance.replay(() -> one.run);
            if (apart) two.step();
        }
        switch (cue) {
            case LOBBY -> {
                if (both && west.loaded() && east.loaded()) enter();
            }
            case ENTER -> {
                // Vanilla normally refreshes pairings on inbound movement. The pilots are stationary
                // until both clients have received the new dimension, terrain and roster.
                for (var p : peers) p.player.serverLevel().getChunkSource().move(p.player);
                if (both) mark(CLOSED);
            }
            case APPROACH -> {
                if (solo && a.bagOpened && a.stopped) mark(OBSERVE);
                else if (apart && a.x() > 5 && a.stopped && b.stopped) mark(OBSERVE);
                else if (!solo && !apart && giver.dropped && a.stopped && b.stopped && a.x() > 5 && b.x() > 4
                        && a.x() - b.x() <= 1.3 && a.x() - b.x() > .61) drop();
            }
            case OBSERVE -> {
                if (solo && a.seen) {
                    check(a.stopped && a.x() < 6.9, "continued while bag open");
                    mark(CROSS);
                } else if (a.seen && b.seen) home();
            }
            case REVEAL -> {
                if (started >= 0 && !await(store.loot().nearby(receiver.pilot.session, one.run.key())).revealed().isEmpty()) {
                    LOG.info("C9 search took {} ms", one.run.scene().elapsedMs() - started);
                    mark(TAKE);
                }
            }
            case TAKE -> {
                if (giver.claim != null && receiver.claim != null) contest();
            }
            case CROSS -> {
                if (volume != null && !a.exited && a.body().enteredMs() >= 0) volume.mark("EXTRACT");
                if (a.exited && (solo || b.exited)) home();
            }
            case HOME -> {
                if (both) {
                    for (var peer : peers) peer.checkHost();
                    if (HostEffects.LINKED) HostEffects.linked(a.player, "after");
                    server.getPlayerList().saveAll();
                    mark(DONE);
                }
            }
        }
        peers.forEach(Seat::send);
        return false;
    }
}
