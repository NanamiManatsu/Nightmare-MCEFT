package io.github.nanamimanatsu.mceft.storage;

import java.util.Objects;
import java.util.UUID;

/** An immutable result for one participation. Reading it cannot equip any items. */
public final class Settlement {
    private Settlement() {}

    public enum Grade { SURVIVED, RUN_THROUGH, DEAD, MISSING }
    enum Fate { CARRIED_OUT, PROTECTED, ON_BODY, LOST }
    public record Result(UUID id, UUID raid, UUID participation, Grade grade, long completedMs,
                         int experience, long equipmentVersion) {
        public Result {
            Objects.requireNonNull(id);
            Objects.requireNonNull(raid);
            Objects.requireNonNull(participation);
            Objects.requireNonNull(grade);
            if (completedMs < 0 || experience < 0 || equipmentVersion < 2) {
                throw new IllegalArgumentException("Invalid PMC result");
            }
        }
    }

    /** A correlation ID belongs to a read, never to the award or the settlement. */
    public record Reply(UUID correlation, Result result) {}

    static Grade grade(FieldRun.Outcome outcome, long elapsedMs, int experience) {
        if (elapsedMs < 0 || experience < 0) throw new IllegalArgumentException("Invalid grade inputs");
        return switch (outcome) {
            case ALIVE -> throw new IllegalStateException("No terminal outcome");
            case DEAD -> Grade.DEAD;
            case MISSING, ABANDONED -> Grade.MISSING;
            case MAINTENANCE_EXIT -> Grade.SURVIVED;
            case EXTRACTED -> experience >= 200 || elapsedMs >= 420_000 ? Grade.SURVIVED : Grade.RUN_THROUGH;
        };
    }
}
