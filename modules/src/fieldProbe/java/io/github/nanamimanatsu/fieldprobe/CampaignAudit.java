package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

import static io.github.nanamimanatsu.fieldprobe.CampaignTeams.*;
import static io.github.nanamimanatsu.fieldprobe.FieldProbe.check;
import static io.github.nanamimanatsu.fieldprobe.TrialTeams.id;

/** Independent read after closing the writer. A passed flag requires the persisted file, not in-memory snapshots. */
final class CampaignAudit {
    private CampaignAudit() {}

    private static void integrity(Connection db) throws SQLException {
        try (var s = db.createStatement(); var rs = s.executeQuery("PRAGMA integrity_check")) {
            check(rs.next() && "ok".equals(rs.getString(1)) && !rs.next(), "SQLite integrity");
        }
        try (var s = db.createStatement(); var rs = s.executeQuery("PRAGMA foreign_key_check")) {
            check(!rs.next(), "foreign key audit");
        }
    }

    static void boundary(Path file, boolean death) throws SQLException {
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + file.toUri() + "?mode=ro")) {
            integrity(db);
            expect(db, 2, "SELECT count(*) FROM field_runs WHERE retired=1");
            expect(db, 4, "SELECT count(*) FROM pmc_results");
            expect(db, 0, "SELECT count(*) FROM participants WHERE active=1");
            expect(db, 1, "SELECT count(*) FROM insurance_orders");
            expect(db, 1, "SELECT count(*) FROM insurance_orders WHERE player=? AND paid=5", id(1));
            expect(db, 1, """
                    SELECT count(*) FROM pmc_results r JOIN participants p ON r.actor=p.id
                    WHERE p.player=? AND r.grade=? AND r.completed=?
                    """, id(1), death ? "DEAD" : "RUN_THROUGH", death ? 5_000 : 10_000);
            expect(db, 2, "SELECT count(*) FROM items WHERE template IN ('mceft:canvas_pack', 'mceft:cell')");
            expect(db, 1, "SELECT count(*) FROM items WHERE id=? AND charge=72 AND template='mceft:cell'", CELL.value());
            expect(db, death ? 1 : 0, "SELECT count(*) FROM return_batches");
            if (death) {
                // The cell alone was insured. Archiving the body separates it from the uninsured pack.
                expect(db, 1, """
                        SELECT count(*) FROM field_archive a JOIN return_batches r ON a.batch=r.batch AND a.raid=r.raid
                        JOIN items i ON i.id=a.item WHERE i.parent IS NULL AND a.item=? AND a.claimed IS NULL
                        AND r.player=? AND r.trader='PRAPOR' AND r.delivered IS NULL
                        """, CELL.value(), id(1));
                expect(db, 1, "SELECT count(*) FROM field_archive WHERE item=? AND batch IS NULL", BAG.value());
                expect(db, 1, "SELECT count(*) FROM field_archive WHERE batch IS NOT NULL");
            } else {
                expect(db, 1, """
                        SELECT count(*) FROM items c JOIN items b ON c.parent=b.id AND c.root IS NULL
                        JOIN profiles p ON b.root=p.equipment WHERE c.id=? AND b.id=? AND p.player=?
                        """, CELL.value(), BAG.value(), id(1));
            }
            expect(db, 2, """
                    SELECT count(*) FROM pmc_items i JOIN participants p ON i.actor=p.id
                    WHERE p.player=? AND i.item IN (?,?) AND i.fate=?
                    """, id(1), BAG.value(), CELL.value(), death ? "ON_BODY" : "CARRIED_OUT");
            LogUtils.getLogger().info("Boundary SQLite: 4 PMC results, 0 active, one charge of 5, pack/cell 1/1, death={}", death);
        }
    }

    static void inspect(Path file, boolean rescue) throws SQLException {
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + file.toUri() + "?mode=ro")) {
            integrity(db);
            expect(db, 3, "SELECT count(*) FROM field_runs WHERE retired=1");
            expect(db, 6, "SELECT count(*) FROM pmc_results");
            expect(db, 0, "SELECT count(*) FROM participants WHERE active=1");
            expect(db, 0, "SELECT count(*) FROM handoffs WHERE complete=0");
            expect(db, rescue ? 1 : 0, "SELECT count(*) FROM scav_results");
            expect(db, rescue ? 1 : 0, "SELECT count(*) FROM return_batches");
            expect(db, rescue ? 1 : 0, "SELECT count(*) FROM insurance_claims");
            expect(db, 1, "SELECT count(*) FROM items WHERE template='mceft:canvas_pack'");
            expect(db, 1, "SELECT count(*) FROM items WHERE template='mceft:cell'");
            expect(db, 1, """
                    SELECT count(*) FROM items WHERE id=? AND parent=? AND charge=72 AND template='mceft:cell'
                    """, CELL.value(), BAG.value());
            expect(db, 1, """
                    SELECT count(*) FROM items i JOIN profiles p ON i.root=CASE WHEN ?=1 THEN p.stash ELSE p.equipment END
                    WHERE p.player=? AND i.id=? AND i.template='mceft:canvas_pack'
                    """, rescue ? 1 : 0, id(rescue ? 2 : 1), BAG.value());
            expect(db, rescue ? 1 : 2, "SELECT count(*) FROM pmc_items WHERE item=? AND fate='CARRIED_OUT'", BAG.value());
            expect(db, rescue ? 1 : 0, "SELECT count(*) FROM scav_items WHERE item=? AND fate='CARRIED_OUT'", BAG.value());
            expect(db, rescue ? 1 : 0, "SELECT count(*) FROM field_archive WHERE item=? AND claimed IS NOT NULL", RIG.value());
            LogUtils.getLogger().info("C6 read-only SQLite: integrity ok, no foreign key errors, three retired raids, six PMC results, no active actors, pack/cell 1/1");
        }
    }

    private static void expect(Connection db, int count, String sql, Object... args) throws SQLException {
        try (var query = db.prepareStatement(sql)) {
            for (int n = 0; n < args.length; n++) query.setObject(n + 1, args[n] instanceof java.util.UUID u ? u.toString() : args[n]);
            try (var rs = query.executeQuery()) {
                check(rs.next() && rs.getInt(1) == count && !rs.next(), "wrong count after shutdown " + sql);
            }
        }
    }
}
