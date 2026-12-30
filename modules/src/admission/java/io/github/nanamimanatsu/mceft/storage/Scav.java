package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.storage.Admission.Stock;
import io.github.nanamimanatsu.mceft.storage.Settlement.Grade;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Separate life, separate discovery state. A shared account has at most one playable actor. */
public final class Scav {
    private Scav() {}

    /** Only for the thirty-second depot, not a production map window. */
    static final Window DEPOT_TRIAL = new Window(3_000, 10_000);
    static final long PAYMENT_SECONDS = 72 * 3_600;

    public record Window(long opensMs, long minRemainingMs) {
        public Window {
            if (opensMs < 0 || minRemainingMs <= 0) throw new IllegalArgumentException("Invalid entry window");
        }
        boolean allows(long elapsedMs, long durationMs) {
            return elapsedMs >= opensMs && durationMs - elapsedMs >= minRemainingMs;
        }
    }

    // Standing is in hundredths. A tiny negative value already belongs to the -1 band.
    public static int cooldownSeconds(int standing) {
        int percent = switch (Math.clamp(Math.floorDiv(standing, 100), -7, 6)) {
            case -7 -> 600;
            case -6 -> 400;
            case -5 -> 300;
            case -4 -> 250;
            case -3 -> 200;
            case -2 -> 150;
            case -1 -> 125;
            default -> 100 - 10 * Math.clamp(Math.floorDiv(standing, 100), 0, 6);
        };
        return 1_500 * percent / 100;
    }

    public record Outcome(UUID receipt, UUID actor, Grade grade, long completedMs, int experience, int standing,
                          long endedSeconds, long availableSeconds) {}

    public enum Action {
        TRANSFER, STORE_TRAY, MAKE_ROOM, SELL_REST, DESTROY_REST, DESTROY_TRAY;

        public boolean irreversible() { return this == SELL_REST || this == DESTROY_REST || this == DESTROY_TRAY; }
        public boolean whole() { return this == SELL_REST || this == DESTROY_REST; }
        public boolean sorting() { return this == STORE_TRAY || this == MAKE_ROOM || this == DESTROY_TRAY; }
    }

    public record Command(UUID request, UUID actor, long revision, Action action, List<ItemId> selection) {
        public Command {
            Objects.requireNonNull(request);
            Objects.requireNonNull(actor);
            Objects.requireNonNull(action);
            selection = List.copyOf(selection);
            if (revision < 0 || action.whole() != selection.isEmpty() || selection.size() > 128
                    || new HashSet<>(selection).size() != selection.size()) throw new IllegalArgumentException("Invalid selection");
        }
    }

    public record Panel(UUID actor, long revision, Stock remaining, Stock tray, Stock stash, boolean fromMail) {
        public boolean sorting() { return !tray.entries().isEmpty(); }
    }
    public record Confirmation(UUID token, int instances, long proceeds) {}
    public record Receipt(UUID request, long revision, int moved, int overflow, long proceeds, boolean done) {}
    public record Payment(UUID actor, long amount, long deliveredSeconds, long expiresSeconds, Long claimedSeconds) {}
}
