package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;
import io.github.nanamimanatsu.mceft.storage.Settlement.Reply;

import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.reject;

/** Automatic settlement, with no player command for choosing an outcome, a clock, a reward or an owner. */
public final class SettlementStore {
    enum Cut { MOVED_ITEMS, FIRST_RESULT, BEFORE_COMMIT, AFTER_COMMIT }

    private final AdmissionStore store;
    private final AdmissionSql sql;
    private final AdmissionLedger admissions;
    private final SettlementLedger ledger;
    private Consumer<Cut> instrument = ignored -> {};

    SettlementStore(AdmissionStore store, AdmissionSql sql, AdmissionLedger admissions) {
        this.store = store;
        this.sql = sql;
        this.admissions = admissions;
        this.ledger = admissions.settlements;
    }

    void instrument(Consumer<Cut> listener) { instrument = Objects.requireNonNull(listener); }
    void probe(Cut cut) { instrument.accept(cut); }

    /** Re-reading a completed participation is safe after site recycling and while playing a later raid. */
    public CompletionStage<Optional<Reply>> read(Session session, UUID correlation, UUID actor) {
        return store.submit(() -> {
            var player = store.player(session);
            if (sql.integer("SELECT count(*) FROM participants WHERE id=? AND player=?", actor, player) != 1) {
                throw reject(FORBIDDEN);
            }
            return ledger.result(actor).map(value -> new Reply(Objects.requireNonNull(correlation), value));
        });
    }

    /** Host-only action completion. Values are earned experience, not a proposed total from a player. */
    public CompletionStage<Integer> earned(Stamp stamp, UUID actor, UUID event, int points) {
        return store.submit(() -> sql.transaction(() -> {
            var run = store.fields().checked(stamp);
            run.require(Phase.RUNNING);
            if (run.scene().body(actor).outcome() != Outcome.ALIVE) throw reject(FORBIDDEN);
            if (points <= 0) throw new IllegalArgumentException("Invalid experience");
            sql.update("INSERT INTO experience VALUES(?,?,?) ON CONFLICT(event) DO NOTHING", event, actor, points);
            if (sql.integer("SELECT count(*) FROM experience WHERE event=? AND actor=? AND points=?",
                    event, actor, points) != 1) throw reject(REQUEST_CONFLICT);
            return ledger.experience(actor);
        }));
    }

    /** Claim the depot's single sample into the secure case. No arbitrary spawning or client-supplied IDs. */
    public CompletionStage<FieldRun> collectSample(Session session, Stamp stamp) {
        return store.fields().change(stamp, run -> {
            run.require(Phase.RUNNING);
            var r = admissions.current(store.player(session)).orElseThrow(() -> reject(FORBIDDEN));
            var body = run.scene().body(r.participation());
            var marker = FieldTemplate.DEPOT.layout().markers("loot").getFirst().box();
            var point = new Point(marker.x0() + 0.5, marker.y0(), marker.z0() + 0.5);
            if (body.outcome() != Outcome.ALIVE || !Loot.reachable(body.position(), point, run.scene().open())) {
                throw reject(FORBIDDEN);
            }
            var scene = run.scene();
            var next = run.change(scene.weather(), scene.open(), scene.broken(), true);
            ledger.collect(r, scene.loot());
            return next;
        });
    }

    /** Called by the field writer after the sample, inside the transaction that saves the authoritative scene. */
    boolean finish(FieldRun before, FieldRun next) throws SQLException {
        boolean changed = false;
        for (int i = 0; i < 2; i++) {
            var body = next.scene().bodies().get(i);
            if (before.scene().bodies().get(i).outcome() != Outcome.ALIVE || body.outcome() == Outcome.ALIVE) continue;
            var member = next.plan().members().get(i);
            var receipt = admissions.current(member.player()).orElseThrow(() -> new SQLException("Inactive body"));
            if (!body.participation().equals(receipt.participation())) throw new SQLException("Wrong active body");
            ledger.finish(receipt, member, body, next.completionMs(body), () -> probe(Cut.MOVED_ITEMS));
            if (sql.insured()) admissions.insurance.finish(body.participation());
            if (!changed) probe(Cut.FIRST_RESULT);
            changed = true;
        }
        if (sql.scav() && next.scene().bodies().size() > 2) {
            var scav = next.scene().bodies().get(2);
            if (before.scene().bodies().get(2).outcome() == Outcome.ALIVE && scav.outcome() != Outcome.ALIVE) {
                store.scavs().finish(next, scav);
                changed = true;
            }
        }
        if (sql.insured() && before.phase() == FieldRun.Phase.RUNNING && next.phase() == FieldRun.Phase.SEALED) {
            store.insurance().seal(next.key().raid());
            changed = true;
        }
        if (changed || before.scene().taken() != next.scene().taken()) admissions.audit();
        return changed;
    }
}
