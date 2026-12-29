package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.Insurance.*;

import java.sql.SQLException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.random.RandomGenerator;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.reject;

/** Host-only facade. Time, funding, loyalty, objective completion and map rules are not packet fields. */
public final class InsuranceStore {
    enum Cut { CHARGED, COVERED, BURIED, ARCHIVED, SEALED, SENT, MOVED, CLAIMED, COMMITTED }
    private final AdmissionStore store;
    private final AdmissionSql sql;
    private final AdmissionLedger admissions;
    private final InsuranceLedger ledger;
    private LongSupplier clock = () -> Instant.now().getEpochSecond();
    private RandomGenerator rng = RandomGenerator.getDefault();
    private Consumer<Cut> probe = ignored -> {};

    InsuranceStore(AdmissionStore store, AdmissionSql sql, AdmissionLedger admissions) {
        this.store = store;
        this.sql = sql;
        this.admissions = admissions;
        this.ledger = admissions.insurance;
    }

    void instrument(LongSupplier seconds, RandomGenerator random, Consumer<Cut> hook) {
        clock = Objects.requireNonNull(seconds);
        rng = Objects.requireNonNull(random);
        probe = Objects.requireNonNull(hook);
    }

    CompletionStage<Void> priceList(Map<String, Long> values) {
        var prices = Map.copyOf(values);
        return store.submit(() -> {
            ledger.pricing.priceList(prices);
            return null;
        });
    }

    /** Idempotent trial setup. Reopening never funds a participant a second time. */
    public CompletionStage<Void> setup(UUID player, long balance, int tier, boolean allowed) {
        return store.submit(() -> sql.transaction(() -> {
            admissions.requirePlayer(player);
            var map = FieldTemplate.DEPOT.map();
            sql.update("INSERT INTO insurance_rule VALUES(?,?) ON CONFLICT DO NOTHING", map, allowed ? 1 : 0);
            sql.update("INSERT INTO insurance_accounts VALUES(?,?,?) ON CONFLICT DO NOTHING", player, balance, tier);
            if (ledger.pricing.enabled(map) != allowed || sql.integer("""
                    SELECT count(*) FROM insurance_accounts WHERE player=? AND funding=? AND tier=?
                    """, player, balance, tier) != 1) throw reject(REQUEST_CONFLICT);
            return null;
        }));
    }

    private void lobby(UUID player) throws SQLException {
        admissions.scavs.requireClear(player);
        if (admissions.current(player).isPresent()) throw reject(ALREADY_ACTIVE);
        if (store.queued(player)) throw reject(ALREADY_QUEUED);
    }

    public CompletionStage<Long> balance(Session session) {
        return store.submit(() -> ledger.pricing.balance(store.player(session)));
    }

    public CompletionStage<Quote> quote(Session session, Trader trader, List<ItemId> items) {
        var ids = Insurance.selection(items);
        return store.submit(() -> {
            var player = store.player(session);
            lobby(player);
            return ledger.pricing.quote(player, Objects.requireNonNull(trader), ids);
        });
    }

    public CompletionStage<Purchase> buy(Session session, UUID request, Quote quote) {
        return store.submit(() -> sql.transaction(() -> {
            var player = store.player(session);
            var prior = ledger.pricing.prior(player, Objects.requireNonNull(request), quote);
            if (prior.isPresent()) return prior.get();
            lobby(player);
            var purchase = ledger.pricing.buy(player, request, quote, () -> probe.accept(Cut.CHARGED));
            admissions.audit();
            probe.accept(Cut.COVERED);
            return purchase;
        }));
    }

    /** Called by a validated, completed host task. No client-originated "bury" command exists. */
    public CompletionStage<UUID> completedTask(Burial command) {
        return store.submit(() -> sql.transaction(() -> {
            if (!ledger.prior(command)) {
                ledger.bury(command, store.fields().checked(command.stamp()));
                admissions.audit();
                probe.accept(Cut.BURIED);
            }
            return command.event();
        }));
    }

    void seal(UUID raid) throws SQLException {
        ledger.seal(raid, clock.getAsLong(), rng, () -> probe.accept(Cut.ARCHIVED));
        probe.accept(Cut.SEALED);
    }

    /** The host calls on recovery and each mail sweep. Does not require online recipients. */
    public CompletionStage<Integer> deliver() {
        return store.submit(() -> sql.transaction(() -> {
            int delivered = ledger.mail.deliver(clock.getAsLong());
            if (delivered > 0) {
                admissions.audit();
                probe.accept(Cut.SENT);
            }
            return delivered;
        }));
    }

    public CompletionStage<List<Batch>> inbox(Session session) {
        return store.submit(() -> {
            var player = store.player(session);
            lobby(player);
            return ledger.mail.inbox(player, clock.getAsLong());
        });
    }

    public CompletionStage<Mailbox> mailbox(Session session) {
        return store.submit(() -> {
            var player = store.player(session);
            lobby(player);
            return ledger.mail.mailbox(player, clock.getAsLong());
        });
    }

    public CompletionStage<Estimate> preview(Session session, Claim command) {
        return store.submit(() -> {
            var player = store.player(session);
            lobby(player);
            return ledger.mail.preview(player, command, clock.getAsLong());
        });
    }

    public CompletionStage<Scav.Receipt> confirm(Session session, Estimate estimate) {
        return claim(session, estimate.claim(), estimate);
    }

    public CompletionStage<Scav.Receipt> claim(Session session, Claim command) {
        return claim(session, command, null);
    }

    private CompletionStage<Scav.Receipt> claim(Session session, Claim command, Estimate estimate) {
        return store.submit(() -> {
            UUID player = store.player(session);
            var prior = ledger.mail.prior(player, command);
            if (prior.isPresent()) return prior.get();
            var receipt = sql.transaction(() -> {
                lobby(player);
                long now = clock.getAsLong();
                if (estimate != null && !estimate.equals(ledger.mail.preview(player, command, now)))
                    throw reject(VERSION_CHANGED);
                var result = ledger.mail.collect(player, command, now, () -> probe.accept(Cut.MOVED));
                if (estimate != null && (result.moved() != estimate.stored() || result.overflow() != estimate.overflow()))
                    throw new SQLException("Unexpected insurance transfer");
                admissions.audit();
                probe.accept(Cut.CLAIMED);
                return result;
            });
            probe.accept(Cut.COMMITTED);
            return receipt;
        });
    }
}
