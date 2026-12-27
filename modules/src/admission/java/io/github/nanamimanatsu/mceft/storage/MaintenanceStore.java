package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;
import io.github.nanamimanatsu.mceft.storage.Maintenance.*;

import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.reject;
import static io.github.nanamimanatsu.mceft.storage.AdmissionInventory.uuid;

/** Host-only coordinator for planned shutdown. Abrupt process loss never calls announce. */
public final class MaintenanceStore {
    enum Cut { CANCELLED, FIRST_TARGET, SEALED_NOTICE, COMMITTED }
    private final AdmissionStore store;
    private final AdmissionSql sql;
    private final AdmissionLedger admissions;
    private final Map<UUID, Warning> warnings = new HashMap<>();
    private Consumer<Cut> probe = cut -> {};

    MaintenanceStore(AdmissionStore store, AdmissionSql sql, AdmissionLedger admissions) {
        this.store = store;
        this.sql = sql;
        this.admissions = admissions;
    }

    void instrument(Consumer<Cut> hook) { probe = Objects.requireNonNull(hook); }
    void disconnect(UUID player) { warnings.remove(player); }

    static Clock clock(AdmissionSql sql) throws SQLException {
        long duration = sql.find("SELECT duration FROM maintenance_config", r -> r.getLong(1))
                .orElse(FieldTemplate.DEPOT.durationMs());
        return new Clock(duration, null, null);
    }

    /** Override the duration of the short route before any reservations. Pin the value for this trial file. */
    public CompletionStage<Void> configure(long durationMs) {
        return store.submit(() -> sql.transaction(() -> {
            if (durationMs <= 0) throw new IllegalArgumentException("Invalid duration");
            if (sql.integer("SELECT count(*) FROM field_runs") == 0) {
                sql.update("INSERT INTO maintenance_config VALUES(1,?) ON CONFLICT DO NOTHING", durationMs);
            }
            if (clock(sql).durationMs() != durationMs) throw reject(WRONG_TEMPLATE);
            return null;
        }));
    }

    static void requireOpen(AdmissionSql sql) throws SQLException {
        if (sql.integer("SELECT count(*) FROM maintenance_windows WHERE lifted=0") != 0) throw reject(MAINTENANCE);
    }

    private Window window(UUID notice) throws SQLException {
        var lifted = sql.find("SELECT lifted FROM maintenance_windows WHERE notice=?", r -> r.getBoolean(1), notice)
                .orElseThrow(() -> reject(NOT_READY));
        return new Window(notice, lifted, sql.list("""
                SELECT * FROM maintenance_targets WHERE notice=? ORDER BY raid
                """, r -> new Target(uuid(r, "raid"), r.getLong("announced"), r.getLong("deadline")), notice));
    }

    private static Optional<UUID> current(AdmissionSql sql) throws SQLException {
        return sql.find("SELECT notice FROM maintenance_windows WHERE lifted=0", r -> uuid(r, "notice"));
    }

    public CompletionStage<Optional<Window>> active() {
        return store.submit(() -> {
            var id = current(sql);
            return id.isEmpty() ? Optional.empty() : Optional.of(window(id.get()));
        });
    }

    /** Freeze the queue and all clocks together or neither. Previously paid results remain readable. */
    public CompletionStage<Window> announce(UUID notice) {
        Objects.requireNonNull(notice);
        return store.submit(() -> {
            if (sql.integer("SELECT count(*) FROM maintenance_windows WHERE notice=?", notice) != 0) return window(notice);
            requireOpen(sql);
            var result = sql.transaction(() -> {
                sql.update("INSERT INTO maintenance_windows VALUES(?,0)", notice);
                for (var team : store.pendingTeams()) {
                    admissions.cancelInTransaction(team, true, store.fields().pending(team));
                }
                probe.accept(Cut.CANCELLED);
                boolean first = true;
                for (var run : sql.list("SELECT * FROM field_runs WHERE retired=0 ORDER BY site", FieldLedger::read)) {
                    if (run.phase() == Phase.PREPARING) throw new SQLException("Reservation was not cancelled");
                    if (run.phase() != Phase.RUNNING) continue;
                    var next = FieldLedger.save(sql, run, run.announce(notice));
                    sql.update("INSERT INTO maintenance_targets VALUES(?,?,?,?)", run.key().raid(), notice,
                            run.scene().elapsedMs(), next.deadlineMs());
                    if (first) probe.accept(Cut.FIRST_TARGET);
                    first = false;
                }
                admissions.audit();
                probe.accept(Cut.SEALED_NOTICE);
                return window(notice);
            });
            store.clearTeams();
            probe.accept(Cut.COMMITTED);
            return result;
        });
    }

    /** Host explicitly reopens after all targeted scenes have sealed. Physical cleanup remains a second gate. */
    public CompletionStage<Window> reopen(UUID notice) {
        return store.submit(() -> sql.transaction(() -> {
            var w = window(Objects.requireNonNull(notice));
            if (w.lifted()) return w;
            for (var t : w.targets()) {
                var field = sql.one("SELECT * FROM field_runs WHERE raid=?", FieldLedger::read, t.raid());
                if (field.phase() == Phase.RUNNING) throw reject(FIELD_BUSY);
            }
            sql.update("UPDATE maintenance_windows SET lifted=1 WHERE notice=?", notice);
            audit(sql);
            return window(notice);
        }));
    }

    private UUID checked(Session session, Key key, UUID actor) throws SQLException {
        var player = store.player(session);
        var receipt = admissions.current(player).orElseThrow(() -> reject(FORBIDDEN));
        if (!key.raid().equals(receipt.raid()) || !actor.equals(receipt.participation())) throw reject(FORBIDDEN);
        return player;
    }

    public CompletionStage<Warning> warn(Session session, Key key, UUID actor) {
        return store.submit(() -> {
            var run = store.fields().live(key);
            var player = checked(session, key, actor);
            if (run.scene().body(actor).outcome() != Outcome.ALIVE) throw reject(FORBIDDEN);
            var warning = new Warning(UUID.randomUUID(), key, actor);
            warnings.put(player, warning);
            return warning;
        });
    }

    public CompletionStage<Void> cancel(Session session, Warning warning) {
        return store.submit(() -> {
            warnings.remove(store.player(session), warning);
            return null;
        });
    }

    private UUID verify(Confirm confirm, Key key) throws SQLException {
        var warning = confirm.warning();
        UUID player = checked(confirm.session(), key, warning.actor());
        if (!key.equals(warning.key()) || !warning.equals(warnings.get(player))) throw reject(CONFIRM_REQUIRED);
        return warning.actor();
    }

    public CompletionStage<FieldRun> abandon(Stamp stamp, Confirm confirmation) {
        return store.fields().change(stamp, run -> run.advance(run.scene().elapsedMs(),
                Map.of(), Set.of(verify(confirmation, run.key()))));
    }

    /** Host supplies only events effective at this instant, after validating individual client inputs. */
    public CompletionStage<FieldRun> advance(Stamp stamp, long elapsedMs, Map<UUID, Integer> damage, List<Confirm> leaving) {
        var hits = Map.copyOf(damage);
        var requests = List.copyOf(leaving);
        return store.fields().change(stamp, run -> {
            var confirmed = new HashSet<UUID>();
            for (var request : requests) confirmed.add(verify(request, run.key()));
            return run.advance(elapsedMs, hits, confirmed);
        });
    }

    /** The empty exit on an automatic extraction prevents granting a named-exit objective. */
    public CompletionStage<Optional<Finish>> finish(Session session, UUID actor) {
        return store.submit(() -> {
            UUID player = store.player(session);
            UUID raid = sql.find("SELECT raid FROM participants WHERE id=? AND player=?",
                    r -> uuid(r, "raid"), actor, player).orElseThrow(() -> reject(FORBIDDEN));
            var run = sql.one("SELECT * FROM field_runs WHERE raid=?", FieldLedger::read, raid);
            var body = run.scene().body(actor);
            if (!body.recorded()) return Optional.empty();
            long at = sql.one("""
                    SELECT completed FROM pmc_results WHERE actor=? UNION ALL
                    SELECT completed FROM scav_results WHERE actor=?
                    """, r -> r.getLong(1), actor, actor);
            return Optional.of(new Finish(actor, body.outcome(), body.outcome() == Outcome.EXTRACTED ? run.exit() : null, at));
        });
    }

    static void audit(AdmissionSql sql) throws SQLException {
        var current = current(sql);
        var duration = clock(sql).durationMs();
        int count = 0;
        for (var run : sql.list("SELECT * FROM field_runs", FieldLedger::read)) {
            if (run.scene() == null) {
                if (current.isPresent() && run.phase() == Phase.PREPARING) throw new SQLException("Pending entry in drain");
                continue;
            }
            if (run.clock() == null || run.clock().durationMs() != duration
                    || run.phase() == Phase.RUNNING && !Objects.equals(current.orElse(null), run.clock().notice())) {
                throw new SQLException("Raid clock and maintenance disagree");
            }
            if (run.maintenance()) {
                if (sql.integer("""
                        SELECT count(*) FROM maintenance_targets WHERE raid=? AND notice=? AND announced=? AND deadline=?
                        """, run.key().raid(), run.clock().notice(), run.clock().announcedMs(), run.deadlineMs()) != 1) {
                    throw new SQLException("Missing or changed shutdown notice");
                }
                count++;
            }
        }
        if (count != sql.integer("SELECT count(*) FROM maintenance_targets")) throw new SQLException("Orphan shutdown notice");
    }
}
