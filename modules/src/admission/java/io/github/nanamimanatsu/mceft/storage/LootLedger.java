package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.*;
import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.domain.Parent.RootId;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.FieldRun.Point;
import io.github.nanamimanatsu.mceft.storage.Loot.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.reject;
import static io.github.nanamimanatsu.mceft.storage.AdmissionInventory.root;
import static io.github.nanamimanatsu.mceft.storage.AdmissionInventory.uuid;
import static io.github.nanamimanatsu.mceft.storage.Loot.Direction.DROP;

/** One item row and its parent chain are authoritative. A receipt never contains a copy of that tree. */
final class LootLedger {
    private final AdmissionSql sql;
    private final AdmissionInventory inventory;

    LootLedger(AdmissionSql sql, AdmissionInventory inventory) {
        this.sql = sql;
        this.inventory = inventory;
    }

    record Ground(Stock stock, Map<ItemId, Point> points) {}
    private record Change(UUID actor, UUID raid, ItemId item, Direction direction, long before,
                          long carried, long ground, Point point) {
        private static Change read(ResultSet r) throws SQLException {
            return new Change(uuid(r, "actor"), uuid(r, "raid"), new ItemId(uuid(r, "item")),
                    Direction.valueOf(r.getString("direction")), r.getLong("item_before"),
                    r.getLong("carried_before"), r.getLong("ground_before"),
                    new Point(r.getDouble("x"), r.getDouble("y"), r.getDouble("z")));
        }

        boolean matches(UUID who, Move move) {
            return actor.equals(who) && raid.equals(move.key().raid()) && item.equals(move.item())
                    && direction == move.direction() && before == move.itemVersion()
                    && carried == move.carriedVersion() && ground == move.groundVersion();
        }
    }

    boolean committed(UUID actor, Move move) throws SQLException {
        var prior = sql.find("SELECT * FROM loot_moves WHERE request=?", Change::read, move.request());
        if (prior.isPresent() && !prior.get().matches(actor, move)) throw reject(REQUEST_CONFLICT);
        return prior.isPresent();
    }

    void transfer(Receipt r, Move m, Point point, String slot, Runnable afterMove) throws SQLException {
        boolean drop = m.direction() == DROP;
        var from = drop ? r.carried() : r.ground();
        var to = drop ? r.ground() : r.carried();
        var marker = m.item().value().toString();
        if (!drop && sql.integer("SELECT count(*) FROM items WHERE root=? AND place=?",
                to.value(), slot) != 0) throw reject(SLOT_OCCUPIED);
        if (sql.update("""
                UPDATE items SET root=?,place=?,version=? WHERE id=? AND version=? AND root=? AND place=?
                """, to.value(), drop ? marker : slot, Math.incrementExact(m.itemVersion()), m.item().value(),
                m.itemVersion(), from.value(), drop ? slot : marker) != 1) throw reject(VERSION_CHANGED);
        afterMove.run();
        bump(r.carried(), m.carriedVersion());
        bump(r.ground(), m.groundVersion());
        sql.update("""
                INSERT INTO loot_moves(request,raid,actor,item,direction,item_before,carried_before,ground_before,x,y,z)
                VALUES (?,?,?,?,?,?,?,?,?,?,?)
                """, m.request(), r.raid(), r.participation(), m.item().value(), m.direction().name(), m.itemVersion(),
                m.carriedVersion(), m.groundVersion(), point.x(), point.y(), point.z());
    }

    void bump(RootId root, long version) throws SQLException {
        if (sql.update("UPDATE roots SET version=? WHERE id=? AND version=?", Math.incrementExact(version),
                root.value(), version) != 1) throw reject(VERSION_CHANGED);
    }

    void initial(Receipt receipt, Stock carried) throws SQLException {
        for (var e : carried.entries()) {
            if (e.placement().parent() instanceof ItemId parent) discover(receipt.participation(), parent, e);
            if (!e.item().template().layout().isEmpty()) open(receipt.participation(), e.item().id());
        }
    }

    void discover(UUID actor, ItemId parent, Entry e) throws SQLException {
        sql.update("""
                INSERT INTO loot_known(actor,parent,item,revision) VALUES (?,?,?,?)
                ON CONFLICT(actor,item) DO UPDATE SET parent=excluded.parent, revision=excluded.revision
                """, actor, parent.value(), e.item().id().value(), e.item().version());
    }

    void open(UUID actor, ItemId container) throws SQLException {
        sql.update("INSERT OR IGNORE INTO loot_opened VALUES(?,?)", actor, container.value());
    }

    boolean opened(UUID actor, ItemId container) throws SQLException {
        return sql.integer("SELECT count(*) FROM loot_opened WHERE actor=? AND container=?", actor, container.value()) == 1;
    }

    /** Start only at accessible exterior rows. A discovered grandchild cannot bypass a hidden parent. */
    Stock visible(UUID actor, Stock all, Predicate<ItemId> accessible) throws SQLException {
        var known = new HashSet<>(sql.list("""
                SELECT k.item FROM loot_known k JOIN items i ON i.id=k.item
                WHERE k.actor=? AND i.parent=k.parent AND i.version=k.revision
                """, rs -> new ItemId(uuid(rs, "item")), actor));
        var children = new HashMap<ItemId, List<Entry>>();
        var seen = new ArrayList<Entry>();
        for (var e : all.entries()) {
            if (e.placement().parent() instanceof ItemId parent) {
                if (known.contains(e.item().id())) children.computeIfAbsent(parent, k -> new ArrayList<>()).add(e);
            } else if (accessible.test(e.item().id())) seen.add(e);
        }
        for (int i = 0; i < seen.size(); i++) seen.addAll(children.getOrDefault(seen.get(i).item().id(), List.of()));
        return new Stock(all.id(), all.version(), all.layout(), seen);
    }

    Ground ground(UUID raid, RootId ground) throws SQLException {
        var at = new HashMap<ItemId, Point>();
        for (var c : sql.list("""
                SELECT m.* FROM loot_moves m JOIN items i ON i.id=m.item
                WHERE i.root=? AND m.raid=? AND m.direction='DROP' AND m.item_before=i.version-1
                """, Change::read, ground.value(), raid)) at.put(c.item, c.point);
        var slots = at.keySet().stream().map(i -> i.value().toString()).collect(Collectors.toSet());
        return new Ground(inventory.stock(ground, new Layout(Map.of(), slots)), Map.copyOf(at));
    }

    /** Replay only the direct ownership transitions. The item graph itself is checked by InventorySnapshot. */
    int audit(UUID raid, RootId id) throws SQLException {
        var ground = ground(raid, id);
        var stock = ground.stock();
        var moves = sql.list("SELECT * FROM loot_moves WHERE raid=? ORDER BY ground_before", Change::read, raid);
        if (stock.version() != moves.size()) throw new SQLException("Missing ground transition");
        var owners = new HashMap<UUID, RootId>();
        var versions = new HashMap<UUID, Long>();
        for (var entry : sql.list("SELECT id,carried FROM participants WHERE raid=?",
                rs -> Map.entry(uuid(rs, "id"), root(rs, "carried")), raid)) {
            owners.put(entry.getKey(), entry.getValue());
            versions.put(entry.getKey(), 1L);
        }
        var mutations = new HashSet<Map.Entry<UUID, Long>>();
        var closed = new HashSet<UUID>();
        if (sql.settles()) {
            mutations.addAll(sql.list("SELECT actor,carried_before FROM field_pickups WHERE raid=?",
                    rs -> Map.entry(uuid(rs, "actor"), rs.getLong("carried_before")), raid));
            if (sql.insured()) {
                for (var event : sql.list("SELECT actor,carried_before FROM burials WHERE raid=?",
                        rs -> Map.entry(uuid(rs, "actor"), rs.getLong("carried_before")), raid)) {
                    if (!mutations.add(event)) throw new SQLException("Overlapping carry operations");
                }
            }
            closed.addAll(sql.list("SELECT id FROM participants WHERE raid=? AND active=0", rs -> uuid(rs, "id"), raid));
        }
        var last = new HashMap<ItemId, Change>();
        long sequence = 0;
        for (var move : moves) {
            var prev = last.put(move.item, move);
            var current = versions.get(move.actor);
            while (current != null && mutations.remove(Map.entry(move.actor, current))) versions.put(move.actor, ++current);
            if (sql.settles() && prev == null && sql.integer("""
                    SELECT count(*) FROM pmc_entry WHERE actor=? AND item=? AND revision=? AND direct=1
                    """, move.actor, move.item.value(), move.before) != 1) throw new SQLException("Unowned first drop");
            if (move.ground != sequence++ || !Objects.equals(versions.get(move.actor), move.carried)
                    || (prev == null ? move.direction != DROP
                    : move.before != prev.before + 1 || move.direction == prev.direction
                    || (move.direction == DROP ? !move.actor.equals(prev.actor) : !move.point.equals(prev.point)))) {
                throw new SQLException("Inconsistent loot history");
            }
            versions.put(move.actor, move.carried + 1);
        }
        for (var actor : owners.keySet()) {
            long before = versions.get(actor);
            while (mutations.remove(Map.entry(actor, before))) before++;
            long expected = before + (closed.contains(actor) ? 1 : 0);
            if (inventory.version(owners.get(actor)) != expected) throw new SQLException("Invalid carried version");
        }
        if (!mutations.isEmpty()) throw new SQLException("Invalid carry sequence");
        for (var move : last.values()) {
            if (sql.insured() && sql.integer("""
                    SELECT count(*) FROM field_archive a LEFT JOIN burials b ON b.event=a.burial
                    WHERE a.raid=? AND a.item=? AND a.revision=? AND a.direct=1
                    AND ((a.burial IS NULL AND ?='DROP') OR (?='TAKE' AND b.actor=?))
                    """, raid, move.item.value(), move.before + 1, move.direction.name(), move.direction.name(), move.actor) == 1) {
                continue; // Archived by a completed task or sealed before the return was paid.
            }
            if (move.direction != DROP && closed.contains(move.actor)) {
                boolean guest = sql.scav() && sql.integer("SELECT scav FROM participants WHERE id=?", move.actor) == 1;
                String history = guest ? "scav_items" : "pmc_items";
                if (sql.integer("SELECT count(*) FROM " + history + """
                         WHERE actor=? AND item=? AND revision=? AND fate IN ('CARRIED_OUT','LOST')
                        """, move.actor, move.item.value(), move.before + 1) != 1) throw new SQLException("Missing final fate");
                continue; // A later raid may now own this item.
            }
            var owner = move.direction == DROP ? id : owners.get(move.actor);
            if (sql.integer("SELECT count(*) FROM items WHERE id=? AND version=? AND root=?",
                    move.item.value(), move.before + 1, owner.value()) != 1) throw new SQLException("Lost transfer");
        }
        if (stock.entries().isEmpty()) return 0;
        for (var e : stock.entries()) {
            if (e.foundInRaid() || e.placement().parent().equals(id)
                    && !e.placement().position().equals(new Placement.Slot(e.item().id().value().toString()))) {
                throw new SQLException("Invalid dropped equipment");
            }
        }
        var root = new InventoryRoot(id, new InventoryRoot.Ground(raid), stock.layout(), stock.version());
        new InventorySnapshot(List.of(), List.of(), List.of(root), stock.entries().stream().map(Entry::item).toList(),
                stock.entries().stream().map(Entry::placement).toList());
        return stock.entries().size();
    }
}
