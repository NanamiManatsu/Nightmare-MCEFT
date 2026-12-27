package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.storage.FieldRun.Key;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Gate;

import java.util.*;

/** Planned stop uses elapsed simulation time. A wall clock is never a source of raid progress. */
public final class Maintenance {
    private Maintenance() {}
    public static final long LIMIT_MS = 600_000;

    public record Clock(long durationMs, UUID notice, Long announcedMs) {
        public Clock {
            if (durationMs <= 0 || (notice == null) != (announcedMs == null)
                    || announcedMs != null && (announcedMs < 0 || announcedMs >= durationMs)) {
                throw new IllegalArgumentException("Invalid raid deadline");
            }
        }
        public long deadlineMs() {
            if (notice == null) return durationMs;
            return announcedMs + Math.min(durationMs - announcedMs, LIMIT_MS);
        }
        Clock announce(UUID id, long elapsedMs) {
            if (notice != null) return this;
            return new Clock(durationMs, Objects.requireNonNull(id), elapsedMs);
        }
    }

    public record Target(UUID raid, long announcedMs, long deadlineMs) {}
    public record Window(UUID notice, boolean lifted, List<Target> targets) {
        public Window { targets = List.copyOf(targets); }
    }

    /** Explicit confirmation belongs to the original connection and participation. */
    public record Warning(UUID token, Key key, UUID actor) {}
    public record Confirm(AdmissionStore.Session session, Warning warning) {
        public Confirm {
            Objects.requireNonNull(session);
            Objects.requireNonNull(warning);
        }
    }

    public record Finish(UUID participation, FieldRun.Outcome reason, Gate exit, long elapsedMs) {}
}
