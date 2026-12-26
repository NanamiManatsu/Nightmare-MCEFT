package io.github.nanamimanatsu.mceft.environment;

import io.github.nanamimanatsu.mceft.environment.RaidEnvironment.Keyframe;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** One shared preview round per server. All operations run on the server thread. */
public final class EnvironmentRounds {
    public static final long DURATION_MS = 1_800_000;
    public static final int MAX_FRAMES = 64;

    // Synthetic weather for comparison. The first minute covers onset, peak and clearing.
    private static final List<Keyframe> FORECAST = List.of(
            new Keyframe(0, 0, 0, .12), new Keyframe(5, 0, 0, .18),
            new Keyframe(15, .17, 0, .33), new Keyframe(25, .55, 0, .54),
            new Keyframe(35, .90, 0, .85), new Keyframe(45, .42, 0, .39),
            new Keyframe(55, 0, 0, .16), new Keyframe(300, 0, 0, .32),
            new Keyframe(600, .52, 0, .60), new Keyframe(900, .08, 0, .22),
            new Keyframe(1200, .88, 0, .74), new Keyframe(1500, .19, 0, .49),
            new Keyframe(1800, 0, 0, .12));

    public record Round(UUID id, long unixSeconds, List<Keyframe> forecast) {
        public Round {
            if (forecast.size() > MAX_FRAMES) throw new IllegalArgumentException("Forecast too large");
            forecast = List.copyOf(forecast);
            // Validate the anchor and the entire sequence before accepting a round.
            RaidEnvironment.fromUnix(id, unixSeconds, false, forecast);
        }

        public RaidEnvironment timeline() {
            return RaidEnvironment.fromUnix(id, unixSeconds, false, forecast);
        }
    }

    public record Listener(UUID player, UUID session, UUID subscription) {
        public Listener {
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(session, "session");
            Objects.requireNonNull(subscription, "subscription");
        }
    }

    public record Update(Listener listener, Round round, long elapsedMs) {
        public Update {
            Objects.requireNonNull(listener, "listener");
            Objects.requireNonNull(round, "round");
            if (elapsedMs < 0 || elapsedMs > DURATION_MS) throw new IllegalArgumentException("Invalid round time");
        }

        public boolean ended() {
            return elapsedMs == DURATION_MS;
        }
    }

    private final Map<UUID, Update> latest = new LinkedHashMap<>();
    private Round current;
    private long startedMs;
    private long elapsedMs;

    /** Last authoritative sample, including the closing tick until the next round begins. */
    public long elapsedMs() { return elapsedMs; }

    /** Dispatch tick(nowMs) first so that any previous round's end notifications are delivered. */
    public Update join(Listener listener, long nowMs, long unixSeconds) {
        Objects.requireNonNull(listener, "listener");
        if (current == null) {
            current = new Round(UUID.randomUUID(), unixSeconds, FORECAST);
            startedMs = nowMs;
            elapsedMs = 0;
        } else if (advance(nowMs) == DURATION_MS) {
            throw new IllegalStateException("Dispatch the expired round before joining");
        }
        var update = new Update(listener, current, elapsedMs);
        latest.put(listener.player(), update);
        return update;
    }

    public void leave(Listener listener) {
        var previous = latest.get(listener.player());
        if (previous != null && previous.listener().equals(listener)) latest.remove(listener.player());
    }

    public void disconnect(UUID player) {
        latest.remove(Objects.requireNonNull(player));
    }

    /** Sample once per elapsed second. A late tick publishes only the current time. */
    public List<Update> tick(long nowMs) {
        if (current == null) return List.of();
        advance(nowMs);
        var updates = new ArrayList<Update>();
        for (var entry : latest.entrySet()) {
            var previous = entry.getValue();
            if (previous.elapsedMs() / 1000 == elapsedMs / 1000) continue;
            var update = new Update(previous.listener(), current, elapsedMs);
            entry.setValue(update);
            updates.add(update);
        }
        if (elapsedMs == DURATION_MS) {
            latest.clear();
            current = null;
        }
        return List.copyOf(updates);
    }

    private long advance(long nowMs) {
        elapsedMs = Math.clamp(nowMs - startedMs, elapsedMs, DURATION_MS);
        return elapsedMs;
    }
}
