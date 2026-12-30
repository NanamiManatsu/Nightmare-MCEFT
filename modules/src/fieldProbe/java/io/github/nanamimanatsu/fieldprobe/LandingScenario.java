package io.github.nanamimanatsu.fieldprobe;


import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.motion.MotionInput;
import io.github.nanamimanatsu.mceft.motion.Traversal;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.CampaignClock;
import io.github.nanamimanatsu.mceft.storage.FieldRun;
import io.github.nanamimanatsu.mceft.storage.FieldRun.Point;
import io.github.nanamimanatsu.mceft.storage.FieldStore;
import io.github.nanamimanatsu.mceft.storage.FieldTemplate;
import net.minecraft.server.MinecraftServer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;
import static io.github.nanamimanatsu.mceft.motion.MotionInput.*;

/** Characterize contact using two live pilots and a third in a separate field. Starting marks
 * and fresh controllers are set between passes, never during a jump or climb. */
final class LandingScenario {
    private enum Pass {
        LEDGE, SPRINT, HOLD, RUN, RUN_REVERSE, WALL, CLIMB, REVERSE, ADJACENT,
        LATE, LATE_REVERSE, CUT, OCCUPIED, DISCONNECTED, VACATED;

        boolean barrel() { return this == LEDGE || this == SPRINT || this == HOLD; }
        boolean jump() { return this == RUN || this == RUN_REVERSE || this == WALL; }
        boolean late() { return this == LATE || this == LATE_REVERSE || this == CUT; }
        boolean reverse() { return this == REVERSE || this == RUN_REVERSE || this == LATE_REVERSE; }
    }
    private static final int TICKS = 30;
    private static final MotionInput OBLIQUE = new MotionInput(1, 1, false, List.of());
    private static final MotionInput GO = new MotionInput(1, 0, false, List.of());
    private final AdmissionStore store;
    private final FieldStore fields;
    private final TrialGround west, east;
    private final BoundaryPlayers host;
    private FieldRun duel, single;
    private Seat a, b, twin;
    private int tick, overlaps, first, last;
    private Pass pass;
    private final Point[][] points = new Point[TICKS][];

    LandingScenario(MinecraftServer server, AdmissionStore store, TrialGround west, TrialGround east) {
        this.store = store;
        fields = store.fields();
        host = new BoundaryPlayers(server);
        this.west = west;
        this.east = east;
    }

    private final class Seat {
        ProbePlayer client;
        Session session;
        final TrialGround site;
        final UUID actor;
        FieldPilot pilot;
        double staminaChange, top, launchX, landingX;
        int touched;

        Seat(int n, Session session, TrialGround site, FieldRun run) {
            client = host.login(n);
            host.seed(client.player, n);
            this.session = session;
            this.site = site;
            PlayerBoundary.enter(client.player, store, session, site, run.key());
            pilot = new FieldPilot(store, client.player, session, run, site);
            actor = pilot.listener().actor();
        }

        void reset(FieldRun run) {
            launchX = landingX = 0;
            top = 64;
            touched = 0;
            var previous = pilot.listener();
            FieldPilot.detach(client.player);
            pilot = new FieldPilot(store, client.player, session, run, site);
            check(actor.equals(pilot.listener().actor()) && !pilot.offer(previous, 1, GO, 0, 0),
                    "input from previous pass");
        }

        void measure(FieldRun run, int age, Map<Session, Point> points) {
            // The body trails a stationary turn by up to 45 degrees. Face the slab before running.
            float yaw = this != b ? -90 : switch (age) {
                case 1 -> 0;
                case 3 -> 135;
                default -> 90;
            };
            if (pass == Pass.WALL || pass.barrel()) yaw = -90;
            if (this == b && pass.late()) yaw = age == 1 ? 135 : 180;
            var input = pass.barrel() ? ledgeInput(age) : controls(age, this == b);
            if (pass == Pass.WALL && this == a && (age == 5 || age == 6)) input = OBLIQUE;
            check(pilot.offer(pilot.listener(), tick, input, yaw, 0)
                    && !pilot.offer(pilot.listener(), tick, input, yaw, 0), "input replay");
            var before = pilot.frame;
            points.put(session, pilot.measure(run));
            if (age == 7 || pass.barrel() && age > 7 && before.traversal().jumps() < pilot.frame.traversal().jumps())
                staminaChange = before.body().stamina() - pilot.frame.body().stamina();
            if (pass.jump()) {
                var state = pilot.frame.traversal();
                int landing = pass == Pass.WALL && this == twin ? 11 : 20;
                check(state.jumps() == (age < 7 ? 0 : 1) && state.landings() == (age < landing ? 0 : 1),
                        "wrong jump or landing tick " + pass + " age=" + age + " feet=" + pilot.frame.feet());
            }
            check(!pilot.frame.inWall(), "terrain collision " + pass + " age=" + age + " " + pilot.frame.feet());
            if (pass.barrel() && this != b) {
                var f = pilot.frame;
                if (pass == Pass.HOLD) {
                    check(f.traversal().climbs() == (age < 11 ? 0 : 1) && f.traversal().jumps() == 0,
                            "held input took the wrong action at " + age);
                }
                top = Math.max(top, f.feet().y);
                if (age == 6) launchX = f.feet().x;
                if (touched == 0 && f.traversal().landings() > 0) {
                    touched = age;
                    landingX = f.feet().x;
                    check(f.ground() && Math.abs(f.feet().y - (pass == Pass.SPRINT ? 64 : 65)) < 1e-5,
                            "wrong first support " + pass + " " + f.feet());
                }
                if (pass == Pass.SPRINT && age >= 6 && age <= 18)
                    check(f.body().sprint() && (age != 6 || Math.abs(f.horizontalSpeed() - 7.2) < .01),
                            "sprint interrupted at " + age + " speed=" + f.horizontalSpeed());
            }
        }

        // A real one-block barrel, no terrain assistance. Release the running input while
        // airborne so the first landing remains observable on the narrow top.
        private MotionInput ledgeInput(int age) {
            if (this == b || touched > 0 || age < 3) return IDLE;
            if (pass == Pass.HOLD) {
                if (age == 7 || age == 13)
                    return new MotionInput(1, 0, 0, false, List.of(),
                            List.of(age == 7 ? new Space(1, Phase.DOWN, 0) : new Space(1, Phase.UP, 300)));
                return age < 13 ? GO : IDLE;
            }
            if (age == 3 && pass == Pass.SPRINT) return new MotionInput(1, 0, false, List.of(Action.SPRINT));
            boolean against = pass == Pass.LEDGE && this == twin;
            if (age == 7 || against && age == 9) {
                var press = new Space(1, Phase.DOWN, 0);
                var release = new Space(1, Phase.UP, 100);
                return new MotionInput(1, 0, 0, false, List.of(),
                        against ? List.of(age == 7 ? press : release) : List.of(press, release));
            }
            return pass == Pass.LEDGE && this == a && age > 7 ? IDLE : GO;
        }

        void resumeFirstPlayer() {
            var old = pilot.listener();
            client = host.login(1);
            BoundaryPlayers.home(client.player, 1, false);
            session = new CampaignTeams(store).login(1);
            PlayerBoundary.enter(client.player, store, session, site, duel.key());
            pilot = new FieldPilot(store, client.player, session, duel, site);
            check(actor.equals(pilot.listener().actor()) && !pilot.offer(old, tick, GO, 0, 0)
                    && !site.resting.containsKey(actor) && site.level.getEntity(actor) == null, "duplicate pilot");
        }

        void disconnect() {
            var before = pilot.listener();
            client.close();
            check(!pilot.offer(before, tick + 1, GO, 0, 0) && site.resting.containsKey(actor)
                    && !await(fields.accepts(site.read().stamp(), before)), "stale pilot");
        }
    }

    private void start() {
        west.endInspection();
        east.endInspection();
        CampaignClock.bind(store, CampaignClock.START);
        west.initialize();
        east.initialize();
        var people = new CampaignTeams(store);
        var pairs = new TrialTeams(store);
        var team = people.pair(1, 1);
        var other = people.pair(3, 1);
        duel = pairs.enter(team, west);
        single = pairs.enter(other, east);
        west.project(duel);
        east.project(single);
        a = new Seat(1, team.leader(), west, duel);
        b = new Seat(2, team.partner(), west, duel);
        twin = new Seat(3, other.leader(), east, single);
    }

    private void lineUp() {
        var left = switch (pass) {
            case SPRINT -> new Point(4.45, 64, 5.5);
            case LEDGE, HOLD -> new Point(5.05, 64, 5.5);
            case WALL -> new Point(1.35, 64, 5.15);
            case RUN, RUN_REVERSE -> new Point(4.45, 64, 9.5);
            default -> new Point(9.4, 64, pass == Pass.ADJACENT || pass.late() ? 7.16 : 7.5);
        };
        var right = switch (pass) {
            // Keep both landing marks together after shortening the arc.
            case RUN, RUN_REVERSE -> new Point(10.38, 64, 9.5);
            case WALL -> new Point(1.35, 64, 9.5);
            case LATE, LATE_REVERSE, CUT -> new Point(10.36, 64.5, 7.84);
            case OCCUPIED, DISCONNECTED, VACATED -> new Point(10.36, 64.5, 7.5);
            default -> new Point(11.6, 64, pass == Pass.ADJACENT ? 7.84 : 7.5);
        };
        duel = await(fields.move(a.session, duel.stamp(), left));
        if (pass != Pass.VACATED) duel = await(fields.move(b.session, duel.stamp(), right));
        // In the second field the same wall has an open door with a two-block lintel.
        if (pass == Pass.WALL)
            single = await(fields.environment(single.stamp(), single.scene().weather(), true, false, false));
        var origin = switch (pass) {
            case SPRINT -> new Point(5.25, 64, 5.5);
            case LEDGE, HOLD -> new Point(6.699999, 64, 5.5);
            case WALL -> new Point(2.64, 64, 7.5);
            default -> left;
        };
        single = await(fields.move(twin.session, single.stamp(), origin));
        west.project(duel);
        east.project(single);
        a.reset(duel);
        if (pass != Pass.VACATED) b.reset(duel);
        twin.reset(single);
        check(!a.pilot.offer(twin.pilot.listener(), tick, GO, 0, 0), "cross-field input");
        overlaps = first = last = 0;
    }

    private MotionInput controls(int age, boolean right) {
        if (right && (pass == Pass.OCCUPIED || pass == Pass.DISCONNECTED)) return IDLE;
        if (right && pass.late()) return age == 9 ? GO : IDLE;
        if (pass.jump() && (age == 5 || age == 6)) return GO;
        if (!pass.jump() && age == 8) {
            // Cancel the outstanding press without releasing into a fallback jump.
            return new MotionInput(0, 0, 0, false, List.of(), List.of(new Space(1, Phase.CANCEL, 0)));
        }
        if (age != 7) return IDLE;
        var down = new Space(1, Phase.DOWN, 0);
        return new MotionInput(pass.jump() ? 0 : 1, 0, 0, false, List.of(),
                pass.jump() ? List.of(down, new Space(1, Phase.UP, 5)) : List.of(down));
    }

    private void step(int age) {
        if (pass == Pass.DISCONNECTED && age == 5) b.disconnect();
        if (pass == Pass.CUT && age == 8) a.disconnect();
        if (pass == Pass.CUT && age == 18) a.resumeFirstPlayer();
        boolean away = pass == Pass.CUT && age >= 8 && age < 18;
        var live = new LinkedHashMap<Session, Point>();
        boolean online = pass != Pass.VACATED && (pass != Pass.DISCONNECTED || age < 5);
        if (pass.reverse()) b.measure(duel, age, live);
        if (!away) a.measure(duel, age, live);
        if (online && !pass.reverse()) b.measure(duel, age, live);
        duel = west.drive(duel, live);
        var isolated = new LinkedHashMap<Session, Point>();
        twin.measure(single, age, isolated);
        single = east.drive(single, isolated);
        check(duel.scene().elapsedMs() == tick * 50L && single.scene().elapsedMs() == tick * 50L, "clock drift");
        if (pass == Pass.WALL) checkWall(age);
        if (pass == Pass.VACATED) return;
        var pair = new Point[]{duel.scene().body(a.actor).position(), duel.scene().body(b.actor).position()};
        if (pass.reverse()) check(java.util.Arrays.equals(points[age - 1], pair), "order-dependent motion at " + age);
        else points[age - 1] = pair;
        var left = away ? west.actor(a.actor).getBoundingBox() : a.client.player.getBoundingBox();
        var right = online ? b.client.player.getBoundingBox() : west.actor(b.actor).getBoundingBox();
        if (right.intersects(left)) {
            if (overlaps++ == 0) first = age;
            last = age;
        }
    }

    private void checkWall(int age) {
        var glance = a.pilot.frame;
        var straight = b.pilot.frame;
        var lintel = twin.pilot.frame;
        if (age >= 7 && age <= 10) {
            check(lintel.feet().y > 64 && lintel.feet().y <= 64.20001 && lintel.horizontalSpeed() > 3,
                    "lost motion at lintel " + age + " feet=" + lintel.feet() + " speed=" + lintel.horizontalSpeed());
        }
        if (age >= 15 && age < 20) {
            check(Math.abs(glance.feet().x - 2.7) < 1e-5 && Math.abs(straight.feet().x - 2.7) < 1e-5
                    && straight.horizontalSpeed() < .001 && glance.horizontalSpeed() > 2.3
                    && glance.horizontalSpeed() < 2.8 && glance.feet().y > 64,
                    "wrong wall slide " + age + " feet=" + glance.feet() + " speed=" + glance.horizontalSpeed()
                            + " head-on=" + straight.feet());
        }
    }

    private void verify() {
        var f = a.pilot.frame;
        var t = f.traversal();
        var other = b.pilot.frame;
        var baseline = twin.pilot.frame;
        check(f.ground() && baseline.ground() && t.phase() == Traversal.Phase.FREE, "failed to settle");
        if (pass.barrel()) {
            for (var mover : List.of(a, twin)) {
                var end = mover.pilot.frame;
                var state = end.traversal();
                LogUtils.getLogger().info("C25 block {} from={} peak={} firstGround={} landed={} end={}",
                        pass, mover.launchX, mover.top, mover.touched, mover.landingX, end.feet());
                if (pass == Pass.HOLD) {
                    check(state.climbs() == 1 && state.jumps() == 0 && state.interrupted() == 0
                            && end.ground() && Math.abs(end.feet().y - 65) < 1e-5
                            && end.feet().x >= 7 && end.feet().x < 8, "held climb lost support");
                    continue;
                }
                double height = pass == Pass.SPRINT ? 1.180 : mover == a ? 1.229 : 1.091;
                check(Math.abs(mover.top - 64 - height) < .001, "wrong peak " + mover.top);
                check(Math.abs(mover.staminaChange - end.carry().jumpCost(false)) < 1e-6, "wrong jump charge");
                check(state.interrupted() == 0 && end.ground() && state.jumps() == 1
                        && state.landings() == 1 && state.vaults() == 0 && state.climbs() == 0 && state.hands() == 80,
                        "one-block jump failed " + state);
                if (pass == Pass.SPRINT) {
                    check(mover.touched == 18 && mover.landingX > 8.3 && mover.landingX - mover.launchX < 4.98,
                            "did not clear the barrel in a single sprint jump");
                } else {
                    check(mover.touched == (mover == a ? 16 : 20) && Math.abs(end.feet().y - 65) < 1e-5
                            && end.feet().x >= 7 && end.feet().x < 8,
                            "did not settle on the barrel");
                }
            }
            return;
        }
        if (pass.jump()) {
            // Record the overlap for the pending ordinary-jump rule, do not require it for a pass.
            for (var seat : List.of(a, b, twin)) {
                var mover = seat.pilot.frame;
                var s = mover.traversal();
                check(Math.abs(seat.staminaChange - mover.carry().jumpCost(false)) < 1e-6, "incorrect take-off cost");
                check(s.jumps() == 1 && s.landings() == 1 && s.climbs() == 0 && mover.ground()
                        && s.interrupted() == 0 && Math.abs(mover.feet().y - 64) < 1e-5, "jump replay");
            }
            return;
        }
        check(overlaps == 0 && t.jumps() == 0 && t.landings() == 0 && t.vaults() == 0 && a.staminaChange <= 0,
                "occupied climb, charged fallback or extra jump in " + pass);
        check(baseline.traversal().climbs() == 1 && baseline.traversal().interrupted() == 0
                && Math.abs(baseline.feet().x - 10.36) < 1e-5 && Math.abs(baseline.feet().y - 64.5) < 1e-5,
                "other room blocked");
        switch (pass) {
            case ADJACENT, VACATED -> {
                check(t.climbs() == 1 && t.interrupted() == 0 && f.feet().equals(baseline.feet()), "clear route denied");
                if (pass == Pass.ADJACENT) check(other.traversal().climbs() == 1 && other.traversal().interrupted() == 0
                        && other.ground() && Math.abs(other.feet().y - 64.5) < 1e-5, "adjacent route denied");
            }
            case OCCUPIED, DISCONNECTED -> check(t.climbs() == 0 && t.interrupted() == 0
                    && f.feet().y == 64 && f.feet().x < 9.7, "climbed onto stationary body");
            case LATE, LATE_REVERSE, CUT -> check(t.climbs() == 1 && t.interrupted() == 1
                    && t.reject() == Traversal.Reject.OBSTRUCTED && f.feet().y == 64
                    && f.feet().x < 9.7, "did not fall from blocked climb");
            case CLIMB, REVERSE -> {
                for (var mover : List.of(f, other)) {
                    var s = mover.traversal();
                    check(s.climbs() == 1 && s.interrupted() == 1 && s.reject() == Traversal.Reject.OBSTRUCTED
                            && mover.ground() && Math.abs(mover.feet().y - 64.5) < 1e-5, "ordering favored one actor");
                }
            }
        }
    }

    private void report() {
        var f = a.pilot.frame;
        var t = f.traversal();
        LogUtils.getLogger().info("C25 {} overlap={} first={} last={} final={} control={} jumps={} climbs={} landings={} staminaDelta={} interrupted={}",
                pass, overlaps, first, last, f.feet(), twin.pilot.frame.feet(), t.jumps(), t.climbs(),
                t.landings(), a.staminaChange, t.interrupted());
        verify();
        if (pass == Pass.DISCONNECTED) {
            var at = duel.scene().body(b.actor).position();
            duel = await(fields.sample(duel.stamp(), b.actor, at, 20));
            west.project(duel);
            check(duel.scene().body(b.actor).recorded() && !west.resting.containsKey(b.actor)
                    && west.level.getEntity(b.actor) == null, "dead proxy still present");
        }
    }

    private void finish() {
        a.disconnect();
        twin.disconnect();
        for (var site : List.of(west, east)) {
            var sealed = await(fields.advance(site.read().stamp(), FieldTemplate.DEPOT.durationMs()));
            check(site.reset(await(fields.beginCleanup(sealed.stamp()))).phase() == FieldRun.Phase.RETIRED
                    && site.clean() && site.resting.isEmpty(), "dirty site");
        }
    }

    boolean test(String name) {
        if (a == null) {
            if (!west.loaded() || !east.loaded()) return false;
            start();
        }
        int limit = TICKS * Pass.values().length;
        if (++tick > limit) return tick >= limit + 40 && !west.loaded() && !east.loaded();
        int age = (tick - 1) % TICKS + 1;
        if (age == 1) {
            pass = Pass.values()[(tick - 1) / TICKS];
            lineUp();
        }
        step(age);
        if (age == TICKS) report();
        if (tick == limit) finish();
        return false;
    }
}
