package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.environment.MapCourse.Gate;
import io.github.nanamimanatsu.mceft.storage.Admission.Plan;
import io.github.nanamimanatsu.mceft.storage.Admission.Shift;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.UUID;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.reject;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Outcome.*;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Phase.*;
import static io.github.nanamimanatsu.mceft.storage.FieldTemplate.*;

/** Immutable server snapshot. A ticket, callback or input for a different batch must never touch the world. */
public record FieldRun(Stamp stamp, Plan plan, Phase phase, Scene scene, Maintenance.Clock clock) {
    public FieldRun(Stamp stamp, Plan plan, Phase phase, Scene scene) { this(stamp, plan, phase, scene, null); }
    public enum Phase { FREE, PREPARING, RUNNING, SEALED, CLEANING, ISOLATED, RETIRED }
    public enum Outcome { ALIVE, EXTRACTED, DEAD, MISSING, MAINTENANCE_EXIT, ABANDONED }
    public enum Weather { CLEAR, RAIN }
    public record Key(String dimension, long batch, UUID raid) {
        public Key {
            if (!SITES.contains(dimension) || batch < 0 || (batch == 0) != (raid == null)) {
                throw new IllegalArgumentException("Invalid field key");
            }
        }
    }
    public record Stamp(Key key, long sequence) {
        public Stamp {
            Objects.requireNonNull(key);
            if (sequence < 0) throw new IllegalArgumentException("Invalid field sequence");
        }
    }
    public record Point(double x, double y, double z) {
        public Point {
            if (!AREA.contains(x, y, z)) throw new IllegalArgumentException("Outside field");
        }
    }

    /** The same body is authoritative online and offline. Time is elapsed simulation time, in ms. */
    public record Body(UUID participation, Point position, int health, long enteredMs, Outcome outcome,
                       boolean recorded) {
        public Body {
            Objects.requireNonNull(participation);
            Objects.requireNonNull(position);
            Objects.requireNonNull(outcome);
            if (health < 0 || health > 20 || (health == 0) != (outcome == DEAD) || enteredMs < -1
                    || (recorded && outcome == ALIVE)) throw new IllegalArgumentException("Invalid field body");
        }

        private Body sample(Gate exit, long elapsed, Point at, int damage, boolean abandon, Outcome otherwise) {
            if (outcome != ALIVE) return this;
            var endpoint = ROUTE.gate(exit);
            boolean inside = endpoint.exit().contains(at.x, at.y, at.z);
            long start = inside ? (enteredMs < 0 ? elapsed : enteredMs) : -1;
            boolean completed = inside && elapsed - start >= endpoint.holdMs();
            // A host tick can cross the hold threshold. Impacts at a later instant cannot hit an earlier departure.
            if (completed && elapsed - start > endpoint.holdMs()) {
                return new Body(participation, at, health, start, EXTRACTED, false);
            }
            int hp = Math.max(0, health - damage);
            Outcome result = hp == 0 ? DEAD
                    : completed ? EXTRACTED : abandon ? ABANDONED : otherwise;
            return new Body(participation, at, hp, start, result, false);
        }

        private Body recordResult() {
            if (outcome == ALIVE) throw reject(FIELD_BUSY);
            return new Body(participation, position, health, enteredMs, outcome, true);
        }
    }

    /** A single generated crate and sentry for this depot revision. No redraw on reload. */
    public record Scene(long startUnixSeconds, long elapsedMs, Weather weather, boolean open, boolean broken, boolean taken,
                        UUID loot, UUID sentry, List<Body> bodies) {
        public Scene {
            Objects.requireNonNull(weather);
            Objects.requireNonNull(loot);
            Objects.requireNonNull(sentry);
            bodies = List.copyOf(bodies);
            if (startUnixSeconds <= 0 || elapsedMs < 0 || bodies.size() < 2 || bodies.size() > 3
                    || bodies.stream().map(Body::participation).distinct().count() != bodies.size()
                    || bodies.stream().anyMatch(b -> b.enteredMs > elapsedMs)) {
                throw new IllegalArgumentException("Invalid field scene");
            }
        }

        public Body body(UUID id) {
            return bodies.stream().filter(b -> b.participation.equals(id)).findFirst().orElseThrow(() -> reject(FORBIDDEN));
        }

        private Scene replace(Body changed) {
            return new Scene(startUnixSeconds, elapsedMs, weather, open, broken, taken, loot, sentry,
                    bodies.stream().map(b -> b.participation.equals(changed.participation) ? changed : b).toList());
        }
    }

    public FieldRun {
        Objects.requireNonNull(phase);
        if ((stamp.key.batch == 0) != (phase == FREE) || (plan == null) != (phase == FREE)
                || plan != null && !DEPOT.map().equals(plan.map())) throw new IllegalArgumentException("Bad field plan");
        long end = clock == null ? DEPOT.durationMs() : clock.deadlineMs();
        if (scene == null) {
            if (clock != null || phase == RUNNING || phase == SEALED) throw new IllegalArgumentException("Missing scene");
        } else if (phase == FREE || phase == PREPARING || scene.elapsedMs > end
                || (phase == RUNNING) != (scene.elapsedMs < end)
                || clock != null && clock.announcedMs() != null && clock.announcedMs() > scene.elapsedMs
                || scene.bodies.stream().anyMatch(b -> b.outcome == MAINTENANCE_EXIT
                        && (clock == null || clock.notice() == null || phase == RUNNING)
                        || b.outcome == ABANDONED && clock == null
                        || b.outcome == MISSING && (phase == RUNNING || clock != null && clock.notice() != null))
                || phase != RUNNING && scene.bodies.stream().anyMatch(b -> b.outcome == ALIVE)
                || phase != RUNNING && phase != SEALED && scene.bodies.stream().anyMatch(b -> !b.recorded)) {
            throw new IllegalArgumentException("Inconsistent field phase");
        }
    }

    public Key key() { return stamp.key; }
    public long deadlineMs() { return clock == null ? DEPOT.durationMs() : clock.deadlineMs(); }
    public long remainingMs() { return scene == null ? 0 : deadlineMs() - scene.elapsedMs(); }
    public boolean maintenance() { return clock != null && clock.notice() != null; }
    public boolean available() { return phase == FREE || phase == RETIRED; }
    static FieldRun vacant(String site) {
        return new FieldRun(new Stamp(new Key(site, 0, null), 0), null, FREE, null);
    }

    FieldRun reserve(Plan order) {
        if (!available()) throw reject(FIELD_BUSY);
        var next = new Key(key().dimension, Math.incrementExact(key().batch), UUID.randomUUID());
        return new FieldRun(new Stamp(next, 0), order, PREPARING, null);
    }

    void require(Phase expected) {
        if (phase != expected) throw reject(FIELD_BUSY);
    }

    private FieldRun next(Phase stage, Scene state) {
        return new FieldRun(new Stamp(key(), Math.incrementExact(stamp.sequence)), plan, stage, state, clock);
    }

    /** Two members of one team always start on the same side. */
    FieldRun start(UUID leader, UUID partner, Maintenance.Clock timer) {
        require(PREPARING);
        var side = plan.shift() == Shift.FIRST ? Gate.WEST : Gate.EAST;
        var spawn = ROUTE.gate(side).spawn();
        var x = spawn.x0() + 0.5;
        var team = List.of(new Body(leader, new Point(x, spawn.y0(), spawn.z0() + 0.5), 20, -1, ALIVE, false),
                new Body(partner, new Point(x, spawn.y0(), spawn.z1() - 0.5), 20, -1, ALIVE, false));
        long anchor = java.time.Instant.now().getEpochSecond();
        return new FieldRun(new Stamp(key(), Math.incrementExact(stamp.sequence)), plan, RUNNING,
                new Scene(anchor, 0, Weather.CLEAR, false, false, false, UUID.randomUUID(), UUID.randomUUID(), team), timer);
    }

    FieldRun announce(UUID notice) {
        require(RUNNING);
        return new FieldRun(new Stamp(key(), Math.incrementExact(stamp.sequence)), plan, phase, scene,
                clock.announce(notice, scene.elapsedMs));
    }

    FieldRun joinScav(UUID actor) {
        require(RUNNING);
        if (scene.bodies().size() != 2) throw reject(FIELD_BUSY);
        var spawn = ROUTE.gate(plan.shift() == Shift.FIRST ? Gate.WEST : Gate.EAST).spawn();
        var point = new Point(spawn.x0() + 0.5, spawn.y0(), (spawn.z0() + spawn.z1()) * 0.5);
        var body = new Body(actor, point, 20, -1, ALIVE, false);
        return next(RUNNING, new Scene(scene.startUnixSeconds, scene.elapsedMs, scene.weather, scene.open,
                scene.broken, scene.taken, scene.loot, scene.sentry,
                List.of(scene.bodies.getFirst(), scene.bodies.get(1), body)));
    }

    Gate exit() { return plan.shift() == Shift.FIRST ? Gate.EAST : Gate.WEST; }

    FieldRun advance(long elapsedMs) {
        return advance(elapsedMs, Map.of(), Set.of());
    }

    FieldRun advance(long elapsedMs, Map<UUID, Integer> impacts, Set<UUID> abandoning) {
        return advance(elapsedMs, impacts, abandoning, Map.of());
    }

    FieldRun drive(Map<UUID, Point> positions) {
        require(RUNNING);
        for (var actor : positions.keySet()) if (scene.body(actor).outcome != ALIVE) throw reject(FORBIDDEN);
        return advance(Math.min(deadlineMs(), scene.elapsedMs + 50), Map.of(), Set.of(), positions);
    }

    private FieldRun advance(long elapsedMs, Map<UUID, Integer> impacts, Set<UUID> abandoning,
                             Map<UUID, Point> positions) {
        require(RUNNING);
        if (elapsedMs < scene.elapsedMs) throw reject(STALE_FIELD);
        if (elapsedMs > deadlineMs() && (!impacts.isEmpty() || !abandoning.isEmpty())) throw reject(STALE_FIELD);
        for (var hit : impacts.entrySet()) {
            if (scene.body(hit.getKey()).outcome != ALIVE || hit.getValue() < 0) throw reject(FORBIDDEN);
        }
        for (var actor : abandoning) if (scene.body(actor).outcome != ALIVE) throw reject(FORBIDDEN);
        long now = Math.min(elapsedMs, deadlineMs());
        var fallback = now < deadlineMs() ? ALIVE : maintenance() ? MAINTENANCE_EXIT : MISSING;
        var bodies = scene.bodies.stream().map(b -> b.sample(exit(), now, positions.getOrDefault(b.participation, b.position),
                impacts.getOrDefault(b.participation, 0), abandoning.contains(b.participation), fallback)).toList();
        return next(now == deadlineMs() ? SEALED : RUNNING,
                new Scene(scene.startUnixSeconds, now, scene.weather, scene.open, scene.broken, scene.taken,
                        scene.loot, scene.sentry, bodies));
    }

    FieldRun sample(UUID participation, Point at, int damage) {
        require(RUNNING);
        if (damage < 0) throw new IllegalArgumentException("Negative damage");
        var body = scene.body(participation);
        if (body.outcome != ALIVE) throw reject(FORBIDDEN);
        return next(RUNNING, scene.replace(body.sample(exit(), scene.elapsedMs, at, damage, false, ALIVE)));
    }

    FieldRun change(Weather weather, boolean open, boolean broken, boolean take) {
        require(RUNNING);
        if (take && scene.taken) throw reject(FIELD_BUSY);
        return next(RUNNING, new Scene(scene.startUnixSeconds, scene.elapsedMs, weather, open, scene.broken || broken,
                scene.taken || take, scene.loot, scene.sentry, scene.bodies));
    }

    long completionMs(Body body) {
        if (body.outcome() == ALIVE) throw reject(FIELD_BUSY);
        return body.outcome() == EXTRACTED ? Math.addExact(body.enteredMs(), ROUTE.gate(exit()).holdMs())
                : scene.elapsedMs();
    }

    /** A v4 terminal body and its inventory result share one mutation and one field sequence. */
    FieldRun recordTerminals() {
        Scene updated = scene;
        for (var body : scene.bodies()) {
            if (body.outcome() != ALIVE && !body.recorded()) updated = updated.replace(body.recordResult());
        }
        return updated == scene ? this : new FieldRun(stamp, plan, phase, updated, clock);
    }

    FieldRun acknowledge(UUID participation) {
        require(SEALED);
        var body = scene.body(participation);
        return body.recorded ? this : next(SEALED, scene.replace(body.recordResult()));
    }

    FieldRun cleaning() {
        if (phase != PREPARING && phase != ISOLATED) {
            require(SEALED);
            if (scene.bodies.stream().anyMatch(b -> !b.recorded)) throw reject(FIELD_BUSY);
        }
        return next(CLEANING, scene);
    }

    FieldRun cleaned(boolean success) {
        require(CLEANING);
        return next(success ? RETIRED : ISOLATED, scene);
    }
}
