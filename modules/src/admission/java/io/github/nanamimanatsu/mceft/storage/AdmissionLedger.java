package io.github.nanamimanatsu.mceft.storage;

import com.google.gson.Gson;
import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.domain.Parent.RootId;
import io.github.nanamimanatsu.mceft.storage.Admission.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.reject;
import static io.github.nanamimanatsu.mceft.storage.AdmissionInventory.root;
import static io.github.nanamimanatsu.mceft.storage.AdmissionInventory.uuid;

/** The persisted team decision is either a tombstone or a complete, immutable pair of receipts. */
final class AdmissionLedger {
    enum Cut { FIRST_MEMBER, BEFORE_COMMIT, AFTER_COMMIT }

    private record Decision(Plan plan, UUID raid, RootId ground) {
        boolean cancelled() { return raid == null; }
    }

    private static final Gson JSON = new Gson();
    private final AdmissionSql sql;
    final AdmissionInventory inventory;
    final LootLedger loot;
    final SettlementLedger settlements;
    final ScavLedger scavs;
    final InsuranceLedger insurance;
    private final Consumer<Cut> probe;

    AdmissionLedger(AdmissionSql sql, ItemCatalog catalog, Consumer<Cut> probe) throws SQLException {
        this.sql = sql;
        this.inventory = new AdmissionInventory(sql, catalog);
        this.loot = sql.sharedLoot() ? new LootLedger(sql, inventory) : null;
        this.settlements = sql.settles() ? new SettlementLedger(sql, this) : null;
        this.scavs = sql.scav() ? new ScavLedger(sql, this) : null;
        this.insurance = sql.insured() ? new InsuranceLedger(sql, this) : null;
        this.probe = probe;
        audit();
    }

    int importCopies(List<PreparationCopy> copies) throws SQLException {
        return sql.transaction(() -> {
            var players = new HashSet<UUID>();
            int added = 0;
            for (var copy : copies) {
                if (!players.add(copy.profile.playerId())) throw new IllegalArgumentException("Repeated player");
                if (inventory.insert(copy)) added++;
            }
            audit();
            return added;
        });
    }

    void requirePlayer(UUID player) throws SQLException {
        inventory.profile(player);
    }

    private static Decision decision(ResultSet rs) throws SQLException {
        Plan plan = JSON.fromJson(rs.getString("plan"), Plan.class);
        if (!plan.request().equals(uuid(rs, "request"))) throw new SQLException("Wrong request key");
        return rs.getString("raid") == null ? new Decision(plan, null, null)
                : new Decision(plan, uuid(rs, "raid"), root(rs, "ground"));
    }

    private Optional<Decision> decision(Plan plan) throws SQLException {
        var saved = sql.find("SELECT * FROM admissions WHERE request=?", AdmissionLedger::decision, plan.request());
        if (saved.isPresent() && !saved.get().plan.equals(plan)) throw reject(REQUEST_CONFLICT);
        return saved;
    }

    private static final String RECEIPTS = """
            SELECT a.request, a.raid, p.id, p.carried, a.ground
            FROM participants p JOIN admissions a ON a.raid=p.raid WHERE p.player=?
            """;

    private static Receipt receipt(ResultSet rs) throws SQLException {
        return new Receipt(uuid(rs, "request"), uuid(rs, "raid"), uuid(rs, "id"),
                root(rs, "carried"), root(rs, "ground"));
    }

    Optional<Receipt> current(UUID player) throws SQLException {
        if (sql.scav()) {
            return sql.find("""
                    SELECT coalesce(s.request,a.request) AS request,a.raid,p.id,p.carried,a.ground
                    FROM participants p JOIN admissions a ON a.raid=p.raid LEFT JOIN scav_runs s ON s.actor=p.id
                    WHERE p.player=? AND p.active=1
                    """, AdmissionLedger::receipt, player);
        }
        return sql.find(RECEIPTS + (sql.settles() ? " AND p.active=1" : ""), AdmissionLedger::receipt, player);
    }

    Receipt historical(UUID player, UUID raid) throws SQLException {
        return sql.one(RECEIPTS + " AND p.raid=?" + (sql.scav() ? " AND p.scav=0" : ""), AdmissionLedger::receipt, player, raid);
    }

    Optional<Receipt> result(UUID player, Plan plan) throws SQLException {
        plan.requireMember(player);
        var saved = decision(plan);
        if (saved.isEmpty()) return Optional.empty();
        if (saved.get().cancelled()) throw reject(CANCELLED);
        return Optional.of(historical(player, saved.get().raid));
    }

    View view(UUID player) throws SQLException {
        var profile = inventory.profile(player);
        var receipt = current(player);
        if (scavs != null) scavs.requireClear(player);
        if (receipt.isEmpty()) return inventory.preparation(profile);
        var who = receipt.get();
        var all = inventory.stock(who.carried(), profile.slots());
        return new InRaid(who, loot == null ? all : loot.visible(who.participation(), all, item -> true));
    }

    void requireAvailable(Plan plan) throws SQLException {
        if (sql.scheduled()) MaintenanceStore.requireOpen(sql);
        for (var member : plan.members()) {
            var profile = inventory.profile(member.player());
            if (scavs != null) scavs.requireClear(member.player());
            if (current(member.player()).isPresent()) throw reject(ALREADY_ACTIVE);
            if (inventory.version(profile.equipment()) != member.equipmentVersion()) throw reject(VERSION_CHANGED);
        }
    }

    void cancel(Plan plan, boolean pending, FieldRun reservation) throws SQLException {
        sql.transaction(() -> {
            cancelInTransaction(plan, pending, reservation);
            return null;
        });
    }

    void cancelInTransaction(Plan plan, boolean pending, FieldRun reservation) throws SQLException {
        var prior = decision(plan);
        if (prior.isEmpty()) {
            if (!pending) throw reject(NOT_READY);
            if (reservation != null) FieldLedger.save(sql, reservation, reservation.cleaning());
            sql.update("INSERT INTO admissions(request,plan) VALUES (?,?)", plan.request(), JSON.toJson(plan));
        } else if (!prior.get().cancelled()) {
            throw reject(ALREADY_ACTIVE);
        }
    }

    Receipt admit(Plan plan) throws SQLException { return admit(plan, null); }

    Receipt admit(Plan plan, FieldRun reservation) throws SQLException {
        var receipt = sql.transaction(() -> {
            requireAvailable(plan);
            UUID raid = reservation == null ? UUID.randomUUID() : reservation.key().raid();
            RootId ground = inventory.createRoot(0);
            sql.update("INSERT INTO admissions(request,plan,raid,ground) VALUES (?,?,?,?)",
                    plan.request(), JSON.toJson(plan), raid, ground.value());
            if (insurance != null) insurance.open(raid, plan.map());
            for (var member : plan.members()) {
                var carried = inventory.carry(inventory.profile(member.player()), member.equipmentVersion());
                sql.update("INSERT INTO participants(id,raid,player,carried) VALUES (?,?,?,?)",
                        UUID.randomUUID(), raid, member.player(), carried.value());
                if (loot != null) {
                    var initial = current(member.player()).orElseThrow();
                    var stock = inventory.stock(carried, inventory.profile(member.player()).slots());
                    loot.initial(initial, stock);
                    if (settlements != null) settlements.enter(initial, stock);
                    if (insurance != null) insurance.enter(member.player(), initial.participation());
                }
                if (member.equals(plan.leader())) probe.accept(Cut.FIRST_MEMBER);
            }
            var result = result(plan.leader().player(), plan).orElseThrow();
            if (reservation != null) {
                var partner = result(plan.partner().player(), plan).orElseThrow();
                var clock = sql.scheduled() ? MaintenanceStore.clock(sql) : null;
                FieldLedger.save(sql, reservation, reservation.start(result.participation(), partner.participation(), clock));
            }
            audit();
            probe.accept(Cut.BEFORE_COMMIT);
            return result;
        });
        probe.accept(Cut.AFTER_COMMIT);
        return receipt;
    }

    /** Full census for the small A1 data set. Disconnected cycles are invisible to root traversal. */
    void audit() throws SQLException {
        inventory.checkDefinitions();
        var roots = new HashSet<RootId>();
        int items = 0;
        int participants = 0;
        for (var d : sql.list("SELECT * FROM admissions", AdmissionLedger::decision)) {
            if (d.cancelled()) continue;
            if (!roots.add(d.ground) || loot == null && inventory.version(d.ground) != 0) {
                throw new SQLException("Invalid shared ground");
            }
            if (loot != null) items += loot.audit(d.raid, d.ground);
            if (settlements != null) settlements.auditCensus(d.raid, d.ground);
            for (var member : d.plan.members()) {
                var receipt = historical(member.player(), d.raid);
                var gear = inventory.profile(member.player()).equipment();
                if (settlements != null) items += settlements.audit(member, receipt, roots);
                else if (inventory.version(gear) != Math.incrementExact(member.equipmentVersion())
                        || loot == null && inventory.version(receipt.carried()) != 1) throw new SQLException("Inconsistent admission");
                participants++;
            }
        }
        if (scavs != null) {
            var guests = scavs.audit(roots);
            participants += guests.participants();
            items += guests.items();
        }
        for (UUID player : sql.list("SELECT player FROM profiles", rs -> uuid(rs, "player"))) {
            if (settlements != null) settlements.auditEquipment(player);
            items += inventory.validate(inventory.profile(player), current(player), roots);
        }
        if (insurance != null) items += insurance.audit(roots);
        if (sql.scheduled()) MaintenanceStore.audit(sql);
        if (items != sql.integer("SELECT count(*) FROM items")
                || roots.size() != sql.integer("SELECT count(*) FROM roots")
                || participants != sql.integer("SELECT count(*) FROM participants")) {
            throw new SQLException("Unaccounted item, root or participant");
        }
    }
}
