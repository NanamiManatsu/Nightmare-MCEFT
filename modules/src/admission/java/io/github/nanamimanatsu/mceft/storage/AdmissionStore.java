package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.storage.Admission.*;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.reject;

/** Headless A1 service. Only the authenticated server host opens connections and assembles plans. */
public final class AdmissionStore implements AutoCloseable {
    public static final class Session {
        private final UUID player;
        private Session(UUID player) { this.player = player; }
    }

    private final AdmissionSql sql;
    private final AdmissionLedger ledger;
    private final ThreadPoolExecutor writer;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Map<UUID, Plan> confirmed = new HashMap<>();

    public static AdmissionStore create(Path file, ItemCatalog catalog, int capacity) throws SQLException, IOException {
        return new AdmissionStore(file, catalog, capacity, true, ignored -> {});
    }

    public static AdmissionStore open(Path file, ItemCatalog catalog, int capacity) throws SQLException, IOException {
        return new AdmissionStore(file, catalog, capacity, false, ignored -> {});
    }

    AdmissionStore(Path file, ItemCatalog catalog, int capacity, boolean create, Consumer<AdmissionLedger.Cut> probe)
            throws SQLException, IOException {
        var backlog = new ArrayBlockingQueue<Runnable>(capacity);
        sql = new AdmissionSql(file, create);
        try {
            ledger = new AdmissionLedger(sql, Objects.requireNonNull(catalog), Objects.requireNonNull(probe));
            writer = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, backlog,
                    Thread.ofPlatform().name("mceft-admission").factory());
        } catch (SQLException | RuntimeException failure) {
            sql.close();
            throw failure;
        }
    }

    // The host handles completions asynchronously on its own thread. No caller-runs fallback.
    private <T> CompletionStage<T> submit(AdmissionSql.Work<T> work) {
        var future = new CompletableFuture<T>();
        try {
            writer.execute(() -> {
                try {
                    future.complete(work.run());
                } catch (Exception failure) {
                    future.completeExceptionally(failure);
                }
            });
        } catch (RejectedExecutionException rejected) {
            return CompletableFuture.failedStage(reject(writer.isShutdown() ? CLOSED : QUEUE_FULL));
        }
        // A blocking synchronous continuation must never occupy the single database writer.
        return future.handleAsync((value, failure) -> {
            if (failure != null) throw new CompletionException(failure);
            return value;
        }).minimalCompletionStage();
    }

    public CompletionStage<Integer> importCopies(List<PreparationCopy> copies) {
        var batch = List.copyOf(copies);
        return submit(() -> ledger.importCopies(batch));
    }

    /** The player ID comes from the host connection, never the supplied plan or an inventory command. */
    public CompletionStage<Session> connect(UUID authenticatedPlayer) {
        return submit(() -> {
            ledger.requirePlayer(authenticatedPlayer);
            var next = new Session(authenticatedPlayer);
            if (sessions.put(authenticatedPlayer, next) != null) withdraw(authenticatedPlayer);
            return next;
        });
    }

    private UUID player(Session session) {
        if (session == null || sessions.get(session.player) != session) throw reject(STALE_CONNECTION);
        return session.player;
    }

    private void withdraw(UUID player) {
        confirmed.values().removeIf(p -> p.includes(player));
    }

    public CompletionStage<Void> disconnect(Session session) {
        return submit(() -> {
            UUID player = player(session);
            sessions.remove(player);
            withdraw(player);
            return null;
        });
    }

    public CompletionStage<View> view(Session session) {
        return submit(() -> ledger.view(player(session)));
    }

    private void checkRequest(Plan plan) {
        for (Plan pending : confirmed.values()) {
            if (pending.request().equals(plan.request()) && !pending.equals(plan)) throw reject(REQUEST_CONFLICT);
        }
    }

    public CompletionStage<Void> ready(Session session, Plan plan) {
        return submit(() -> {
            UUID player = player(session);
            plan.requireMember(player);
            checkRequest(plan);
            if (ledger.result(player, plan).isPresent()) throw reject(ALREADY_ACTIVE);
            ledger.requireAvailable(plan);
            for (var pending : confirmed.values()) {
                if (pending.equals(plan)) continue;
                if (pending.includes(plan.leader().player()) || pending.includes(plan.partner().player())) {
                    throw reject(ALREADY_QUEUED);
                }
            }
            confirmed.put(player, plan);
            return null;
        });
    }

    /** A load timeout uses the same path. The cancelled request cannot be replayed on a new connection. */
    public CompletionStage<Void> cancel(Session session, Plan plan) {
        return submit(() -> {
            plan.requireMember(player(session));
            checkRequest(plan);
            ledger.cancel(plan, confirmed.containsValue(plan));
            confirmed.values().removeIf(plan::equals);
            return null;
        });
    }

    public CompletionStage<Receipt> commit(Session session, Plan plan) {
        return submit(() -> {
            UUID leader = player(session);
            if (!plan.leader().player().equals(leader)) throw reject(FORBIDDEN);
            checkRequest(plan);
            var prior = ledger.result(leader, plan);
            if (prior.isPresent()) return prior.get();
            for (var member : plan.members()) {
                if (!plan.equals(confirmed.get(member.player()))) {
                    ledger.requireAvailable(plan);
                    throw reject(NOT_READY);
                }
            }
            try {
                return ledger.admit(plan);
            } finally {
                confirmed.values().removeIf(plan::equals);
            }
        });
    }

    public CompletionStage<Optional<Receipt>> result(Session session, Plan plan) {
        return submit(() -> ledger.result(player(session), plan));
    }

    /** Stop accepting new work, drain already accepted commands, then close SQLite. */
    @Override public void close() throws SQLException {
        writer.close();
        sql.close();
    }
}
