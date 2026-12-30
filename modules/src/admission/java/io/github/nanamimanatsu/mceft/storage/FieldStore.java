package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;

import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CompletionStage;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.reject;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Phase.*;
import static io.github.nanamimanatsu.mceft.storage.FieldTemplate.*;

/** Server-only field coordinator. Nothing here registers a network payload or exposes arbitrary world edits. */
public final class FieldStore {
    public record Live(Weather weather, MapLayout map) {}
    public record Presence(Stamp stamp, Body self, long elapsedMs, Optional<Live> live) {
        public boolean controls() { return live.isPresent(); }
    }

    public record Listener(UUID connection, UUID subscription, Key key, UUID actor) {}

    private final Map<UUID, Listener> subscriptions = new HashMap<>();
    private final AdmissionStore store;
    private final AdmissionSql sql;
    private final AdmissionLedger admissions;
    private final FieldLedger ledger;
    private final LinkedHashSet<Plan> queue = new LinkedHashSet<>();
    // A process restart invalidates every physical check, even for previously retired batches.
    private final Map<String, Key> verified = new HashMap<>();

    FieldStore(AdmissionStore store, AdmissionSql sql, AdmissionLedger admissions) throws SQLException {
        this.store = store;
        this.sql = sql;
        this.admissions = admissions;
        ledger = new FieldLedger(sql, admissions);
    }

    public CompletionStage<FieldRun> inspect(String site) {
        return store.submit(() -> ledger.latest(site));
    }

    /** The server has checked the actual dimension, baseline, tickets and projection for this snapshot. */
    public CompletionStage<Void> verify(Stamp stamp, boolean matches) {
        return store.submit(() -> {
            var run = ledger.current(stamp);
            var site = run.key().dimension();
            if (matches && run.phase() != ISOLATED && run.phase() != CLEANING) verified.put(site, run.key());
            else {
                verified.remove(site);
                if (sql.sharedLoot()) store.loot().invalidate(run.key());
                subscriptions.values().removeIf(l -> l.key().dimension().equals(site));
            }
            return null;
        });
    }

    Optional<FieldRun> matchScav(Scav.Window window) throws SQLException {
        for (String site : SITES) {
            var run = ledger.latest(site);
            if (run.phase() == RUNNING && verified(run.key()) && run.scene().bodies().size() == 2
                    && window.allows(run.scene().elapsedMs(), run.deadlineMs())) return Optional.of(run);
        }
        return Optional.empty();
    }

    private boolean verified(Key key) { return key.equals(verified.get(key.dimension())); }

    FieldRun live(Key key) throws SQLException {
        var run = ledger.latest(key.dimension());
        if (!run.key().equals(key)) throw reject(STALE_FIELD);
        if (!verified(key)) throw reject(FIELD_UNVERIFIED);
        run.require(RUNNING);
        return run;
    }

    FieldRun checked(Stamp stamp) throws SQLException {
        var run = ledger.current(stamp);
        if (!verified(run.key())) throw reject(FIELD_UNVERIFIED);
        return run;
    }

    /** FIFO, polled by the host. Waiting neither spends equipment nor evicts an offline team. */
    public CompletionStage<Optional<FieldRun>> reserve(Session leader, Plan plan) {
        return store.submit(() -> {
            if (sql.scheduled()) MaintenanceStore.requireOpen(sql);
            if (!DEPOT.map().equals(plan.map())) throw reject(WRONG_TEMPLATE);
            store.requireTeam(leader, plan);
            var prior = ledger.assignment(plan);
            if (prior.isPresent()) return prior;
            queue.add(plan);
            if (!plan.equals(queue.getFirst())) return Optional.empty();
            for (String name : SITES) {
                var site = ledger.latest(name);
                if (!site.available() || !verified(site.key())) continue;
                var reservation = sql.transaction(() -> ledger.allocate(site, plan));
                verified.remove(name);
                queue.remove(plan);
                return Optional.of(reservation);
            }
            return Optional.empty();
        });
    }

    boolean original(Plan plan, Stamp stamp) throws SQLException {
        return stamp.sequence() == 0 && ledger.assignment(plan).orElseThrow().key().equals(stamp.key());
    }

    FieldRun pending(Plan plan) throws SQLException {
        return ledger.assignment(plan).filter(r -> r.phase() == PREPARING).orElse(null);
    }

    void dequeue(Plan plan) { queue.remove(plan); }

    FieldRun prepared(Plan plan, Stamp stamp) throws SQLException {
        if (stamp == null) throw reject(FIELD_UNVERIFIED);
        var run = checked(stamp);
        run.require(PREPARING);
        if (!run.plan().equals(plan)) throw reject(STALE_FIELD);
        return run;
    }

    public CompletionStage<Receipt> commit(Session leader, Plan plan, Stamp stamp) {
        return store.commit(leader, plan, Objects.requireNonNull(stamp));
    }

    /** Reconnect by authenticated identity, never by a client-supplied dimension. */
    public CompletionStage<Optional<Presence>> presence(Session session) {
        return store.submit(() -> {
            var receipt = admissions.current(store.player(session));
            if (receipt.isEmpty()) return Optional.empty();
            var r = receipt.get();
            var run = ledger.lookup(r.raid());
            var body = run.scene().body(r.participation());
            Optional<Live> live = Optional.empty();
            if (body.outcome() == Outcome.ALIVE) {
                if (!verified(run.key())) throw reject(FIELD_UNVERIFIED);
                live = Optional.of(new Live(run.scene().weather(), DEPOT.bind(run.key().dimension()).forPlayers()));
            }
            return Optional.of(new Presence(run.stamp(), body, run.scene().elapsedMs(), live));
        });
    }

    void unsubscribe(UUID player) { subscriptions.remove(player); }

    /** Each subscription is bound to one authenticated connection and one allocation, never a dimension alone. */
    public CompletionStage<Listener> subscribe(Session session, Key source) {
        return store.submit(() -> {
            UUID player = store.player(session);
            var run = ledger.latest(source.dimension());
            if (!run.key().equals(source)) throw reject(STALE_FIELD);
            if (!verified(source)) throw reject(FIELD_UNVERIFIED);
            run.require(RUNNING);
            var receipt = admissions.current(player).orElseThrow(() -> reject(FORBIDDEN));
            if (run.scene().body(receipt.participation()).outcome() != Outcome.ALIVE) throw reject(FORBIDDEN);
            var listener = new Listener(session.id, UUID.randomUUID(), source, receipt.participation());
            subscriptions.put(player, listener);
            return listener;
        });
    }

    // Writer only. Check the subscription in the same operation that consumes the request.
    void requireListener(Session session, Listener listener) {
        UUID player = store.player(session);
        if (!session.id.equals(listener.connection()) || !listener.equals(subscriptions.get(player))) {
            throw reject(STALE_CONNECTION);
        }
    }

    private List<Listener> recipients(FieldRun run) {
        if (run.phase() != RUNNING || !verified(run.key())) return List.of();
        var recipients = new ArrayList<Listener>();
        for (var body : run.scene().bodies()) {
            if (body.outcome() != Outcome.ALIVE) continue;
            for (var entry : subscriptions.entrySet()) {
                var listener = entry.getValue();
                var session = store.connection(entry.getKey());
                if (session != null && session.id.equals(listener.connection()) && listener.key().equals(run.key())
                        && body.participation().equals(listener.actor())) recipients.add(listener);
            }
        }
        return List.copyOf(recipients);
    }

    public CompletionStage<List<Listener>> listeners(Key source) {
        return store.submit(() -> {
            var run = ledger.latest(source.dimension());
            return run.key().equals(source) ? recipients(run) : List.of();
        });
    }

    /** Re-check delayed deliveries after a reconnect, resubscription, newer sample or site reuse. */
    public CompletionStage<Boolean> accepts(Stamp stamp, Listener original) {
        return store.submit(() -> {
            var run = ledger.latest(stamp.key().dimension());
            return run.stamp().equals(stamp) && recipients(run).contains(original);
        });
    }

    interface Transition { FieldRun apply(FieldRun before) throws SQLException; }

    CompletionStage<FieldRun> change(Stamp stamp, Transition operation) {
        return store.submit(() -> {
            record Update(FieldRun run, Runnable committed, boolean settled) {}
            var update = sql.transaction(() -> {
                var run = checked(stamp);
                var proposed = operation.apply(run);
                var next = FieldLedger.save(sql, run, sql.settles() ? proposed.recordTerminals() : proposed);
                boolean settled = sql.settles() && store.results().finish(run, next);
                // Expose partial timers only after the durable discoveries and clock have committed together.
                Runnable after = sql.sharedLoot() ? store.loot().simulate(next) : () -> {};
                if (settled) store.results().probe(SettlementStore.Cut.BEFORE_COMMIT);
                return new Update(next, after, settled);
            });
            update.committed().run();
            var next = update.run();
            // Only remove the ended actor's listener. A different actor may be active in the same raid.
            subscriptions.values().removeIf(l -> l.key().equals(next.key())
                    && next.scene().body(l.actor()).outcome() != Outcome.ALIVE);
            if (update.settled()) store.results().probe(SettlementStore.Cut.AFTER_COMMIT);
            return next;
        });
    }

    /** One server physics tick. A player's connection never chooses the body. */
    public CompletionStage<FieldRun> drive(Stamp stamp, Map<Session, Point> measured) {
        return drive(stamp, measured, Map.of());
    }

    /** The trusted world adapter may also supply disconnected stand-ins, on the same simulation clock. */
    public CompletionStage<FieldRun> drive(Stamp stamp, Map<Session, Point> measured, Map<UUID, Point> disconnected) {
        var samples = Map.copyOf(measured);
        var proxies = Map.copyOf(disconnected);
        return change(stamp, run -> {
            var positions = new HashMap<UUID, Point>();
            for (var sample : samples.entrySet()) {
                var player = store.player(sample.getKey());
                var actor = admissions.current(player).orElseThrow(() -> reject(FORBIDDEN));
                if (!actor.raid().equals(run.key().raid()) || positions.put(actor.participation(), sample.getValue()) != null)
                    throw reject(FORBIDDEN);
            }
            for (var entry : proxies.entrySet()) {
                UUID id = entry.getKey();
                var owner = sql.find("SELECT player FROM participants WHERE raid=? AND id=?",
                        rs -> AdmissionInventory.uuid(rs, "player"), run.key().raid(), id)
                        .orElseThrow(() -> reject(FORBIDDEN));
                if (store.connection(owner) != null || positions.putIfAbsent(id, entry.getValue()) != null)
                    throw reject(FORBIDDEN);
            }
            return run.drive(positions);
        });
    }

    public CompletionStage<FieldRun> move(Session session, Stamp stamp, Point point) {
        return change(stamp, run -> {
            run.require(RUNNING);
            var player = store.player(session);
            var receipt = admissions.current(player).orElseThrow(() -> reject(FORBIDDEN));
            return run.sample(receipt.participation(), point, 0);
        });
    }

    /** Physics and damage, including an offline body. Only the simulation submits these samples. */
    public CompletionStage<FieldRun> sample(Stamp stamp, UUID participation, Point point, int damage) {
        return change(stamp, run -> run.sample(participation, point, damage));
    }

    public CompletionStage<FieldRun> advance(Stamp stamp, long elapsedMs) {
        return change(stamp, run -> run.advance(elapsedMs));
    }

    public CompletionStage<FieldRun> environment(Stamp stamp, Weather weather, boolean open, boolean broken, boolean take) {
        return change(stamp, run -> {
            if (sql.settles() && take) throw reject(FORBIDDEN);
            return run.change(weather, open, broken, take);
        });
    }

    /** Acknowledge only this trial's terminal body summary. A1 inventory is still held for a later settlement. */
    public CompletionStage<FieldRun> acknowledge(Stamp stamp, UUID participation) {
        return change(stamp, run -> run.acknowledge(participation));
    }

    public CompletionStage<FieldRun> beginCleanup(Stamp stamp) {
        return store.submit(() -> sql.transaction(() -> {
            var run = ledger.current(stamp);
            if (run.phase() != ISOLATED) {
                run.require(SEALED);
                if (!verified(run.key())) throw reject(FIELD_UNVERIFIED);
            }
            return FieldLedger.save(sql, run, run.cleaning());
        }));
    }

    /** A failed reset stays fenced. Only the current attempt can attest that the site is empty. */
    public CompletionStage<FieldRun> finishCleanup(Stamp stamp, boolean clean) {
        return store.submit(() -> {
            var finished = sql.transaction(() -> {
                var run = ledger.current(stamp);
                return FieldLedger.save(sql, run, run.cleaned(clean));
            });
            var key = stamp.key();
            if (clean) verified.put(key.dimension(), key);
            else verified.remove(key.dimension());
            return finished;
        });
    }
}
