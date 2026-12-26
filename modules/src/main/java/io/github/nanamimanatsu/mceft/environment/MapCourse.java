package io.github.nanamimanatsu.mceft.environment;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Server-thread exercise for one round. Coordinates are feet positions relative to the map origin. */
public final class MapCourse {
    public static final long HOLD_MS = 8_000;

    public enum Gate {
        WEST(-3), EAST(10);

        private final int centerX;

        Gate(int centerX) { this.centerX = centerX; }

        public int centerX() { return centerX; }
    }

    public enum Phase { SEEK_SPAWN, TRAVELLING, COUNTDOWN, EXTRACTED, EXPIRED }

    /** Only COUNTDOWN has a positive remaining hold. The first gate visited fixes the spawn. */
    public record Progress(Phase phase, Gate spawn, long remainingMs) {
        public Gate exit() {
            if (spawn == null) return null;
            return spawn == Gate.WEST ? Gate.EAST : Gate.WEST;
        }
    }

    private static final class Track {
        private long lastMs = -1;
        private long enteredMs;
        private Progress progress = new Progress(Phase.SEEK_SPAWN, null, 0);

        private void cancelHold() {
            if (progress.phase == Phase.COUNTDOWN) progress = new Progress(Phase.TRAVELLING, progress.spawn, 0);
        }
    }

    private final UUID raid;
    private final long durationMs;
    private final RouteLayout layout;
    private final Map<UUID, Track> players = new HashMap<>();

    public MapCourse(UUID raid, long durationMs) {
        this(raid, durationMs, RouteLayout.demo());
    }

    public MapCourse(UUID raid, long durationMs, RouteLayout layout) {
        this.layout = Objects.requireNonNull(layout);
        this.raid = Objects.requireNonNull(raid);
        if (durationMs <= 0) throw new IllegalArgumentException("Invalid round duration");
        this.durationMs = durationMs;
    }

    public UUID raid() { return raid; }

    /** Rejoining keeps the assigned gate and any final result. A hold needs uninterrupted presence. */
    public void disconnect(UUID player) {
        var track = players.get(Objects.requireNonNull(player));
        if (track != null) track.cancelHold();
    }

    public Progress visit(UUID player, double x, double y, double z, long elapsedMs) {
        if (elapsedMs < 0 || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("Invalid map sample");
        }
        var track = players.computeIfAbsent(Objects.requireNonNull(player), id -> new Track());
        var previous = track.progress;
        if (elapsedMs <= track.lastMs || previous.phase == Phase.EXTRACTED || previous.phase == Phase.EXPIRED) {
            return previous;
        }
        track.lastMs = elapsedMs;

        Gate exit = previous.exit();
        var target = exit == null ? null : layout.gate(exit);
        boolean atExit = target != null && target.exit().contains(x, y, z);
        // A late last tick can confirm a hold completed by the deadline, including exact equality.
        long held = previous.phase == Phase.COUNTDOWN ? Math.min(elapsedMs, durationMs) - track.enteredMs : 0;
        if (atExit && held >= target.holdMs()) {
            track.progress = new Progress(Phase.EXTRACTED, previous.spawn, 0);
        } else if (elapsedMs >= durationMs) {
            track.progress = new Progress(Phase.EXPIRED, previous.spawn, 0);
        } else if (previous.spawn == null) {
            if (layout.gate(Gate.WEST).spawn().contains(x, y, z)) track.progress = new Progress(Phase.TRAVELLING, Gate.WEST, 0);
            else if (layout.gate(Gate.EAST).spawn().contains(x, y, z)) track.progress = new Progress(Phase.TRAVELLING, Gate.EAST, 0);
        } else if (atExit) {
            if (previous.phase != Phase.COUNTDOWN) track.enteredMs = elapsedMs;
            track.progress = new Progress(Phase.COUNTDOWN, previous.spawn, target.holdMs() - held);
        } else {
            track.cancelHold();
        }
        return track.progress;
    }
}
