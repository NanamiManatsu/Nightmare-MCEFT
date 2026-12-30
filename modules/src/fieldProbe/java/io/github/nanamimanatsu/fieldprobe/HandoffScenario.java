package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.motion.MotionInput;
import io.github.nanamimanatsu.mceft.motion.Traversal;
import io.github.nanamimanatsu.mceft.storage.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun.Point;
import io.github.nanamimanatsu.mceft.storage.FieldStore.Listener;
import net.minecraft.server.MinecraftServer;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;
import static io.github.nanamimanatsu.mceft.motion.MotionInput.*;

/** Real dedicated server, in-memory connections. Same terrain and input in the uninterrupted field. */
final class HandoffScenario {
    private static final Point START = new Point(1.12, 64, 7.5);
    private final AdmissionStore store;
    private final FieldStore fields;
    private final TrialGround west, east;
    private final BoundaryPlayers host;
    private final CampaignTeams people;
    private Seat cut, control;
    private int tick;

    HandoffScenario(MinecraftServer server, AdmissionStore store, TrialGround west, TrialGround east) {
        this.store = store;
        this.west = west;
        this.east = east;
        fields = store.fields();
        people = new CampaignTeams(store);
        host = new BoundaryPlayers(server);
    }

    private final class Seat {
        final int n;
        final TrialGround site;
        final UUID actor;
        FieldRun run;
        ProbePlayer client;
        FieldPilot pilot;
        Listener old;

        Seat(int n, TrialGround site) {
            this.n = n;
            this.site = site;
            var pair = people.pair(n - 1, 1);
            run = new TrialTeams(store).enter(pair, site);
            run = await(fields.move(pair.partner(), run.stamp(), START));
            site.project(run);
            join(pair.partner());
            actor = pilot.listener().actor();
        }

        void join(Session session) {
            client = host.login(n);
            int pad = n / 2; // Accounts 2 and 4 use the two existing safe return points.
            if (old == null) host.seed(client.player, pad, TrialTeams.id(n));
            else BoundaryPlayers.checkHome(client.player, pad, false, pad - 1.5, TrialTeams.id(n));
            PlayerBoundary.enter(client.player, store, session, site, run.key());
            pilot = new FieldPilot(store, client.player, session, run, site);
            if (old != null) {
                check(old.actor().equals(pilot.listener().actor()) && !await(fields.accepts(run.stamp(), old))
                        && !pilot.offer(old, tick + 1, tap(900), -90, 0)
                        && !site.resting.containsKey(actor) && site.level.getEntity(actor) == null, "old controller accepted");
            }
        }

        Point point() { return run.scene().body(actor).position(); }

        void disconnect() {
            old = pilot.listener();
            client.close();
            check(!FieldPilot.drives(client.player) && !pilot.offer(old, tick + 1, tap(901), -90, 0)
                    && !await(fields.accepts(run.stamp(), old)) && site.resting.containsKey(actor), "stale authority");
            client = null;
            pilot = null;
            LogUtils.getLogger().info("C23 cut at tick={} pos={}", tick, point());
        }

        void advance(MotionInput input) {
            if (pilot == null) {
                run = site.drive(run, Map.of());
            } else {
                check(pilot.offer(pilot.listener(), tick, input, -90, 0), "dropped live input");
                var p = pilot.measure(run);
                run = site.drive(run, Map.of(pilot.session, p));
                check(!pilot.frame.inWall(), "overlapping a wall");
            }
            check(run.scene().elapsedMs() == tick * 50L, "drift in field time");
        }
    }

    private static MotionInput tap(long id) {
        return new MotionInput(0, 0, 0, false, List.of(),
                List.of(new Space(id, Phase.DOWN, 0), new Space(id, Phase.UP, 5)));
    }

    private void start() {
        west.endInspection();
        east.endInspection();
        CampaignClock.bind(store, CampaignClock.START);
        west.initialize();
        east.initialize();
        cut = new Seat(2, west);
        control = new Seat(4, east);
    }

    private MotionInput input() {
        // The uninterrupted twin loses voluntary control over exactly the same intervals.
        if (cut.pilot == null) return STOP;
        return switch (tick) {
            case 2 -> tap(1);
            case 32 -> tap(2);
            case 44 -> tap(3);
            case 75, 76, 77, 78 -> new MotionInput(1, 0, false, List.of());
            case 79 -> tap(4);
            case 123 -> tap(5);
            default -> IDLE;
        };
    }

    // Start a passive drop at rest in both fields. No jump input, launch state or terrain edit.
    private void drop() {
        for (var seat : List.of(cut, control)) {
            var player = seat.client.player;
            check(seat.pilot.frame.ground() && seat.point().y() == 64, "drop must start on flat ground");
            player.setPos(player.getX(), 65, player.getZ());
            player.setOnGround(false);
            player.setDeltaMovement(0, 0, 0);
        }
    }

    private void compare() {
        check(cut.point().equals(control.point()), "C23 motion mismatch tick=" + tick
                + " disconnected=" + cut.point() + " continuous=" + control.point());
        if (cut.pilot == null) {
            var proxy = west.actor(cut.actor);
            check(proxy.position().equals(control.pilot.frame.feet())
                    && Math.abs(proxy.getBoundingBox().getYsize() - control.pilot.frame.collider()) < 1e-6,
                    "wrong stand-in collision box");
            return;
        }
        var actual = cut.pilot.frame;
        var expected = control.pilot.frame;
        check(actual.tick() == expected.tick() && actual.carry().equals(expected.carry())
                && actual.traversal().equals(expected.traversal()) && actual.body().equals(expected.body())
                && actual.ground() == expected.ground(), "C23 state mismatch tick=" + tick + " actual="
                + actual.traversal() + " control=" + expected.traversal());
    }

    private void stopAt(Traversal.Phase phase, int slow) {
        var state = cut.pilot.frame.traversal();
        check(state.phase() == phase && state.slowTicks() == slow, "wrong moment to disconnect " + state);
        cut.disconnect();
    }

    private void death() {
        check(cut.point().y() > 64, "expected an airborne death");
        cut.run = await(fields.sample(cut.run.stamp(), cut.actor, cut.point(), 20));
        west.project(cut.run);
        var dead = cut.run.scene().body(cut.actor);
        var session = people.login(cut.n);
        check(dead.recorded() && dead.outcome() == FieldRun.Outcome.DEAD && !west.resting.containsKey(cut.actor)
                && west.level.getEntity(cut.actor) == null && await(fields.presence(session)).isEmpty()
                && await(fields.listeners(cut.run.key())).isEmpty(), "dead pilot regained control");
        var result = await(store.results().read(session, UUID.randomUUID(), cut.actor)).orElseThrow().result();
        check(result.equals(await(store.results().read(session, UUID.randomUUID(), cut.actor)).orElseThrow().result()),
                "duplicate death settlement");
        var next = west.drive(cut.run, Map.of());
        check(next.scene().body(cut.actor).equals(dead), "body moved after death");
    }

    private void finish() {
        control.disconnect();
        for (var site : List.of(west, east)) {
            var sealed = await(fields.advance(site.read().stamp(), FieldTemplate.DEPOT.durationMs()));
            check(site.reset(await(fields.beginCleanup(sealed.stamp()))).phase() == FieldRun.Phase.RETIRED
                    && site.clean() && site.resting.isEmpty(), "dirty site");
        }
    }

    boolean test(String name) {
        if (cut == null) {
            if (!west.loaded() || !east.loaded()) return false;
            start();
        }
        tick++;
        // Entity unload alone can precede the last chunk save. Drain both disposable dimensions
        // in the normal server loop before its shutdown path starts processing unload callbacks.
        if (tick > 133) return tick >= 173 && !west.loaded() && !east.loaded()
                && !west.level.getChunkSource().chunkMap.hasWork() && !east.level.getChunkSource().chunkMap.hasWork();
        if (tick == 108) drop();
        var input = input();
        cut.advance(input);
        control.advance(input);
        compare();
        if (tick >= 108 && tick <= 115) {
            double time = (tick - 107) * .06;
            double y = Math.max(64, 65 - .5 * 9.81 * time * time);
            var f = control.pilot.frame;
            check(Math.abs(cut.point().y() - y) < 1e-7 && f.ground() == (tick == 115)
                    && f.traversal().landings() == 3 && f.traversal().jumps() == 3,
                    "C23 passive drop tick=" + tick + " actual=" + cut.point().y() + " expected=" + y);
        }
        switch (tick) {
            case 10, 81, 131 -> stopAt(Traversal.Phase.JUMP, 0);
            case 14, 39, 62, 106, 112 -> cut.join(people.login(cut.n));
            case 34 -> stopAt(Traversal.Phase.WINDUP, 0);
            case 59 -> stopAt(Traversal.Phase.FREE, 8);
            case 110 -> stopAt(Traversal.Phase.FREE, 0);
            case 15, 40, 63, 107, 113 -> {
                var frame = cut.pilot.frame;
                var state = frame.traversal();
                check(frame.input().blocked() && switch (tick) {
                    case 15 -> !frame.ground() && state.jumps() == 1;
                    case 40 -> frame.ground() && state.jumps() == 1 && state.interrupted() == 1;
                    case 63 -> state.slowTicks() == 4 && state.landings() == 2;
                    case 113 -> !frame.ground() && state.phase() == Traversal.Phase.FREE;
                    default -> state.jumps() == 3 && state.landings() == 3
                            && frame.feet().x > 2.65 && frame.feet().x < 2.71;
                }, "C23 wrong resumed state " + state + " " + frame.feet());
                LogUtils.getLogger().info("C23 resumed tick={} pos={} stamina={} jumps={} landings={} slow={}",
                        tick, frame.feet(), frame.body().stamina(), state.jumps(), state.landings(), state.slowTicks());
            }
            case 133 -> {
                death();
                finish();
            }
        }
        return false;
    }
}
