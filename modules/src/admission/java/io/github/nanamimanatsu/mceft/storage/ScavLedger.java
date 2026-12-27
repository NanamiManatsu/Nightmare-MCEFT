package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.*;
import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.domain.Parent.RootId;
import io.github.nanamimanatsu.mceft.storage.Admission.Receipt;
import io.github.nanamimanatsu.mceft.storage.Settlement.Fate;
import io.github.nanamimanatsu.mceft.storage.Settlement.Grade;

import java.sql.SQLException;
import java.util.*;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.reject;
import static io.github.nanamimanatsu.mceft.storage.AdmissionInventory.root;
import static io.github.nanamimanatsu.mceft.storage.AdmissionInventory.uuid;

/** Extra participant in an existing scene. No copy of the PMC's inventory or discoveries. */
final class ScavLedger {
    private final AdmissionSql sql;
    private final AdmissionLedger admissions;
    private final AdmissionInventory inventory;
    final HandoffLedger handoffs;

    ScavLedger(AdmissionSql sql, AdmissionLedger admissions) {
        this.sql = sql;
        this.admissions = admissions;
        inventory = admissions.inventory;
        handoffs = new HandoffLedger(sql, inventory, admissions.loot);
    }

    void requireClear(UUID player) throws SQLException {
        if (sql.integer("SELECT count(*) FROM handoffs WHERE player=? AND complete=0", player) != 0) {
            throw reject(TRANSFER_REQUIRED);
        }
    }

    void requireOwner(UUID player, UUID actor) throws SQLException {
        if (sql.integer("SELECT count(*) FROM participants WHERE id=? AND player=? AND scav=1", actor, player) != 1) {
            throw reject(FORBIDDEN);
        }
    }

    private UUID owner(UUID actor) throws SQLException {
        return sql.one("SELECT player FROM participants WHERE id=? AND scav=1", rs -> uuid(rs, "player"), actor);
    }

    Optional<Receipt> previous(UUID player, UUID request) throws SQLException {
        var prior = sql.find("""
                SELECT p.raid,p.id,p.carried,a.ground FROM scav_runs s JOIN participants p ON s.actor=p.id
                JOIN admissions a ON p.raid=a.raid WHERE s.request=?
                """, rs -> new Receipt(request, uuid(rs, "raid"), uuid(rs, "id"), root(rs, "carried"),
                root(rs, "ground")), request);
        if (prior.isPresent()) requireOwner(player, prior.get().participation());
        return prior;
    }

    long ready(UUID player) throws SQLException {
        return sql.one("""
                SELECT coalesce(max(ready),0) FROM scav_results s JOIN participants p ON p.id=s.actor WHERE p.player=?
                """, rs -> rs.getLong(1), player);
    }

    Receipt join(UUID player, UUID request, FieldRun run) throws SQLException {
        var actor = UUID.randomUUID();
        var carried = inventory.createRoot(1);
        sql.update("INSERT INTO participants(id,raid,player,carried,scav) VALUES(?,?,?,?,1)",
                actor, run.key().raid(), player, carried.value());
        sql.update("INSERT INTO scav_runs VALUES(?,?,?)", actor, request, run.scene().elapsedMs());
        // Fixed depot kit, intentionally leaving the backpack slot free. No secure case or PMC gear.
        kit(carried);
        var r = admissions.current(player).orElseThrow();
        var initial = inventory.stock(carried, inventory.profile(player).slots());
        admissions.loot.initial(r, initial);
        admissions.settlements.enter(r, initial);
        FieldLedger.save(sql, run, run.joinScav(actor));
        return r;
    }

    private void kit(RootId carried) throws SQLException {
        for (String key : List.of("field_rig", "ceramic_bead", "flask")) inventory.register("mceft:" + key, 1);
        UUID rig = UUID.randomUUID();
        sql.update("""
                INSERT INTO items(id,template,revision,quantity,remaining,durability,version,found,root,place)
                VALUES (?,'mceft:field_rig',1,1,0,0,0,0,?,'rig')
                """, rig, carried.value());
        for (String pocket : List.of("left", "right", "main")) {
            boolean flask = pocket.equals("main");
            sql.update("""
                    INSERT INTO items(id,template,revision,quantity,remaining,durability,version,found,parent,place,x,y,rotation)
                    VALUES (?,?,1,1,?,?,0,0,?,?,0,0,'NORMAL')
                    """, UUID.randomUUID(), flask ? "mceft:flask" : "mceft:ceramic_bead", flask ? 60 : 0,
                    flask ? 100 : 0, rig, pocket);
        }
    }

    Optional<Scav.Outcome> outcome(UUID actor) throws SQLException {
        return sql.find("SELECT * FROM scav_results WHERE actor=?", rs -> new Scav.Outcome(uuid(rs, "receipt"), actor,
                Grade.valueOf(rs.getString("grade")), rs.getLong("completed"), rs.getInt("experience"),
                rs.getInt("standing"), rs.getLong("ended"), rs.getLong("ready")), actor);
    }

    void finish(FieldRun run, FieldRun.Body body, long now) throws SQLException {
        UUID actor = body.participation(), player = owner(actor);
        var r = admissions.current(player).orElseThrow();
        if (!r.participation().equals(actor) || !r.raid().equals(run.key().raid())) throw reject(FORBIDDEN);
        var all = inventory.stock(r.carried(), inventory.profile(player).slots());
        int xp = admissions.settlements.experience(actor);
        long at = run.completionMs(body);
        var grade = Settlement.grade(body.outcome(), at, xp);
        int previous = sql.find("""
                SELECT s.standing FROM scav_results s JOIN participants p ON p.id=s.actor
                WHERE p.player=? ORDER BY s.rowid DESC LIMIT 1
                """, rs -> rs.getInt(1), player).orElse(0);
        int standing = previous + (grade == Grade.SURVIVED ? 1 : 0);
        long ready = Math.addExact(now, Scav.cooldownSeconds(standing));
        sql.update("INSERT INTO scav_results VALUES(?,?,?,?,?,?,?,?)", actor, UUID.randomUUID(), grade.name(),
                at, xp, standing, now, ready);

        var fate = switch (grade) {
            case DEAD -> Fate.ON_BODY;
            case MISSING -> Fate.LOST;
            default -> Fate.CARRIED_OUT;
        };
        var source = fate == Fate.CARRIED_OUT ? handoffs.create(actor, player, all.entries().isEmpty()) : null;
        for (var e : all.entries()) {
            var item = e.item();
            var id = item.id().value();
            sql.update("INSERT INTO scav_items VALUES(?,?,?,?)", actor, id, item.version(), fate.name());
            boolean direct = e.placement().parent().equals(r.carried());
            if (fate == Fate.ON_BODY && direct) {
                var drop = new Loot.Move(UUID.randomUUID(), run.key(), Loot.Direction.DROP, item.id(), item.version(),
                        inventory.version(r.carried()), inventory.version(r.ground()));
                admissions.loot.transfer(r, drop, body.position(), ((Placement.Slot) e.placement().position()).name(), () -> {});
            }
            if (source == null) continue;
            boolean unmark = grade == Grade.RUN_THROUGH && e.foundInRaid();
            if (direct) {
                if (sql.update("UPDATE items SET root=?,place=?,version=version+1,found=? WHERE id=? AND root=?",
                        source.value(), id.toString(), e.foundInRaid() && !unmark ? 1 : 0, id, r.carried().value()) != 1) {
                    throw new SQLException("Lost handoff item");
                }
            } else if (unmark) sql.update("UPDATE items SET found=0,version=version+1 WHERE id=?", id);
        }
        admissions.loot.bump(r.carried(), inventory.version(r.carried()));
        if (sql.update("UPDATE participants SET active=0 WHERE active=1 AND id=?", actor) != 1) {
            throw new SQLException("Repeated SCAV settlement");
        }
    }

    record Census(int participants, int items) {}

    Census audit(Set<RootId> roots) throws SQLException {
        int extras = 0, items = 0;
        for (var run : sql.list("SELECT * FROM field_runs", FieldLedger::read)) {
            var scene = run.scene();
            if (scene == null || scene.bodies().size() == 2) continue;
            var body = scene.bodies().get(2);
            UUID actor = body.participation();
            if (sql.integer("""
                    SELECT count(*) FROM participants p JOIN scav_runs s ON p.id=s.actor
                    WHERE p.raid=? AND p.id=? AND p.scav=1 AND p.active=? AND s.joined<=?
                    """, run.key().raid(), actor, body.recorded() ? 0 : 1, scene.elapsedMs()) != 1) {
                throw new SQLException("SCAV and scene disagree");
            }
            extras++;
            var outcome = outcome(actor);
            if (body.recorded() != outcome.isPresent() || body.recorded() == (body.outcome() == FieldRun.Outcome.ALIVE)) {
                throw new SQLException("Inconsistent SCAV life");
            }
            if (outcome.isEmpty()) continue;
            var saved = outcome.get();
            boolean survived = body.outcome() == FieldRun.Outcome.EXTRACTED
                    || body.outcome() == FieldRun.Outcome.MAINTENANCE_EXIT;
            if (saved.experience() != admissions.settlements.experience(actor)
                    || saved.completedMs() > scene.elapsedMs()
                    || survived && run.completionMs(body) != saved.completedMs()
                    || saved.grade() != Settlement.grade(body.outcome(), saved.completedMs(), saved.experience())
                    || saved.availableSeconds() - saved.endedSeconds() != Scav.cooldownSeconds(saved.standing())
                    || sql.integer("SELECT count(*) FROM handoffs WHERE actor=? AND player=?", actor, owner(actor))
                    != (survived ? 1 : 0)) throw new SQLException("Invalid SCAV result");
            var id = sql.one("SELECT carried FROM participants WHERE id=?", rs -> root(rs, "carried"), actor);
            if (!roots.add(id)) throw new SQLException("Shared SCAV root");
            var stock = inventory.stock(id, inventory.profile(owner(actor)).slots());
            var lost = new HashSet<>(sql.list("SELECT item FROM scav_items WHERE actor=? AND fate='LOST'",
                    rs -> new ItemId(uuid(rs, "item")), actor));
            if (lost.size() != stock.entries().size() || !lost.isEmpty() && saved.grade() != Grade.MISSING
                    || stock.entries().stream().anyMatch(e -> !lost.contains(e.item().id()))) {
                throw new SQLException("Wrong missing SCAV items");
            }
            HandoffLedger.snapshot(stock, run.key().raid());
            items += stock.entries().size();
        }
        if (extras != sql.integer("SELECT count(*) FROM scav_runs")) throw new SQLException("Unbound SCAV");
        return new Census(extras, items + handoffs.audit(roots));
    }
}
