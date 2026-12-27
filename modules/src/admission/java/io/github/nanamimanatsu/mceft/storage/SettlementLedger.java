package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.*;
import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.domain.Parent.RootId;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.FieldRun.Body;
import io.github.nanamimanatsu.mceft.storage.Settlement.*;

import java.sql.SQLException;
import java.util.*;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.reject;
import static io.github.nanamimanatsu.mceft.storage.AdmissionInventory.uuid;
import static io.github.nanamimanatsu.mceft.storage.Settlement.Fate.*;

/** Consumes a live carried root exactly once. Historical rows describe items but never create instances. */
final class SettlementLedger {
    private final AdmissionSql sql;
    private final AdmissionInventory inventory;
    private final LootLedger loot;

    SettlementLedger(AdmissionSql sql, AdmissionLedger ledger) {
        this.sql = sql;
        inventory = ledger.inventory;
        loot = ledger.loot;
    }

    void enter(Receipt r, Stock all) throws SQLException {
        for (var e : all.entries()) {
            sql.update("INSERT INTO pmc_entry VALUES(?,?,?,?)", r.participation(), e.item().id().value(),
                    e.item().version(), e.placement().parent().equals(r.carried()) ? 1 : 0);
        }
    }

    int experience(UUID actor) throws SQLException {
        return sql.integer("SELECT coalesce(sum(points),0) FROM experience WHERE actor=?", actor);
    }

    Optional<Result> result(UUID actor) throws SQLException {
        return sql.find("""
                SELECT r.*,p.raid FROM pmc_results r JOIN participants p ON p.id=r.actor WHERE r.actor=?
                """, rs -> new Result(uuid(rs, "receipt"), uuid(rs, "raid"), actor,
                Grade.valueOf(rs.getString("grade")), rs.getLong("completed"), rs.getInt("experience"),
                rs.getLong("equipment")), actor);
    }

    void collect(Receipt r, UUID sample) throws SQLException {
        var safe = sql.find("SELECT id FROM items WHERE root=? AND place='secure'",
                rs -> new ItemId(uuid(rs, "id")), r.carried().value()).orElseThrow(() -> reject(FORBIDDEN));
        long before = inventory.version(r.carried());
        if (sql.integer("SELECT count(*) FROM items WHERE parent=? AND place='main' AND x=1 AND y=0",
                safe.value()) != 0) throw reject(SLOT_OCCUPIED);
        // The isolated fixture uses exactly one 1x1 bead and a reserved cell in the trial secure case.
        sql.update("""
                INSERT INTO items(id,template,revision,quantity,remaining,durability,version,found,parent,place,x,y,rotation)
                VALUES (?,'mceft:ceramic_bead',1,1,0,0,0,1,?,'main',1,0,'NORMAL')
                """, sample, safe.value());
        sql.update("INSERT INTO field_pickups VALUES(?,?,?,?)", r.raid(), r.participation(), sample, before);
        sql.update("INSERT INTO loot_known VALUES(?,?,?,0)", r.participation(), safe.value(), sample);
        sql.update("UPDATE items SET version=version+1 WHERE id=?", safe.value());
        loot.bump(r.carried(), before);
    }

    private FieldRun run(Receipt r) throws SQLException {
        return sql.one("SELECT * FROM field_runs WHERE raid=?", FieldLedger::read, r.raid());
    }

    private static Fate fate(Grade grade, Entry direct) {
        if (grade == Grade.SURVIVED || grade == Grade.RUN_THROUGH) return CARRIED_OUT;
        if (direct.placement().position().equals(new Placement.Slot("secure"))) return PROTECTED;
        return grade == Grade.DEAD ? ON_BODY : LOST;
    }

    private static Map<ItemId, Fate> disposition(Stock all, Grade grade) {
        var byId = new HashMap<ItemId, Entry>();
        var fates = new HashMap<ItemId, Fate>();
        for (var e : all.entries()) byId.put(e.item().id(), e);
        // The admission audit has already checked that the parent graph is rooted and acyclic.
        for (var e : all.entries()) {
            var root = e;
            while (root.placement().parent() instanceof ItemId id) root = byId.get(id);
            fates.put(e.item().id(), fate(grade, root));
        }
        return fates;
    }

    void finish(Receipt r, Member member, Body body, long at, Runnable moved) throws SQLException {
        var profile = inventory.profile(member.player());
        var all = inventory.stock(r.carried(), profile.slots());
        long gear = Math.incrementExact(member.equipmentVersion());
        int xp = experience(r.participation());
        var grade = Settlement.grade(body.outcome(), at, xp);
        var fates = disposition(all, grade);
        sql.update("INSERT INTO pmc_results VALUES(?,?,?,?,?,?)", r.participation(), UUID.randomUUID(),
                grade.name(), at, xp, Math.incrementExact(gear));
        for (var e : all.entries()) {
            var item = e.item();
            var fate = fates.get(item.id());
            sql.update("INSERT INTO pmc_items VALUES(?,?,?,?)", r.participation(), item.id().value(),
                    item.version(), fate.name());
            if (fate == LOST) continue; // An inaccessible closed root, never a searchable body.
            boolean direct = e.placement().parent().equals(r.carried());
            if (fate == ON_BODY) {
                if (direct) {
                    var move = new Loot.Move(UUID.randomUUID(), run(r).key(), Loot.Direction.DROP,
                            item.id(), item.version(), inventory.version(r.carried()), inventory.version(r.ground()));
                    loot.transfer(r, move, body.position(), ((Placement.Slot) e.placement().position()).name(), () -> {});
                }
                continue;
            }
            boolean strip = e.foundInRaid() && grade != Grade.SURVIVED;
            if (!direct && !strip) continue;
            if (sql.update("UPDATE items SET root=?,found=?,version=? WHERE id=? AND version=?",
                    direct ? profile.equipment().value() : null, e.foundInRaid() && !strip ? 1 : 0,
                    Math.incrementExact(item.version()), item.id().value(), item.version()) != 1) throw reject(VERSION_CHANGED);
        }
        moved.run();
        loot.bump(profile.equipment(), gear);
        loot.bump(r.carried(), inventory.version(r.carried()));
        if (sql.update("UPDATE participants SET active=0 WHERE id=? AND active=1", r.participation()) != 1) {
            throw new SQLException("Participation was already settled");
        }
    }

    int audit(Member member, Receipt r, Set<RootId> roots) throws SQLException {
        var field = run(r);
        var actor = r.participation();
        var body = field.scene().body(actor);
        boolean active = sql.integer("SELECT active FROM participants WHERE id=?", actor) == 1;
        var saved = result(actor);
        if (active != (body.outcome() == FieldRun.Outcome.ALIVE) || active == body.recorded()
                || active == saved.isPresent()) throw new SQLException("Inconsistent body and result");
        if (active) return 0;
        var frozen = saved.orElseThrow();
        if (frozen.experience() != experience(actor) || frozen.completedMs() > field.scene().elapsedMs()
                || frozen.grade() != Settlement.grade(body.outcome(), frozen.completedMs(), frozen.experience())
                || (body.outcome() == FieldRun.Outcome.EXTRACTED || body.outcome() == FieldRun.Outcome.MAINTENANCE_EXIT)
                    && frozen.completedMs() != field.completionMs(body)
                || frozen.equipmentVersion() != member.equipmentVersion() + 2) {
            throw new SQLException("Inconsistent outcome");
        }
        if (!roots.add(r.carried())) throw new SQLException("Repeated terminal root");
        var stock = inventory.stock(r.carried(), inventory.profile(member.player()).slots());
        var lost = new HashSet<>(sql.list("SELECT item FROM pmc_items WHERE actor=? AND fate='LOST'",
                rs -> new ItemId(uuid(rs, "item")), actor));
        if (stock.entries().size() != lost.size() || !lost.isEmpty() && frozen.grade() != Grade.MISSING) {
            throw new SQLException("Unexpected terminal items");
        }
        for (var e : stock.entries()) {
            if (!lost.contains(e.item().id()) || e.placement().position().equals(new Placement.Slot("secure"))) {
                throw new SQLException("Invalid lost item");
            }
        }
        if (!lost.isEmpty()) {
            var root = new InventoryRoot(stock.id(), new InventoryRoot.Ground(r.raid()), stock.layout(), stock.version());
            new InventorySnapshot(List.of(), List.of(), List.of(root), stock.entries().stream().map(Entry::item).toList(),
                    stock.entries().stream().map(Entry::placement).toList());
        }
        return lost.size();
    }

    void auditCensus(UUID raid, RootId ground) throws SQLException {
        var scene = sql.one("SELECT * FROM field_runs WHERE raid=?", FieldLedger::read, raid).scene();
        var marker = sql.find("SELECT item FROM field_pickups WHERE raid=?", rs -> uuid(rs, "item"), raid);
        if (scene.taken() != marker.isPresent() || marker.isPresent() && !marker.get().equals(scene.loot())) {
            throw new SQLException("Field pickup mismatch");
        }
        var arrived = sql.list("""
                SELECT e.item FROM pmc_entry e JOIN participants p ON e.actor=p.id WHERE p.raid=?
                UNION ALL SELECT item FROM field_pickups WHERE raid=?
                """, rs -> uuid(rs, "item"), raid, raid);
        // Count each item once. A death is not an exit for the items still on the corpse.
        var accounted = sql.list("""
                WITH RECURSIVE visible(id) AS (
                    SELECT id FROM items WHERE root=? OR root IN
                        (SELECT carried FROM participants WHERE raid=? AND active=1)
                    UNION SELECT i.id FROM items i JOIN visible v ON i.parent=v.id
                )
                SELECT id FROM visible UNION ALL
                SELECT f.item FROM pmc_items f JOIN participants p ON f.actor=p.id
                WHERE p.raid=? AND f.fate<>'ON_BODY'
                """, rs -> uuid(rs, "id"), ground.value(), raid, raid);
        if (sql.scav()) accounted.addAll(sql.list("""
                SELECT f.item FROM scav_items f JOIN participants p ON f.actor=p.id
                WHERE p.raid=? AND f.fate<>'ON_BODY'
                """, rs -> uuid(rs, "item"), raid));
        if (sql.insured()) accounted.addAll(sql.list("SELECT item FROM field_archive WHERE raid=?",
                rs -> uuid(rs, "item"), raid));
        var expected = new HashSet<>(arrived);
        if (arrived.size() != expected.size() || accounted.size() != expected.size()
                || !expected.equals(new HashSet<>(accounted))) throw new SQLException("Raid item census mismatch");
    }

    void auditEquipment(UUID player) throws SQLException {
        Long expected = null;
        boolean ended = true;
        for (var run : sql.list("""
                SELECT f.* FROM field_runs f JOIN participants p ON p.raid=f.raid
                WHERE p.player=?
                """ + (sql.scav() ? " AND p.scav=0" : "") + " ORDER BY p.rowid", FieldLedger::read, player)) {
            var member = run.plan().leader().player().equals(player) ? run.plan().leader() : run.plan().partner();
            if (!ended || expected != null && expected != member.equipmentVersion()) {
                throw new SQLException("Equipment version history gap");
            }
            ended = run.scene().bodies().get(member.equals(run.plan().leader()) ? 0 : 1).recorded();
            expected = Math.addExact(member.equipmentVersion(), ended ? 2 : 1);
        }
        if (expected != null && expected != inventory.version(inventory.profile(player).equipment())) {
            throw new SQLException("Equipment version mismatch");
        }
    }
}
