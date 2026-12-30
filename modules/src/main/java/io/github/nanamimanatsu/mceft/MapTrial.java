package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.room.StepPaths;
import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.StepCadence;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.Listener;
import io.github.nanamimanatsu.mceft.environment.MapCourse;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Gate;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Progress;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.environment.RouteLayout;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Server-thread route. All feet positions come from the connected server player. */
final class MapTrial {
    record Feet(ResourceLocation dimension, double x, double y, double z) {}

    private static final class Visit {
        final Listener listener;
        Progress previous;
        int sentRevision;
        final StepCadence cadence = new StepCadence();
        Feet feet;
        Gait action;
        Surface support;
        long sequence;
        Visit(Listener listener) { this.listener = listener; }
    }

    private final MapCourse course;
    private final MapChannel.Anchor anchor;
    private final MapLayout layout;
    private final PortalSensors sensors;
    private final StepPaths paths;
    private final List<MapLayout.Marker> surfaces;
    private Map<String, Integer> openness = Map.of();
    private long nextScanMs;
    private int revision;
    private final Map<UUID, Visit> active = new HashMap<>();

    MapTrial(UUID raid, Feet first) {
        layout = null;
        sensors = null;
        paths = new StepPaths(null);
        surfaces = List.of();
        course = new MapCourse(raid, EnvironmentRounds.DURATION_MS);
        anchor = new MapChannel.Anchor(first.dimension, (int) Math.floor(first.x) - Gate.WEST.centerX(),
                (int) Math.floor(first.y), (int) Math.floor(first.z));
    }

    MapTrial(UUID raid, MapLayout layout) {
        this.layout = layout;
        course = new MapCourse(raid, EnvironmentRounds.DURATION_MS, RouteLayout.compile(layout));
        anchor = MapChannel.Anchor.absolute(layout);
        paths = new StepPaths(layout);
        surfaces = layout.markers("surface");
        sensors = layout.zones().stream().anyMatch(z -> z.from() != null) ? new PortalSensors(layout) : null;
    }

    MapLayout layout() { return layout; }
    UUID raid() { return course.raid(); }

    boolean has(UUID player) { return active.containsKey(player); }

    void join(Listener listener) {
        var old = active.put(listener.player(), new Visit(listener));
        if (old != null && !old.listener.session().equals(listener.session())) course.disconnect(listener.player());
    }

    void leave(Listener listener) {
        var visit = active.get(listener.player());
        if (visit != null && listener.equals(visit.listener)) disconnect(listener.player());
    }

    void disconnect(UUID player) {
        if (active.remove(player) != null) course.disconnect(player);
    }

    interface Players {
        Feet locate(Listener listener);
        void send(Listener listener, MapChannel.State state);
        default Map<String, Integer> sample(Listener listener, PortalSensors sensors) { return Map.of(); }
        default void send(Listener listener, MapChannel.Portals packet) {}
        default StepCadence.Sample motion(Listener listener, Feet feet) { return null; }
        default Surface surface(Listener listener, List<MapLayout.Marker> overrides) { return null; }
        default void send(Listener listener, StepChannel step) {}
    }

    private void syncPortals(Visit visit, long elapsedMs, Players players) {
        if (sensors == null) return;
        if (elapsedMs >= nextScanMs) {
            nextScanMs = elapsedMs + 250;
            var sample = players.sample(visit.listener, sensors);
            if (!sample.isEmpty() && !sample.equals(openness)) {
                openness = Map.copyOf(sample);
                revision++;
            }
        }
        if (visit.sentRevision != revision) {
            var listener = visit.listener;
            players.send(listener, new MapChannel.Portals(listener.session(), listener.subscription(), raid(), revision, openness));
            visit.sentRevision = revision;
        }
    }

    void tick(long elapsedMs, Players players) {
        boolean contacts = false;
        var iterator = active.values().iterator();
        while (iterator.hasNext()) {
            Visit visit = iterator.next();
            var listener = visit.listener;
            var feet = players.locate(listener);
            if (feet == null || !anchor.dimension().equals(feet.dimension)) {
                iterator.remove();
                course.disconnect(listener.player());
                players.send(listener, MapChannel.State.of(listener, raid(), elapsedMs, null, null));
                continue;
            }
            var progress = course.visit(listener.player(), feet.x - anchor.x(), feet.y - anchor.y(),
                    feet.z - anchor.z(), elapsedMs);
            if (progress.phase() != MapCourse.Phase.EXTRACTED && progress.phase() != MapCourse.Phase.EXPIRED) {
                syncPortals(visit, elapsedMs, players);
                visit.feet = feet;
                var motion = players.motion(listener, feet);
                visit.action = motion == null ? null : visit.cadence.advance(elapsedMs, motion);
                if (motion == null) visit.support = null;
                else if (motion.grounded() && (motion.drive() != StepCadence.Drive.UNKNOWN || visit.action != null))
                    visit.support = players.surface(listener, surfaces);
                contacts |= visit.action != null;
            }
            // Evaluate position every tick, but only send phase changes and tenths of seconds.
            if (visit.previous != null && progress.phase() == visit.previous.phase()
                    && (progress.remainingMs() + 99) / 100 == (visit.previous.remainingMs() + 99) / 100) continue;
            visit.previous = progress;
            var state = MapChannel.State.of(listener, raid(), elapsedMs, anchor, progress);
            players.send(listener, state);
            if (state.ended()) iterator.remove();
        }
        // Dispatch after everyone has a position for this tick and finished visits have been removed.
        if (contacts) dispatchSteps(elapsedMs, players);
    }

    private void dispatchSteps(long ms, Players players) {
        for (var source : active.values()) {
            if (source.action == null) continue;
            var surface = source.cadence.surface(source.support);
            if (surface == null) continue;
            var s = source.feet;
            for (var target : active.values()) {
                var t = target.feet;
                boolean own = source == target;
                float gain = own ? 1 : (float) paths.gain(s.x - anchor.x(), s.y - anchor.y(), s.z - anchor.z(),
                        t.x - anchor.x(), t.y - anchor.y(), t.z - anchor.z(), openness);
                if (gain <= 0) continue;
                var l = target.listener;
                players.send(l, new StepChannel(l.session(), l.subscription(), raid(), ms, ++target.sequence,
                        surface, source.action, gain, own, source.cadence.mix().on(surface, source.action)));
            }
        }
    }
}
