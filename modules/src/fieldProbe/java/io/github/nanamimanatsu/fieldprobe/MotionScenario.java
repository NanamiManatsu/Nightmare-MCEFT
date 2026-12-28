package io.github.nanamimanatsu.fieldprobe;


import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.FieldFootsteps;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import io.github.nanamimanatsu.mceft.motion.MotionInput;
import io.github.nanamimanatsu.mceft.storage.*;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;
import io.github.nanamimanatsu.mceft.storage.FieldStore.Listener;
import net.minecraft.server.MinecraftServer;

import java.util.*;

import static io.github.nanamimanatsu.fieldprobe.CampaignTeams.*;
import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;
import static io.github.nanamimanatsu.fieldprobe.TrialTeams.id;
import static io.github.nanamimanatsu.mceft.motion.MotionInput.*;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Outcome.*;

/** One sample per real server tick. Apart from placing the start marks, no position is scripted. */
final class MotionScenario {
    private static final MotionInput GO = new MotionInput(1, 0, false, List.of());
    private static final MotionInput CROUCH = new MotionInput(0, 0, false, List.of(Action.CROUCH));
    private static final MotionInput LEAN = new MotionInput(0, 0, false, List.of(Action.LEFT));
    private static final Point START = new Point(1.12, 64, 7.5);
    private enum Stage { CLOSED, OPEN, SEARCH, LOW, CROSS, EXIT }
    private final AdmissionStore store;
    private final FieldStore fields;
    private final TrialGround west, east;
    private final BoundaryPlayers host;
    private FieldRun left, right;
    private FieldFootsteps local, remote;
    private Seat a, b, c;
    private Stage stage;
    private int ticks, age;
    private Loot.Target target;
    private double xA, xB;
    private final Set<Surface> heard = EnumSet.noneOf(Surface.class);

    MotionScenario(MinecraftServer server, AdmissionStore store, TrialGround west, TrialGround east) {
        this.store = store;
        this.west = west;
        this.east = east;
        fields = store.fields();
        host = new BoundaryPlayers(server);
    }

    private final class Seat {
        final int n;
        final ProbePlayer client;
        final PlayerBoundary lease;
        final FieldPilot pilot;
        FieldFootsteps.Receiver receiver;
        FieldFootsteps.Delivery previous;
        long last;
        int self, other;
        boolean ended, passedSlab, blocked;
        Seat(int n, Session session, TrialGround site, FieldRun run) {
            this.n = n;
            client = host.login(n);
            host.seed(client.player, n);
            lease = PlayerBoundary.enter(client.player, store, session, site, run.key());
            pilot = new FieldPilot(store, client.player, session, run, site);
            receiver = new FieldFootsteps.Receiver(pilot.listener(), run);
        }

        Stock kit() { return ((InRaid) await(store.view(pilot.session))).carried(); }
        double x() { return pilot.frame.feet().x; }
        boolean low() { return pilot.frame.body().height() == 0; }

        void input(MotionInput keys) {
            if (ended) return;
            check(pilot.offer(pilot.listener(), ticks, keys, -90, 0)
                    && !pilot.offer(pilot.listener(), ticks, GO, -90, 0), "input replay");
        }

        void listen(FieldFootsteps.Delivery step, FieldRun run) {
            long now = run.scene().elapsedMs();
            check(step.recipient().equals(pilot.listener()) && step.sequence() == ++last
                    && step.ms() == now && step.gain() > 0 && step.gain() <= 1
                    && receiver.receive(step, now) && !receiver.receive(step, now), "step replay or gap");
            check(step.own() ? step.gain() == 1 : step.gain() < 1, "own/other gains");
            if (step.own()) self++;
            else other++;
            heard.add(step.surface());
            previous = step;
        }

        void resubscribe() {
            var old = pilot.listener();
            check(previous != null, "missing pre-change step");
            var fresh = pilot.subscribe(left);
            // Replay within the original freshness window so expiry cannot mask a token bug.
            long now = previous.ms();
            receiver.close();
            check(!receiver.receive(previous, now) && !await(fields.accepts(left.stamp(), old))
                    && !pilot.offer(old, ticks + 1, GO, -90, 0), "late packet changed authority");
            receiver = new FieldFootsteps.Receiver(fresh, left);
            check(!receiver.receive(previous, now) && !a.pilot.offer(fresh, ticks + 1, GO, -90, 0),
                    "cached contact or foreign subscription");
            last = 0;
        }

        void returned(FieldRun run) {
            if (ended) return;
            var body = run.scene().body(pilot.listener().actor());
            if (body.outcome() == ALIVE) return;
            check(body.outcome() == EXTRACTED && run.scene().elapsedMs() - body.enteredMs() == 10_000
                    && body.recorded(), "bad hold interval");
            check(lease.finish() && !FieldPilot.drives(client.player)
                    && !pilot.offer(pilot.listener(), ticks + 1, GO, -90, 0), "pilot leaked");
            var home = (Preparation) await(store.view(pilot.session));
            if (n == 1) check(home.equipment().entries().isEmpty(), "old pack restored");
            else {
                intact(home.equipment());
                check(home.stash().entries().size() == 6 && home.equipment().entries().size() == 2, "full stash changed");
            }
            BoundaryPlayers.home(client.player, n, false);
            receiver.close();
            client.close();
            ended = true;
            LogUtils.getLogger().info("C8 return {} start={} end={} x={}", n, body.enteredMs(), run.scene().elapsedMs(), x());
        }
    }

    private void start() {
        west.endInspection();
        east.endInspection();
        CampaignClock.bind(store, CampaignClock.START);
        west.initialize();
        east.initialize();
        var teams = new TrialTeams(store);
        var people = new CampaignTeams(store);
        var pair = people.pair(1, 1);
        var reference = people.pair(3, 1);
        left = teams.enter(pair, west);
        right = teams.enter(reference, east);
        left = await(fields.move(pair.leader(), left.stamp(), START));
        left = await(fields.move(pair.partner(), left.stamp(), new Point(.5, 64, 7.5)));
        right = await(fields.move(reference.leader(), right.stamp(), START));
        west.project(left);
        east.project(right);
        local = new FieldFootsteps(left.key());
        remote = new FieldFootsteps(right.key());
        a = new Seat(1, pair.leader(), west, left);
        b = new Seat(2, pair.partner(), west, left);
        c = new Seat(3, reference.leader(), east, right);
        check(!a.pilot.offer(c.pilot.listener(), 1, GO, -90, 0), "input crossed sites");
        intact(a.kit());
        stage = Stage.CLOSED;
    }

    private FieldRun drive(TrialGround site, FieldRun run, FieldFootsteps audio, Seat... seats) {
        var measured = new LinkedHashMap<Session, Point>();
        var sources = new LinkedHashMap<Listener, FieldFootsteps.Feet>();
        for (var seat : seats) {
            if (seat.ended) continue;
            var pilot = seat.pilot;
            var p = pilot.measure(run);
            measured.put(pilot.session, p);
            sources.put(pilot.listener(), pilot.feet);
            check(!pilot.frame.inWall() && Math.abs(p.z() - START.z()) < .01, "wall or drift " + p);
            seat.passedSlab |= p.y() == 64.5;
        }
        var next = site.drive(run, measured);
        check(next.scene().elapsedMs() == ticks * 50L, "multiple clocks");
        var listeners = await(fields.listeners(run.key()));
        var deliveries = audio.route(next, listeners, sources);
        for (var step : deliveries) {
            var seat = Arrays.stream(seats).filter(s -> step.recipient().equals(s.pilot.listener())).findFirst().orElseThrow();
            seat.listen(step, next);
            for (var outsider : List.of(a, b, c)) {
                if (outsider != seat) check(!outsider.receiver.receive(step, next.scene().elapsedMs()), "step leakage");
            }
        }
        check(audio.route(next, listeners, sources).isEmpty(), "double contact");
        return next;
    }

    private void mark(Stage next) {
        LogUtils.getLogger().info("C8 {} -> {} t={} x={}/{} grams={}/{} own={}/{} peer={}/{} surfaces={}",
                stage, next, ticks, a.x(), b.x(), a.pilot.frame.carry().grams(), b.pilot.frame.carry().grams(),
                a.self, b.self, a.other, b.other, heard);
        stage = next;
        age = 0;
    }

    private void search() {
        xA = a.x();
        xB = b.x();
        check(a.pilot.frame.carry().grams() == 930 && b.pilot.frame.carry().grams() == 0, "stash counted");
        var stock = a.kit();
        var loot = store.loot();
        var request = new Loot.Move(id(950), left.key(), Loot.Direction.DROP, BAG,
                find(stock, BAG).item().version(), stock.version(), 0);
        await(loot.move(a.pilot.session, a.pilot.listener().actor(), request));
        var ground = await(loot.nearby(b.pilot.session, left.key()));
        check(ground.revealed().isEmpty() && ground.drops().size() == 1, "not a closed pack");
        target = new Loot.Target(ground.key(), ground.ground(), ground.version(), BAG,
                ground.drops().getFirst().entry().item().version());
        await(loot.begin(b.pilot.session, b.pilot.listener().actor(), target)).orElseThrow();
        mark(Stage.SEARCH);
    }

    private void take() {
        var loot = store.loot();
        var found = await(loot.nearby(b.pilot.session, left.key())).revealed();
        check(found.size() == 1 && found.getFirst().item().id().equals(CELL), "search failed");
        await(loot.move(b.pilot.session, b.pilot.listener().actor(),
                new Loot.Move(id(951), left.key(), Loot.Direction.TAKE, BAG, target.version(), b.kit().version(), target.rootVersion())));
        intact(b.kit());
        check(a.kit().entries().isEmpty(), "pack not transferred");
        mark(Stage.LOW);
    }

    private MotionInput cross(Seat s, double end) {
        if (s.ended || s.x() >= end) return STOP;
        if (s.x() >= 7.5 && s.x() < 8 && !s.blocked) return CROUCH;
        if (s.x() >= 9.4 && s.low() && s.pilot.frame.body().targetHeight() == 0) return CROUCH;
        return GO;
    }

    private void sample() {
        c.input(age <= 24 && stage == Stage.CLOSED ? GO : STOP);
        switch (stage) {
            case CLOSED -> {
                a.input(GO);
                b.input(STOP);
            }
            case OPEN -> {
                a.input(a.x() < 5.62 ? GO : STOP);
                b.input(a.x() > 4.4 && b.x() < 4.57 ? GO : STOP);
            }
            case SEARCH -> {
                a.input(age == 2 ? LEAN : age < 30 ? IDLE : STOP);
                b.input(STOP);
            }
            case LOW -> {
                a.input(age == 1 ? CROUCH : IDLE);
                b.input(age == 1 ? CROUCH : IDLE);
            }
            case CROSS, EXIT -> {
                a.input(cross(a, 13.55));
                b.input(a.x() >= 10.85 ? cross(b, 12.3) : STOP);
            }
        }
        left = drive(west, left, local, a, b);
        right = drive(east, right, remote, c);
        check(!right.scene().open() && c.x() < 3.01 && c.other == 0, "eastern door or audio changed");
    }

    boolean test(String name) {
        if (stage == null) {
            if (!west.loaded() || !east.loaded()) return false;
            start();
        }
        ticks++;
        age++;
        sample();
        if (age % 60 == 0) markProgress();
        switch (stage) {
            case CLOSED -> {
                if (age < 24) break;
                markProgress();
                check(a.x() > 2.65 && a.x() < 3 && a.pilot.frame.horizontalSpeed() < .001
                        && b.x() == .5 && c.self > 0 && b.other > 0, "door or initial audio " + a.x() + "/" + c.self + "/" + b.other);
                left = await(fields.environment(left.stamp(), Weather.RAIN, true, false, false));
                west.project(left);
                east.verify(right);
                mark(Stage.OPEN);
            }
            case OPEN -> {
                if (a.x() >= 5.62 && b.x() >= 4.57) search();
            }
            case SEARCH -> {
                check(a.x() == xA && b.x() == xB && a.pilot.frame.carry().grams() == 0
                        && b.pilot.frame.carry().grams() == 0, "pack stop or ground weight");
                if (age == 19) check(Math.abs(a.pilot.frame.body().lean()) > .1
                        && b.pilot.frame.body().lean() == 0, "lean crossed seats");
                if (age == 20) b.resubscribe();
                if (age == 90) take();
            }
            case LOW -> {
                check(a.pilot.frame.carry().grams() == 0 && b.pilot.frame.carry().grams() == 930, "transfer weight");
                if (a.low() && b.low()) mark(Stage.CROSS);
            }
            case CROSS -> {
                for (var seat : List.of(a, b)) {
                    if (seat.pilot.frame.body().obstructed() && seat.x() > 7.45 && seat.x() < 9
                            && seat.pilot.frame.collider() <= 1.5) seat.blocked = true;
                }
                if (b.x() >= 12.3) {
                    check(a.blocked && b.blocked && a.passedSlab && b.passedSlab && a.x() > 13.5
                            && a.pilot.frame.body().height() == 1 && b.pilot.frame.body().height() == 1,
                            "roof, standing or slab");
                    mark(Stage.EXIT);
                }
            }
            case EXIT -> {
                a.returned(left);
                b.returned(left);
                if (a.ended && b.ended) {
                    finish();
                    return true;
                }
            }
        }
        return false;
    }

    private void markProgress() {
        LogUtils.getLogger().info("C8 {} {} x={}/{} y={}/{} pose={}/{} blocked={}/{}",
                stage, ticks, a.x(), b.x(), a.pilot.frame.feet().y, b.pilot.frame.feet().y,
                a.pilot.frame.body().height(), b.pilot.frame.body().height(), a.blocked, b.blocked);
    }

    private void finish() {
        check(heard.containsAll(Set.of(Surface.CONCRETE, Surface.WOOD)) && a.self > 0 && b.self > 0
                && a.self == b.other && a.other == b.self && b.last > 0, "incomplete contacts");
        check(await(fields.listeners(left.key())).isEmpty(), "listener leaked");
        west.verify(left);
        east.verify(right);
        c.receiver.close();
        c.client.close();
        check(!FieldPilot.drives(c.client.player), "disconnected pilot");
        for (var site : List.of(west, east)) {
            var run = site.read();
            var sealed = await(fields.advance(run.stamp(), FieldTemplate.DEPOT.durationMs()));
            check(site.reset(await(fields.beginCleanup(sealed.stamp()))).phase() == FieldRun.Phase.RETIRED
                    && site.clean() && await(fields.listeners(run.key())).isEmpty(), "dirty site");
        }
        LogUtils.getLogger().info("C8 steps own={}/{} peer={}/{} east={}/{} surfaces={}",
                a.self, b.self, a.other, b.other, c.self, c.other, heard);
    }
}
