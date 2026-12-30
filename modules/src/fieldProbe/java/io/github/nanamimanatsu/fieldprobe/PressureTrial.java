package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.FieldFootsteps;
import io.github.nanamimanatsu.mceft.motion.MotionInput;
import io.github.nanamimanatsu.mceft.storage.*;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun.Point;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;
import static io.github.nanamimanatsu.fieldprobe.TrialTeams.id;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Outcome.*;

/** A fresh server per workload. Real ticks and storage, embedded players, no graphics or wire costs. */
final class PressureTrial {
    private enum Mode { EMPTY, HOME, SOLO, TOGETHER, APART, OFFLINE, GUARD, REUSE }
    private final Mode mode = Mode.valueOf(System.getProperty("mceft.field.load").toUpperCase(Locale.ROOT));
    private final boolean full = "full".equals(System.getProperty("mceft.field.sample"));
    private final int warm = full ? 2400 : 100, count = full ? 6000 : 300, cycle = full ? 600 : 100;
    private final MinecraftServer server;
    private final AdmissionStore store;
    private final FieldStore fields;
    private final TrialGround west, east;
    private final PressureLog log;
    private final List<Room> rooms = new ArrayList<>();
    private final Map<Integer, ProbePlayer> users = new LinkedHashMap<>();
    private int index, planned, retired;

    PressureTrial(MinecraftServer server, AdmissionStore store, TrialGround west, TrialGround east, Path dir) {
        HostExtension.loaded(server);
        this.server = server;
        this.store = store;
        this.fields = store.fields();
        this.west = west;
        this.east = east;
        this.log = new PressureLog(server, dir, store.measureWriter());
    }

    private static int pad(int n) { return n == 1 ? 1 : 2; }

    private ProbePlayer login(int n) {
        return users.computeIfAbsent(n, k -> {
            var host = new BoundaryPlayers(server);
            var p = host.login(k);
            host.seed(p.player, pad(k), id(k));
            // The normal fixture lasts five minutes. Keep the same effect for the seven-minute home control.
            p.player.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 14_000, 0, false, false));
            if (n == 1) HostEffects.seed(p.player, 1);
            return p;
        });
    }

    private static final class Driver {
        private static final MotionInput FORWARD = new MotionInput(1, 0, false, List.of());
        private static final MotionInput BACK = new MotionInput(-1, 0, false, List.of());
        final FieldPilot pilot;
        final PlayerBoundary lease;
        private boolean reverse;

        Driver(ProbePlayer user, AdmissionStore store, Session session, TrialGround site, FieldRun run) {
            lease = PlayerBoundary.enter(user.player, store, session, site, run.key());
            pilot = new FieldPilot(store, user.player, session, run, site);
            pilot.routeSteps();
        }

        Point walk(FieldRun run, int tick) {
            double z = run.scene().body(pilot.listener().actor()).position().z();
            if (z >= 9) reverse = true;
            if (z <= 6) reverse = false;
            check(pilot.offer(pilot.listener(), tick, reverse ? BACK : FORWARD, 0, 0), "C35 input rejected");
            var point = pilot.measure(run);
            check(!pilot.frame.inWall() && point.y() == 64 && point.z() > 4 && point.z() < 11,
                    "C35 outside the yard " + point);
            return point;
        }
    }

    private final class Room {
        final TrialGround site;
        final List<Driver> drivers = new ArrayList<>();
        final FieldFootsteps audio;
        FieldRun run;

        Room(TrialGround site, int leader, int active) {
            this.site = site;
            int other = leader + 1;
            var a = new CampaignTeams(store).login(leader);
            var b = new CampaignTeams(store).login(other);
            var plan = new Plan(id(23_000 + ++planned), FieldTemplate.DEPOT.map(), Shift.FIRST,
                    member(a, leader), member(b, other));
            await(store.ready(a, plan));
            await(store.ready(b, plan));
            log.mark("ready");
            run = new TrialTeams(store).enter(new TrialTeams.Pair(plan, a, b), site);
            log.mark("admit");
            // A1 requires two profiles. Settle unused seats before measuring, with no hidden live bodies.
            run = await(fields.move(a, run.stamp(), active >= 1 ? new Point(.85, 64, 6) : new Point(13, 64, 6)));
            run = await(fields.move(b, run.stamp(), active == 2 ? new Point(2, 64, 6) : new Point(13, 64, 9)));
            if (active < 2) run = await(fields.advance(run.stamp(), 10_000));
            site.project(run);
            log.mark("project");
            if (active >= 1) drivers.add(new Driver(login(leader), store, a, site, run));
            else await(store.disconnect(a));
            if (active == 2) drivers.add(new Driver(login(other), store, b, site, run));
            else await(store.disconnect(b));
            if (mode == Mode.OFFLINE) {
                var old = drivers.removeLast().pilot.listener();
                users.remove(other).close();
                check(site.resting.containsKey(old.actor()) && !await(fields.accepts(run.stamp(), old)), "C35 logout");
            }
            check(live() == active && site.actor(run.scene().sentry()).isNoAi(), "C35 wrong actors");
            audio = new FieldFootsteps(run.key());
            log.mark("bind");
        }

        private Member member(Session session, int n) {
            var gear = ((Preparation) await(store.view(session))).equipment();
            checkPack(n, gear);
            return new Member(id(n), gear.version());
        }

        int live() {
            return (int) run.scene().bodies().stream().filter(b -> b.outcome() == ALIVE).count();
        }

        int tick() {
            long before = run.scene().elapsedMs();
            var measured = new LinkedHashMap<Session, Point>();
            var sources = new LinkedHashMap<FieldStore.Listener, FieldFootsteps.Feet>();
            for (var d : drivers) {
                measured.put(d.pilot.session, d.walk(run, index));
                sources.put(d.pilot.listener(), d.pilot.feet);
            }
            run = site.drive(run, measured);
            check(run.scene().elapsedMs() == before + 50 && live() == drivers.size() + site.resting.size(),
                    "C35 clock or ownership changed");
            var listeners = await(fields.listeners(run.key()));
            check(listeners.size() == drivers.size() && sources.keySet().containsAll(listeners), "C35 stale listener");
            return audio.route(run, listeners, sources).size();
        }

        void close() {
            // Fast-forward the fixture's extraction and remaining guard time, never the measured movement loop.
            int z = 6;
            for (var d : drivers) run = await(fields.move(d.pilot.session, run.stamp(), new Point(13, 64, z++)));
            run = await(fields.advance(run.stamp(), run.deadlineMs()));
            log.mark("settle");
            for (var body : run.scene().bodies()) {
                var expected = site.resting.containsKey(body.participation()) ? MISSING : EXTRACTED;
                check(body.recorded() && body.outcome() == expected, "C35 wrong result");
            }
            for (var d : drivers) {
                check(d.lease.finish(), "C35 failed to release player");
                await(store.disconnect(d.pilot.session));
            }
            log.mark("return");
            var result = site.reset(await(fields.beginCleanup(run.stamp())));
            check(result.phase() == FieldRun.Phase.RETIRED && site.clean() && site.resting.isEmpty(), "C35 dirty slot");
            retired++;
            log.mark("reset");
        }
    }

    private void setup() {
        CampaignClock.bind(store, CampaignClock.START);
        west.initialize();
        east.initialize();
        west.endInspection();
        east.endInspection();
        switch (mode) {
            case EMPTY -> {}
            case HOME -> { login(1); login(2); }
            case SOLO -> rooms.add(new Room(west, 1, 1));
            case TOGETHER, OFFLINE, REUSE -> rooms.add(new Room(west, 1, 2));
            case GUARD -> rooms.add(new Room(west, 1, 0));
            case APART -> {
                rooms.add(new Room(west, 1, 1));
                rooms.add(new Room(east, 3, 1));
            }
        }
    }

    private void checkPack(int account, Stock gear) {
        if (account != 1) return;
        if (retired > 0) {
            CampaignTeams.intact(gear);
            return;
        }
        // The seed is found in raid. This mark is cleared only once the gear has actually entered a field.
        var bag = CampaignTeams.find(gear, CampaignTeams.BAG);
        var cell = CampaignTeams.find(gear, CampaignTeams.CELL);
        check(bag.foundInRaid() && cell.foundInRaid() && bag.placement().parent().equals(gear.id())
                && cell.placement().parent().equals(CampaignTeams.BAG)
                && cell.item().chargePercent().orElseThrow() == 72, "C35 invalid starting gear");
    }

    private void finish() {
        rooms.forEach(Room::close);
        check(planned == retired, "C35 stale room");
        for (var entry : users.entrySet()) {
            int k = entry.getKey();
            var user = entry.getValue();
            BoundaryPlayers.checkHome(user.player, pad(k), false, pad(k) - 1.5, id(k));
            user.close();
        }
        check(server.getPlayerCount() == 0, "C35 leaked player");
        var session = new CampaignTeams(store).login(1);
        checkPack(1, ((Preparation) await(store.view(session))).equipment());
        await(store.disconnect(session));
    }

    boolean tick(long start) throws IOException {
        if (index == 0) {
            if (!west.loaded() || !east.loaded()) return false;
            setup();
            log.start(mode.name(), warm, count);
            index++;
            return false;
        }
        if (index <= warm + count) {
            long post = System.nanoTime();
            for (var p : users.values()) {
                p.player.doTick();
                p.clearPackets();
            }
            int bodies = 0, offline = 0, steps = 0;
            for (var room : rooms) {
                steps += room.tick();
                bodies += room.live();
                offline += room.site.resting.size();
            }
            int activeRooms = rooms.size();
            if (mode == Mode.REUSE && index % cycle == 0) {
                log.beginTransition();
                rooms.removeFirst().close();
                if (index < warm + count) rooms.add(new Room(west, 1, 2));
                log.endTransition();
            }
            log.record(start, post, index, activeRooms, bodies, offline, steps, retired);
        } else if (index == warm + count + 1) {
            log.finish(start);
            finish();
        } else if (index >= warm + count + 41 && !west.loaded() && !east.loaded()
                && !west.level.getChunkSource().chunkMap.hasWork() && !east.level.getChunkSource().chunkMap.hasWork()) {
            LogUtils.getLogger().info("C35 {} retired={} unloaded both", mode, retired);
            return true;
        }
        index++;
        return false;
    }
}
