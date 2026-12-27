package io.github.nanamimanatsu.mceft.storage;

import com.google.gson.Gson;
import io.github.nanamimanatsu.mceft.storage.Admission.Plan;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.reject;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Phase.*;
import static io.github.nanamimanatsu.mceft.storage.FieldTemplate.*;

/** All reads and transitions run on the admission writer. Keep the world check separate from the SQL commit. */
final class FieldLedger {
    private static final Gson JSON = new Gson();
    private final AdmissionSql sql;

    static void pin(AdmissionSql sql) throws SQLException {
        sql.update("INSERT INTO field_template VALUES(1,?)", JSON.toJson(DEPOT));
        for (String site : SITES) sql.update("INSERT INTO field_sites VALUES (?,0)", site);
    }

    FieldLedger(AdmissionSql sql, AdmissionLedger admissions) throws SQLException {
        this.sql = sql;
        var template = sql.one("SELECT definition FROM field_template WHERE singleton=1", rs -> rs.getString(1));
        if (!DEPOT.equals(JSON.fromJson(template, FieldTemplate.class))) throw new SQLException("Field revision changed");
        var latest = new HashMap<String, FieldRun>();
        int committed = 0;
        for (var run : sql.list("SELECT * FROM field_runs ORDER BY site,batch", FieldLedger::read)) {
            var site = run.key().dimension();
            var previous = latest.getOrDefault(site, FieldRun.vacant(site));
            if (!previous.available() || run.key().batch() != Math.incrementExact(previous.key().batch())) {
                throw new SQLException("Invalid field history");
            }
            latest.put(site, run);
            // Validate the roster against both durable receipts, including retired batches.
            if (run.scene() != null) {
                if (!sql.scav() && run.scene().bodies().size() != 2) throw new SQLException("Unexpected third actor");
                for (int i = 0; i < 2; i++) {
                    var member = run.plan().members().get(i);
                    var receipt = admissions.result(member.player(), run.plan()).orElseThrow();
                    if (!receipt.raid().equals(run.key().raid())
                            || !receipt.participation().equals(run.scene().bodies().get(i).participation())) {
                        throw new SQLException("Field and admission disagree");
                    }
                }
                committed++;
            } else if (run.phase() == PREPARING) {
                if (sql.integer("SELECT count(*) FROM admissions WHERE request=?", run.plan().request()) != 0) {
                    throw new SQLException("Preparation already decided");
                }
            } else if (sql.integer("SELECT count(*) FROM admissions WHERE request=? AND raid IS NULL AND plan=?",
                    run.plan().request(), JSON.toJson(run.plan())) != 1) {
                throw new SQLException("Missing cancellation");
            }
        }
        if (committed != sql.integer("SELECT count(*) FROM admissions WHERE raid IS NOT NULL")) {
            throw new SQLException("Missing field assignment");
        }
        if (sql.integer("SELECT count(*) FROM field_sites") != SITES.size()) throw new SQLException("Wrong field pool");
        for (String site : SITES) {
            long batch = sql.one("SELECT batch FROM field_sites WHERE site=?", rs -> rs.getLong(1), site);
            if (batch != latest.getOrDefault(site, FieldRun.vacant(site)).key().batch()) {
                throw new SQLException("Incomplete field history");
            }
        }
        // A crash drops both connections and readiness. Never reassign the slot before physical cleanup.
        for (var run : latest.values()) {
            if (run.phase() == PREPARING) admissions.cancel(run.plan(), true, run);
        }
    }

    static FieldRun read(ResultSet rs) throws SQLException {
        FieldRun run = JSON.fromJson(rs.getString("snapshot"), FieldRun.class);
        if (!run.key().dimension().equals(rs.getString("site")) || run.key().batch() != rs.getLong("batch")
                || !run.key().raid().toString().equals(rs.getString("raid"))
                || !run.plan().request().toString().equals(rs.getString("request"))
                || run.stamp().sequence() != rs.getLong("sequence") || (rs.getInt("retired") == 1) != run.available()) {
            throw new SQLException("Field index and snapshot disagree");
        }
        return run;
    }

    FieldRun latest(String site) throws SQLException {
        return sql.find("SELECT * FROM field_runs WHERE site=? ORDER BY batch DESC LIMIT 1",
                FieldLedger::read, site).orElseGet(() -> FieldRun.vacant(site));
    }

    Optional<FieldRun> assignment(Plan plan) throws SQLException {
        var found = sql.find("SELECT * FROM field_runs WHERE request=?", FieldLedger::read, plan.request());
        if (found.isPresent() && !found.get().plan().equals(plan)) throw reject(REQUEST_CONFLICT);
        return found;
    }

    FieldRun lookup(UUID raid) throws SQLException {
        return sql.one("SELECT * FROM field_runs WHERE raid=?", FieldLedger::read, raid);
    }

    FieldRun current(Stamp stamp) throws SQLException {
        var run = latest(stamp.key().dimension());
        if (!run.stamp().equals(stamp)) throw reject(STALE_FIELD);
        return run;
    }

    FieldRun allocate(FieldRun site, Plan plan) throws SQLException {
        var next = site.reserve(plan);
        if (sql.update("UPDATE field_sites SET batch=? WHERE site=? AND batch=?",
                next.key().batch(), site.key().dimension(), site.key().batch()) != 1) throw reject(STALE_FIELD);
        sql.update("INSERT INTO field_runs(site,batch,raid,request,sequence,retired,snapshot) VALUES(?,?,?,?,0,0,?)",
                next.key().dimension(), next.key().batch(), next.key().raid(), plan.request(), JSON.toJson(next));
        return next;
    }

    /** Also called inside A1's team admission/cancellation transaction. */
    static FieldRun save(AdmissionSql sql, FieldRun before, FieldRun next) throws SQLException {
        if (before == next) return before;
        if (before.available() || !before.key().equals(next.key())
                || next.stamp().sequence() != Math.incrementExact(before.stamp().sequence())
                || sql.update("""
                        UPDATE field_runs SET sequence=?, retired=?, snapshot=?
                        WHERE site=? AND batch=? AND raid=? AND sequence=? AND retired=0
                        """, next.stamp().sequence(), next.available() ? 1 : 0, JSON.toJson(next),
                        before.key().dimension(), before.key().batch(), before.key().raid(), before.stamp().sequence()) != 1) {
            throw reject(STALE_FIELD);
        }
        return next;
    }
}
