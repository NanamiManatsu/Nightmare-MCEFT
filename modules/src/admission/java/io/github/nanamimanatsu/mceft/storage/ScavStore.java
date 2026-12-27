package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.Scav.*;

import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.reject;

/** The host matches by map and connection. Players cannot nominate a particular corpse or field. */
public final class ScavStore {
    enum Cut { JOINED, FINISHED, MOVED, LOGGED, COMMITTED, PAID }
    private record Offer(Command command, Confirmation confirmation) {}

    private final AdmissionStore store;
    private final AdmissionSql sql;
    private final AdmissionLedger admissions;
    private final ScavLedger ledger;
    private final HandoffLedger handoffs;
    private final Map<UUID, Offer> offers = new HashMap<>();
    private LongSupplier clock = () -> Instant.now().getEpochSecond();
    private Consumer<Cut> probe = cut -> {};

    ScavStore(AdmissionStore store, AdmissionSql sql, AdmissionLedger admissions) {
        this.store = store;
        this.sql = sql;
        this.admissions = admissions;
        this.ledger = admissions.scavs;
        this.handoffs = ledger.handoffs;
    }

    void instrument(LongSupplier nowSeconds, Consumer<Cut> listener) {
        clock = Objects.requireNonNull(nowSeconds);
        probe = Objects.requireNonNull(listener);
    }

    void disconnect(UUID player) { offers.remove(player); }

    /** Empty asks the host to create a new instance. It neither spawns the player nor consumes a life. */
    public CompletionStage<Optional<Admission.Receipt>> match(Session session, UUID request, String map) {
        return store.submit(() -> sql.transaction(() -> {
            UUID player = store.player(session);
            if (!FieldTemplate.DEPOT.map().equals(map)) throw reject(WRONG_TEMPLATE);
            var old = ledger.previous(player, Objects.requireNonNull(request));
            if (old.isPresent()) return old;
            if (sql.scheduled()) MaintenanceStore.requireOpen(sql);
            ledger.requireClear(player);
            if (store.queued(player)) throw reject(ALREADY_QUEUED);
            if (admissions.current(player).isPresent()) throw reject(ALREADY_ACTIVE);
            if (ledger.ready(player) > clock.getAsLong()) throw reject(COOLDOWN);
            var run = store.fields().matchScav(Scav.DEPOT_TRIAL);
            if (run.isEmpty()) return Optional.empty();
            var receipt = ledger.join(player, request, run.get());
            admissions.audit();
            probe.accept(Cut.JOINED);
            return Optional.of(receipt);
        }));
    }

    void finish(FieldRun run, FieldRun.Body body) throws SQLException {
        ledger.finish(run, body, clock.getAsLong());
        probe.accept(Cut.FINISHED);
    }

    public CompletionStage<Optional<Outcome>> result(Session session, UUID actor) {
        return store.submit(() -> {
            ledger.requireOwner(store.player(session), actor);
            return ledger.outcome(actor);
        });
    }

    public CompletionStage<Optional<Panel>> pending(Session session) {
        return store.submit(() -> handoffs.pending(store.player(session)));
    }

    public CompletionStage<Confirmation> preview(Session session, Command command) {
        return store.submit(() -> {
            UUID player = store.player(session);
            if (!command.action().irreversible()) throw reject(FORBIDDEN);
            var quote = handoffs.preview(player, command);
            offers.put(player, new Offer(command, quote));
            return quote;
        });
    }

    public CompletionStage<Void> cancel(Session session, UUID token) {
        return store.submit(() -> {
            offers.computeIfPresent(store.player(session), (player, offer) ->
                    offer.confirmation.token().equals(token) ? null : offer);
            return null;
        });
    }

    public CompletionStage<Receipt> apply(Session session, Command command, UUID token) {
        return store.submit(() -> {
            UUID player = store.player(session);
            var prior = handoffs.previous(player, command);
            if (prior.isPresent()) return prior.get();
            var receipt = sql.transaction(() -> {
                if (command.action().irreversible()) {
                    var offer = offers.get(player);
                    if (offer == null || !offer.command.equals(command) || !offer.confirmation.token().equals(token)) {
                        throw reject(CONFIRM_REQUIRED);
                    }
                }
                var result = handoffs.apply(player, command, clock.getAsLong(), () -> probe.accept(Cut.MOVED));
                admissions.audit();
                probe.accept(Cut.LOGGED);
                return result;
            });
            offers.remove(player);
            probe.accept(Cut.COMMITTED);
            return receipt;
        });
    }

    /** Positive sale proceeds arrive as one timed attachment. The isolated wallet is the sum of claimed rows. */
    public CompletionStage<Optional<Payment>> payment(Session session, UUID actor) {
        return store.submit(() -> {
            ledger.requireOwner(store.player(session), actor);
            return handoffs.payment(actor);
        });
    }

    public CompletionStage<Payment> claim(Session session, UUID actor) {
        return store.submit(() -> sql.transaction(() -> {
            var player = store.player(session);
            ledger.requireOwner(player, actor);
            ledger.requireClear(player);
            if (admissions.current(player).isPresent()) throw reject(ALREADY_ACTIVE);
            var result = handoffs.claim(actor, clock.getAsLong());
            probe.accept(Cut.PAID);
            return result;
        }));
    }

    public CompletionStage<Long> balance(Session session) {
        return store.submit(() -> sql.one("""
                SELECT coalesce(sum(amount),0) FROM scav_payment p JOIN handoffs h ON h.actor=p.actor
                WHERE h.player=? AND p.claimed IS NOT NULL
                """, rs -> rs.getLong(1), store.player(session)));
    }
}
