package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.storage.FieldRun;
import io.github.nanamimanatsu.mceft.storage.FieldRun.Stamp;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

/** One outstanding submission per room. Only the server owner polls and consumes results.
 * Losing the route suppresses publication, never the transaction. Re-read before resuming. */
final class PendingDrive {
    private final Thread owner = Thread.currentThread();
    private record Flight(Stamp before, UUID route, CompletableFuture<FieldRun> result) {}
    private Flight flight;

    boolean start(Stamp before, UUID route, Supplier<CompletionStage<FieldRun>> submit) {
        checkOwner();
        if (flight != null) return false;
        flight = new Flight(Objects.requireNonNull(before), Objects.requireNonNull(route),
                submit.get().toCompletableFuture());
        return true;
    }

    boolean ready() {
        checkOwner();
        return flight != null && flight.result.isDone();
    }

    /** A null current route means the player has disconnected. */
    Optional<FieldRun> poll(Stamp current, UUID route) {
        if (!ready()) return Optional.empty();
        var sent = flight;
        flight = null;
        var run = Objects.requireNonNull(sent.result.getNow(null));
        if (!run.key().equals(sent.before.key()) || run.stamp().sequence() != Math.incrementExact(sent.before.sequence()))
            throw new IllegalStateException("Mismatched drive completion");
        return sent.before.equals(current) && sent.route.equals(route) ? Optional.of(run) : Optional.empty();
    }

    private void checkOwner() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("Off-thread field access");
    }
}
