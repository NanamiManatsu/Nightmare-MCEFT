package io.github.nanamimanatsu.fieldprobe;


import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.FieldFootsteps;
import io.github.nanamimanatsu.mceft.motion.MotionInput;
import io.github.nanamimanatsu.mceft.storage.*;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;
import io.github.nanamimanatsu.mceft.storage.FieldStore.Listener;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;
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
import static io.github.nanamimanatsu.fieldprobe.TrialTeams.id;

/** Two independent game connections. The loopback harness can ask a client to perform a task,
 * but it never supplies the actor's input, pickup request or arrival position on its behalf. */
final class PeerScenario {
    private static final Logger LOG = LogUtils.getLogger();
    private final MinecraftServer server;
    private final Path directory;
    private final AdmissionStore store;
    private final FieldStore fields;
    private final TrialGround west, east;
    private final boolean apart, second;
    private final Seat a, b, giver, receiver;
    private final List<Seat> peers;
    private final CampaignTeams people;
    private final String phase;
    private Cue cue = LOBBY;
    private int age;
    private Room one, two;
    private Loot.Target target;
    private long started = -1;

    static CampaignTeams accounts(AdmissionStore store, String phase) {
        String[] names = System.getProperty("mceft.peers").split(",");
        int remote = phase.equals("apart") ? 3 : 2;
        check(names.length == 2 && !names[0].equals(names[1]), "unknown pair");
        return new CampaignTeams(store, n -> n == 1 ? UUIDUtil.createOfflinePlayerUUID(names[0])
                : n == remote ? UUIDUtil.createOfflinePlayerUUID(names[1]) : id(n));
    }

    PeerScenario(MinecraftServer server, Path dir, String phase, AdmissionStore store, TrialGround west, TrialGround east) {
        check(server.getLocalIp().equals("127.0.0.1") && server.getPort() >= 1024
                && server.getPlayerList().isUsingWhitelist() && server.getMaxPlayers() == 2, "loopback only");
        this.server = server;
        directory = dir;
        this.store = store;
        this.phase = phase;
        this.west = west;
        this.east = east;
        fields = store.fields();
        apart = phase.equals("apart");
        second = phase.equals("second");
        people = accounts(store, phase);
        a = new Seat(1, 1);
        b = new Seat(2, apart ? 3 : 2);
        peers = List.of(a, b);
        giver = second ? b : a;
        receiver = second ? a : b;
        server.overworld().setDefaultSpawnPos(WaitingArea.FEET.east(), 0);
        server.getGameRules().getRule(GameRules.RULE_SPAWN_RADIUS).set(0, server);
        server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
        server.getGameRules().getRule(GameRules.RULE_NATURAL_REGENERATION).set(false, server);
        CampaignClock.bind(store, CampaignClock.START + (second ? 60 : 0));
        try {
            Files.writeString(dir.resolveSibling(phase + ".port"), Integer.toString(server.getPort()),
                    StandardOpenOption.CREATE_NEW);
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot announce trial", ex);
        }
        LOG.info("C9 waiting for two local clients {}", phase);
    }

    void intent(ServerPlayer p, Intent msg) {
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
        long serial;
        double homeX;
        boolean ready, dropped, searched, exited, seen, passedRoof, slab, stopped;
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
            room = location;
            room.seats.add(this);
            lease = PlayerBoundary.enter(player, store, session, room.site, room.run.key());
            pilot = new FieldPilot(store, player, session, room.run);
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
                case SEEN -> {
                    if (cue == OBSERVE) seen = true;
                }
            }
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
            var stock = carried();
            var load = FieldPilot.carry(stock);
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
                    s.open(), start, exit));
        }

        void returned() {
            if (exited || body().outcome() == Outcome.ALIVE) return;
            var s = room.run.scene();
            if (!apart) {
                check(body().outcome() == Outcome.EXTRACTED && body().recorded() && s.elapsedMs() - body().enteredMs() == 10_000
                        && passedRoof && slab, "incomplete traversal");
                var home = (Preparation) await(store.view(pilot.session));
                if (this == receiver) intact(home.equipment());
                else check(home.equipment().entries().isEmpty(), "pack duplicated");
                if (this == b) check(home.stash().entries().size() == 6, "stash changed");
            }
            check(lease.finish() && !FieldPilot.drives(player), "movement still active");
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
            run = await(fields.move(pair.leader(), run.stamp(), new Point(1.12, 64, 7.5)));
            if (!apart) run = await(fields.move(pair.partner(), run.stamp(), new Point(.5, 64, 7.5)));
            site.project(run);
            footsteps = new FieldFootsteps(run.key());
        }

        void step() {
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
            run = await(fields.drive(run.stamp(), measured));
            check(run.phase() == FieldRun.Phase.RUNNING, "route timed out");
            for (var step : footsteps.route(run, await(fields.listeners(run.key())), sources)) {
                var peer = seats.stream().filter(p -> p.pilot.listener().equals(step.recipient())).findFirst().orElseThrow();
                if (step.own()) peer.self++;
                else peer.other++;
                var sound = new Sound(new FieldFootsteps.Contact(step.payload()));
                PacketDistributor.sendToPlayer(peer.player, sound);
                if (step.sequence() == 1) PacketDistributor.sendToPlayer(peer.player, sound);
            }
            seats.forEach(Seat::returned);
        }

        void close() {
            site.verify(run);
            run = await(fields.advance(run.stamp(), FieldTemplate.DEPOT.durationMs()));
            seats.forEach(Seat::returned);
            var state = site.reset(await(fields.beginCleanup(run.stamp())));
            check(state.phase() == FieldRun.Phase.RETIRED && site.clean()
                    && await(fields.listeners(run.key())).isEmpty(), "room not clean");
        }
    }

    private void enter() {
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
        else b.bind(one, one.pair.partner());
        if (!apart) {
            intact(giver.carried());
            check(receiver.carried().entries().isEmpty(), "unexpected carried kit");
        }
        mark(ENTER);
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
        cue = next;
        for (var p : peers) p.ready = false;
        age = 0;
    }

    private void home() {
        check(a.rejectedProbe && b.rejectedProbe, "missing old-token probes");
        if (apart) {
            check(a.self > 0 && a.other == 0 && b.self == 0 && b.other == 0 && one.run.scene().open()
                    && !two.run.scene().open() && one.run.scene().elapsedMs() == two.run.scene().elapsedMs(),
                    "cross-field observation");
        } else check(a.self > 0 && b.self > 0 && a.self == b.other && a.other == b.self, "missing peer contacts");
        one.close();
        if (apart) two.close();
        mark(HOME);
    }

    boolean test(String name) {
        age++;
        if (age % 100 == 0) {
            LOG.info("C9 waiting {} age={} ready={}/{} x={}/{}", cue, age, a.ready, b.ready,
                    a.pilot == null ? 0 : a.x(), b.pilot == null ? 0 : b.x());
        }
        if (cue == DONE) return age > 30;
        boolean joined = a.joined() & b.joined();
        if (!joined) return false;
        for (var p : peers) check(server.getPlayerList().getPlayer(p.profile) == p.player, "lost peer");
        check(cue == LOBBY ? age < 4800 : age < 490, "peer checkpoint timeout " + cue);
        boolean both = a.ready && b.ready;
        if (cue != LOBBY && cue != ENTER && cue != HOME) {
            one.step();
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
                if (apart && a.x() > 5 && a.stopped && b.stopped) mark(OBSERVE);
                else if (!apart && giver.dropped && a.stopped && b.stopped && a.x() > 5 && b.x() > 4
                        && a.x() - b.x() <= 1.3 && a.x() - b.x() > .61) drop();
            }
            case OBSERVE -> {
                if (a.seen && b.seen) home();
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
                if (a.exited && b.exited) home();
            }
            case HOME -> {
                if (both) {
                    for (var peer : peers) peer.checkHost();
                    server.getPlayerList().saveAll();
                    mark(DONE);
                }
            }
        }
        peers.forEach(Seat::send);
        return false;
    }
}
