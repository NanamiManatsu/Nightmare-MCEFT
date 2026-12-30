package io.github.nanamimanatsu.mceft.storage;

import com.google.gson.Gson;
import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.domain.Parent.RootId;
import io.github.nanamimanatsu.mceft.domain.Placement;
import io.github.nanamimanatsu.mceft.storage.Admission.Entry;
import io.github.nanamimanatsu.mceft.storage.Insurance.*;

import java.sql.SQLException;
import java.util.*;
import java.util.random.RandomGenerator;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.reject;
import static io.github.nanamimanatsu.mceft.storage.AdmissionInventory.root;
import static io.github.nanamimanatsu.mceft.storage.AdmissionInventory.uuid;

/** Bind policies at PMC entry. Death never mints a return. The last field transaction retires physical pieces. */
final class InsuranceLedger {
    private static final Gson JSON = new Gson();
    private final AdmissionSql sql;
    private final AdmissionLedger admissions;
    private final AdmissionInventory inventory;
    final InsurancePricing pricing;
    final InsuranceMail mail;

    InsuranceLedger(AdmissionSql sql, AdmissionLedger admissions) {
        this.sql = sql;
        this.admissions = admissions;
        this.inventory = admissions.inventory;
        this.pricing = new InsurancePricing(sql, admissions);
        this.mail = new InsuranceMail(sql, admissions.scavs.handoffs, inventory);
    }

    void open(UUID raid, String map) throws SQLException {
        sql.update("INSERT INTO insured_raids VALUES(?,?,?,NULL)", raid, pricing.enabled(map) ? 1 : 0,
                inventory.createRoot(0).value());
    }

    void enter(UUID player, UUID actor) throws SQLException {
        sql.update("""
                INSERT INTO insured_entry SELECT e.actor,e.item,p.request FROM pmc_entry e
                JOIN policies p ON e.item=p.item WHERE e.actor=? AND p.player=? AND p.ended IS NULL
                """, actor, player);
    }

    void finish(UUID actor) throws SQLException {
        // A returned PMC piece keeps its existing cover. Dropped or lost pieces close this policy once.
        sql.update("""
                UPDATE policies AS p SET ended=? WHERE (p.request,p.item) IN
                    (SELECT request,item FROM insured_entry WHERE actor=?)
                AND p.item NOT IN (SELECT item FROM pmc_items WHERE actor=? AND fate IN ('CARRIED_OUT','PROTECTED'))
                AND p.ended IS NULL
                """, actor, actor, actor);
    }

    boolean prior(Burial command) throws SQLException {
        var prior = sql.find("SELECT command FROM burials WHERE event=?", rs -> rs.getString(1), command.event());
        if (prior.isPresent() && !command.equals(JSON.fromJson(prior.get(), Burial.class))) throw reject(REQUEST_CONFLICT);
        return prior.isPresent();
    }

    private RootId vault(UUID raid) throws SQLException {
        return sql.one("SELECT vault FROM insured_raids WHERE raid=? AND sealed IS NULL", rs -> root(rs, "vault"), raid);
    }

    /** Trusted task completion only. A cancellation, failed timer or ordinary drop never calls this method. */
    void bury(Burial command, FieldRun run) throws SQLException {
        run.require(FieldRun.Phase.RUNNING);
        UUID raid = run.key().raid(), actor = command.actor();
        UUID player = sql.find("SELECT player FROM participants WHERE raid=? AND id=? AND active=1 AND scav=0",
                rs -> uuid(rs, "player"), raid, actor).orElseThrow(() -> reject(FORBIDDEN));
        var r = admissions.current(player).orElseThrow();
        var gear = inventory.stock(r.carried(), inventory.profile(player).slots());
        var tree = new LinkedHashSet<ItemId>();
        var top = gear.entries().stream().filter(e -> e.item().id().equals(command.item())
                && e.placement().parent().equals(r.carried())
                && !e.placement().position().equals(new Placement.Slot("secure")))
                .findFirst().orElseThrow(() -> reject(FORBIDDEN));
        if (top.item().version() != command.version()) throw reject(VERSION_CHANGED);
        tree.add(command.item());
        for (var id : sql.list("""
                WITH RECURSIVE tree(id) AS (SELECT id FROM items WHERE parent=?
                    UNION SELECT i.id FROM items i JOIN tree t ON i.parent=t.id)
                SELECT id FROM tree
                """, rs -> new ItemId(uuid(rs, "id")), command.item().value())) tree.add(id);
        if (tree.size() != command.contents().size() + 1 || command.contents().contains(command.item())
                || new HashSet<>(command.contents()).size() != command.contents().size()
                || !tree.containsAll(command.contents())) throw reject(VERSION_CHANGED);
        sql.update("INSERT INTO burials VALUES(?,?,?,?,?,?)", command.event(), raid, actor, command.item().value(),
                gear.version(), JSON.toJson(command));
        var vault = vault(raid);
        for (var e : gear.entries()) {
            if (tree.contains(e.item().id())) retire(raid, e, vault, command.event(), null);
        }
        admissions.loot.bump(r.carried(), gear.version());
        admissions.loot.bump(vault, inventory.version(vault));
    }

    private record Group(UUID player, Trader trader) {}

    void seal(UUID raid, long now, RandomGenerator random, Runnable archived) throws SQLException {
        var vault = vault(raid);
        var ground = sql.one("SELECT ground FROM admissions WHERE raid=?", rs -> root(rs, "ground"), raid);
        var candidates = new HashMap<ItemId, Group>();
        for (var line : sql.list("""
                SELECT e.item,o.player,o.trader FROM insured_entry e JOIN participants p ON p.id=e.actor
                JOIN insurance_orders o ON o.request=e.request JOIN insured_raids r ON r.raid=p.raid
                WHERE p.raid=? AND r.enabled=1
                """, rs -> Map.entry(new ItemId(uuid(rs, "item")),
                new Group(uuid(rs, "player"), Trader.valueOf(rs.getString("trader")))), raid)) {
            if (candidates.put(line.getKey(), line.getValue()) != null) throw new SQLException("Double insurance");
        }
        var batches = new HashMap<Group, UUID>();
        var pieces = admissions.loot.ground(raid, ground).stock().entries();
        // Any successful PMC/SCAV exit, missing kit, secure case or completed task has already left the ground.
        for (var e : pieces) {
            var group = candidates.get(e.item().id());
            if (group != null && !batches.containsKey(group)) {
                UUID batch = UUID.randomUUID();
                var insurer = group.trader();
                int seconds = random.nextInt(insurer.minimumSeconds, insurer.maximumSeconds + 1);
                sql.update("INSERT INTO return_batches VALUES(?,?,?,?,?,NULL,NULL)", batch, raid,
                        group.player(), insurer.name(), Math.addExact(now, seconds));
                batches.put(group, batch);
            }
            retire(raid, e, vault, null, batches.get(group));
        }
        if (!pieces.isEmpty()) admissions.loot.bump(vault, inventory.version(vault));
        archived.run();
        if (sql.update("UPDATE insured_raids SET sealed=? WHERE raid=? AND sealed IS NULL", now, raid) != 1) {
            throw new SQLException("Invalid insurance seal");
        }
    }

    private void retire(UUID raid, Entry e, RootId vault, UUID event, UUID batch) throws SQLException {
        var id = e.item().id().value();
        sql.update("INSERT INTO field_archive VALUES(?,?,?,?,?,?,NULL)", raid, id, e.item().version(),
                e.placement().parent() instanceof RootId ? 1 : 0, event, batch);
        // Individual escrow slots keep unrelated contents out of a returned container.
        if (sql.update("""
                UPDATE items SET root=?,parent=NULL,place=id,x=NULL,y=NULL,rotation=NULL,version=version+1
                WHERE id=? AND version=?
                """, vault.value(), id, e.item().version()) != 1) throw reject(VERSION_CHANGED);
    }

    int audit(Set<RootId> roots) throws SQLException {
        if (sql.integer("""
                SELECT count(*) FROM insured_entry i JOIN participants p ON p.id=i.actor
                JOIN policies x ON x.request=i.request AND x.item=i.item
                LEFT JOIN pmc_items f ON f.actor=i.actor AND f.item=i.item
                WHERE p.scav=1 OR x.player<>p.player OR
                    ((p.active=0 AND coalesce(f.fate,'') NOT IN ('CARRIED_OUT','PROTECTED'))<>(x.ended IS i.actor))
                """) != 0) throw new SQLException("Invalid policy lifetime");
        if (sql.integer("""
                SELECT count(*) FROM burials b JOIN participants p ON p.id=b.actor
                LEFT JOIN field_archive a ON b.raid=a.raid AND b.item=a.item
                WHERE b.raid<>p.raid OR p.scav=1 OR a.burial IS NOT b.event OR a.direct<>1
                """) != 0) throw new SQLException("Invalid burial receipt");
        pricing.audit();
        mail.audit();
        if (sql.integer("SELECT count(*) FROM insured_raids") !=
                sql.integer("SELECT count(*) FROM admissions WHERE raid IS NOT NULL")) throw new SQLException("Missing rule");
        int count = 0;
        for (var id : sql.list("SELECT raid FROM insured_raids", rs -> uuid(rs, "raid"))) {
            var vault = sql.one("SELECT vault FROM insured_raids WHERE raid=?", rs -> root(rs, "vault"), id);
            if (!roots.add(vault)) throw new SQLException("Shared vault");
            var branch = admissions.scavs.handoffs.slots(vault);
            HandoffLedger.snapshot(branch, id);
            var held = new HashSet<>(sql.list("SELECT item FROM field_archive WHERE raid=? AND claimed IS NULL",
                    rs -> new ItemId(uuid(rs, "item")), id));
            for (var e : branch.entries()) {
                if (!held.remove(e.item().id()) || !e.placement().parent().equals(vault)) throw new SQLException("Wrong vault");
                count++;
            }
            if (!held.isEmpty()) throw new SQLException("Missing escrow item");
            var phase = sql.one("SELECT * FROM field_runs WHERE raid=?", FieldLedger::read, id).phase();
            if ((phase == FieldRun.Phase.RUNNING) != (sql.integer(
                    "SELECT sealed IS NULL FROM insured_raids WHERE raid=?", id) == 1)) throw new SQLException("Unsealed raid");
        }
        return count;
    }
}
