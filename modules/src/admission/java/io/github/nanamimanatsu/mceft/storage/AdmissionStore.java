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

/** A1 service with optional A2 field allocation. Only the authenticated server host opens connections and assembles plans. */
public final class AdmissionStore implements AutoCloseable {
    public static final class Session {
        private final UUID player;
        final UUID id = UUID.randomUUID();
        private Session(UUID player) { this.player = player; }
    }

    private final AdmissionSql sql;
    private final AdmissionLedger ledger;
    private final FieldStore fields;
    private final LootStore loot;
    private final SettlementStore results;
    private final ScavStore scavs;
    private final InsuranceStore insurance;
    private final MaintenanceStore maintenance;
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
        this(file, catalog, capacity, create, probe, false);
    }

    public static AdmissionStore createFields(Path file, ItemCatalog catalog, int capacity) throws SQLException, IOException {
        return new AdmissionStore(file, catalog, capacity, true, ignored -> {}, true);
    }

    public static AdmissionStore openFields(Path file, ItemCatalog catalog, int capacity) throws SQLException, IOException {
        return new AdmissionStore(file, catalog, capacity, false, ignored -> {}, true);
    }

    public FieldStore fields() {
        if (fields == null) throw new IllegalStateException("No field pool in this store");
        return fields;
    }

    AdmissionStore(Path file, ItemCatalog catalog, int capacity, boolean create, Consumer<AdmissionLedger.Cut> probe,
                   boolean withFields) throws SQLException, IOException {
        this(file, catalog, capacity, create, probe, withFields ? 2 : 1, cut -> {});
    }

    public static AdmissionStore createLoot(Path file, ItemCatalog catalog, int capacity) throws SQLException, IOException {
        return new AdmissionStore(file, catalog, capacity, true, cut -> {}, 3, cut -> {});
    }

    public static AdmissionStore openLoot(Path file, ItemCatalog catalog, int capacity) throws SQLException, IOException {
        return new AdmissionStore(file, catalog, capacity, false, cut -> {}, 3, cut -> {});
    }

    public static AdmissionStore createCampaign(Path file, ItemCatalog catalog, int capacity) throws SQLException, IOException {
        return new AdmissionStore(file, catalog, capacity, true, cut -> {}, 4, cut -> {});
    }

    public static AdmissionStore openCampaign(Path file, ItemCatalog catalog, int capacity) throws SQLException, IOException {
        return new AdmissionStore(file, catalog, capacity, false, cut -> {}, 4, cut -> {});
    }

    public static AdmissionStore createScavs(Path file, ItemCatalog catalog, int capacity) throws SQLException, IOException {
        return new AdmissionStore(file, catalog, capacity, true, cut -> {}, 5, cut -> {});
    }

    public static AdmissionStore openScavs(Path file, ItemCatalog catalog, int capacity) throws SQLException, IOException {
        return new AdmissionStore(file, catalog, capacity, false, cut -> {}, 5, cut -> {});
    }

    public static AdmissionStore createInsured(Path file, ItemCatalog catalog, int capacity) throws SQLException, IOException {
        return new AdmissionStore(file, catalog, capacity, true, cut -> {}, 6, cut -> {});
    }

    public static AdmissionStore openInsured(Path file, ItemCatalog catalog, int capacity) throws SQLException, IOException {
        return new AdmissionStore(file, catalog, capacity, false, cut -> {}, 6, cut -> {});
    }

    public static AdmissionStore createScheduled(Path file, ItemCatalog catalog, int capacity) throws SQLException, IOException {
        return new AdmissionStore(file, catalog, capacity, true, cut -> {}, 7, cut -> {});
    }

    public static AdmissionStore openScheduled(Path file, ItemCatalog catalog, int capacity) throws SQLException, IOException {
        return new AdmissionStore(file, catalog, capacity, false, cut -> {}, 7, cut -> {});
    }

    public static AdmissionStore createFieldInventory(Path file, ItemCatalog catalog, int capacity) throws SQLException, IOException {
        return new AdmissionStore(file, catalog, capacity, true, cut -> {}, 8, cut -> {});
    }

    public static AdmissionStore openFieldInventory(Path file, ItemCatalog catalog, int capacity) throws SQLException, IOException {
        return new AdmissionStore(file, catalog, capacity, false, cut -> {}, 8, cut -> {});
    }

    public MaintenanceStore maintenance() {
        if (maintenance == null) throw new IllegalStateException("No maintenance service");
        return maintenance;
    }

    public InsuranceStore insurance() {
        if (insurance == null) throw new IllegalStateException("No insurance service");
        return insurance;
    }

    public ScavStore scavs() {
        if (scavs == null) throw new IllegalStateException("No SCAV service");
        return scavs;
    }

    public SettlementStore results() {
        if (results == null) throw new IllegalStateException("No settlement service");
        return results;
    }

    public LootStore loot() {
        if (loot == null) throw new IllegalStateException("No shared loot in this store");
        return loot;
    }

    AdmissionStore(Path file, ItemCatalog catalog, int capacity, boolean create, Consumer<AdmissionLedger.Cut> probe,
                   int schema, Consumer<LootStore.Cut> moves) throws SQLException, IOException {
        var backlog = new ArrayBlockingQueue<Runnable>(capacity);
        sql = new AdmissionSql(file, create, schema);
        try {
            ledger = new AdmissionLedger(sql, Objects.requireNonNull(catalog), Objects.requireNonNull(probe));
            fields = schema >= 2 ? new FieldStore(this, sql, ledger) : null;
            loot = sql.sharedLoot() ? new LootStore(this, sql, ledger, Objects.requireNonNull(moves)) : null;
            results = sql.settles() ? new SettlementStore(this, sql, ledger) : null;
            scavs = sql.scav() ? new ScavStore(this, sql, ledger) : null;
            insurance = sql.insured() ? new InsuranceStore(this, sql, ledger) : null;
            maintenance = sql.scheduled() ? new MaintenanceStore(this, sql, ledger) : null;
            writer = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS, backlog,
                    Thread.ofPlatform().name("mceft-admission").factory());
        } catch (SQLException | RuntimeException failure) {
            sql.close();
            throw failure;
        }
    }

    /** Enable once before starting a trial. A normal store never creates a meter or timestamps requests. */
    public synchronized AdmissionMetrics measureWriter() {
        if (sql.metrics == null) sql.metrics = new AdmissionMetrics(writer.getQueue());
        return sql.metrics;
    }

    // The host handles completions asynchronously on its own thread. No caller-runs fallback.
    <T> CompletionStage<T> submit(AdmissionSql.Work<T> work) {
        var future = new CompletableFuture<T>();
        try {
            Runnable task = () -> {
                try {
                    future.complete(work.run());
                } catch (Exception failure) {
                    future.completeExceptionally(failure);
                }
            };
            var sample = sql.metrics;
            writer.execute(sample == null ? task : sample.wrap(task));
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
            if (sessions.containsKey(authenticatedPlayer)) withdraw(authenticatedPlayer);
            sessions.put(authenticatedPlayer, next);
            return next;
        });
    }

    Session connection(UUID player) { return sessions.get(player); }

    UUID player(Session session) {
        if (session == null || sessions.get(session.player) != session) throw reject(STALE_CONNECTION);
        return session.player;
    }

    private void withdraw(UUID player) throws SQLException {
        if (fields != null) fields.unsubscribe(player);
        if (loot != null) loot.disconnect(player);
        if (scavs != null) scavs.disconnect(player);
        if (maintenance != null) maintenance.disconnect(player);
        var pending = confirmed.values().stream().filter(p -> p.includes(player)).findFirst();
        if (pending.isPresent() && fields != null) {
            var reservation = fields.pending(pending.get());
            if (reservation != null) ledger.cancel(pending.get(), true, reservation);
            fields.dequeue(pending.get());
        }
        confirmed.values().removeIf(p -> p.includes(player));
    }

    public CompletionStage<Void> disconnect(Session session) {
        return submit(() -> {
            UUID player = player(session);
            withdraw(player);
            sessions.remove(player);
            return null;
        });
    }

    public CompletionStage<View> view(Session session) {
        return submit(() -> ledger.view(player(session)));
    }

    Set<Plan> pendingTeams() { return new LinkedHashSet<>(confirmed.values()); }

    void clearTeams() {
        confirmed.values().forEach(fields::dequeue);
        confirmed.clear();
    }

    boolean queued(UUID player) { return confirmed.values().stream().anyMatch(p -> p.includes(player)); }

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
            if (fields != null && !plan.map().equals(FieldTemplate.DEPOT.map())) throw reject(WRONG_TEMPLATE);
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
            ledger.cancel(plan, confirmed.containsValue(plan), fields == null ? null : fields.pending(plan));
            if (fields != null) fields.dequeue(plan);
            confirmed.values().removeIf(plan::equals);
            return null;
        });
    }

    Optional<Receipt> requireTeam(Session session, Plan plan) throws SQLException {
        UUID leader = player(session);
        if (!plan.leader().player().equals(leader)) throw reject(FORBIDDEN);
        checkRequest(plan);
        var prior = ledger.result(leader, plan);
        if (prior.isEmpty()) {
            for (var member : plan.members()) {
                if (!plan.equals(confirmed.get(member.player()))) {
                    ledger.requireAvailable(plan);
                    throw reject(NOT_READY);
                }
            }
        }
        return prior;
    }

    public CompletionStage<Receipt> commit(Session session, Plan plan) {
        return commit(session, plan, null);
    }

    CompletionStage<Receipt> commit(Session session, Plan plan, FieldRun.Stamp stamp) {
        return submit(() -> {
            var prior = requireTeam(session, plan);
            if (prior.isPresent()) {
                if (stamp != null && !fields.original(plan, stamp)) throw reject(STALE_FIELD);
                return prior.get();
            }
            var reservation = fields == null ? null : fields.prepared(plan, stamp);
            try {
                var result = ledger.admit(plan, reservation);
                confirmed.values().removeIf(plan::equals);
                return result;
            } catch (SQLException | RuntimeException failure) {
                // A failed attempt may also be a lost response after COMMIT. Never undo that admission.
                try {
                    if (fields != null && fields.pending(plan) != null) ledger.cancel(plan, true, reservation);
                    confirmed.values().removeIf(plan::equals);
                } catch (SQLException | RuntimeException secondary) {
                    // Keep ownership of the reservation until a retry, explicit abort or recovery.
                    failure.addSuppressed(secondary);
                }
                throw failure;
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
