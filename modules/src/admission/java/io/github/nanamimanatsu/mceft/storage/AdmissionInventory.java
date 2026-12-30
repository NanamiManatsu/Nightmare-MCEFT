package io.github.nanamimanatsu.mceft.storage;

import com.google.gson.Gson;
import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.domain.*;
import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.domain.Parent.RootId;
import io.github.nanamimanatsu.mceft.storage.Admission.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.reject;

/** Maps v1's combined personal root to independent stash grids and persistent PMC slots. */
final class AdmissionInventory {
    record Profile(PlayerProfile owner, RootId equipment, Layout layout) {
        Layout slots() { return new Layout(Map.of(), layout.slots()); }
    }

    private static final Gson JSON = new Gson();
    private final AdmissionSql sql;
    private final ItemCatalog catalog;

    AdmissionInventory(AdmissionSql sql, ItemCatalog catalog) {
        this.sql = sql;
        this.catalog = catalog;
    }

    void register(String key, int revision) throws SQLException {
        var template = catalog.find(key, revision).orElseThrow();
        sql.update("INSERT INTO templates VALUES (?,?,?) ON CONFLICT(name, revision) DO NOTHING",
                key, revision, JSON.toJson(template));
    }

    Profile profile(UUID player) throws SQLException {
        return sql.find("SELECT * FROM profiles WHERE player=?", rs -> new Profile(
                new PlayerProfile(uuid(rs, "profile"), player, root(rs, "stash")),
                root(rs, "equipment"), JSON.fromJson(rs.getString("layout"), Layout.class)), player)
                .orElseThrow(() -> reject(UNKNOWN_PLAYER));
    }

    static UUID uuid(ResultSet rs, String column) throws SQLException {
        return UUID.fromString(rs.getString(column));
    }

    static RootId root(ResultSet rs, String column) throws SQLException {
        return new RootId(uuid(rs, column));
    }

    RootId createRoot(long version) throws SQLException {
        var id = new RootId(UUID.randomUUID());
        sql.update("INSERT INTO roots(id, version) VALUES (?, ?)", id.value(), version);
        return id;
    }

    boolean insert(PreparationCopy copy) throws SQLException {
        var who = copy.profile;
        var existing = sql.find("SELECT source FROM profiles WHERE player=?", rs -> rs.getString(1), who.playerId());
        if (existing.isPresent()) {
            if (!existing.get().equals(copy.source)) throw new IllegalArgumentException("Conflicting source");
            return false; // Never rehydrate an already transferred tree from its old file.
        }
        copy.requireCatalog(catalog);
        var stash = copy.inventory.root(who.stashId());
        sql.update("INSERT INTO roots(id, version) VALUES (?, ?)", stash.id().value(), stash.version());
        // As in StashService, synthesize slots missing from old grid-only layouts on the copy.
        var slots = new HashSet<>(stash.layout().slots());
        slots.addAll(List.of("bag", "rig", "secure"));
        var layout = new Layout(stash.layout().grids(), slots);
        var equipment = createRoot(stash.version());
        sql.update("INSERT INTO profiles(player,profile,stash,equipment,layout,source) VALUES (?,?,?,?,?,?)",
                who.playerId(), who.profileId(), stash.id().value(), equipment.value(),
                JSON.toJson(layout), copy.source);
        for (var item : copy.inventory.items().values()) {
            var p = copy.inventory.placementOf(item.id());
            var t = item.template();
            sql.update("INSERT INTO templates VALUES (?,?,?) ON CONFLICT(name, revision) DO NOTHING",
                    t.key(), t.revision(), JSON.toJson(t));
            var grid = p.position() instanceof Placement.Grid g ? g : null;
            var location = grid == null ? equipment : p.parent();
            sql.update("""
                    INSERT INTO items(id,template,revision,quantity,charge,remaining,durability,version,found,
                                      root,parent,place,x,y,rotation) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)
                    """, item.id().value(), t.key(), t.revision(), item.quantity(),
                    item.chargePercent().isPresent() ? item.chargePercent().getAsInt() : null,
                    item.remaining(), item.durability(), item.version(), copy.marked.contains(item.id()) ? 1 : 0,
                    location instanceof RootId r ? r.value() : null, location instanceof ItemId i ? i.value() : null,
                    grid == null ? ((Placement.Slot) p.position()).name() : grid.name(),
                    grid == null ? null : grid.x(), grid == null ? null : grid.y(),
                    grid == null ? null : grid.rotation().name());
        }
        return true;
    }

    long version(RootId root) throws SQLException {
        return sql.one("SELECT version FROM roots WHERE id=?", rs -> rs.getLong(1), root.value());
    }

    Preparation preparation(Profile profile) throws SQLException {
        var grids = new Layout(profile.layout.grids(), Set.of());
        return new Preparation(stock(profile.owner.stashId(), grids), stock(profile.equipment, profile.slots()));
    }

    Stock stock(RootId id, Layout layout) throws SQLException {
        var entries = sql.list("""
                WITH RECURSIVE tree(id) AS (
                    SELECT id FROM items WHERE root=?
                    UNION SELECT child.id FROM items child JOIN tree ON child.parent=tree.id
                )
                SELECT items.* FROM items JOIN tree ON items.id=tree.id ORDER BY items.id
                """, this::entry, id.value());
        return new Stock(id, version(id), layout, entries);
    }

    private static int number(ResultSet rs, String column) throws SQLException {
        return Math.toIntExact(rs.getLong(column));
    }

    Entry entry(ResultSet rs) throws SQLException {
        var id = new ItemId(uuid(rs, "id"));
        var template = catalog.find(rs.getString("template"), number(rs, "revision")).orElseThrow();
        var charge = rs.getObject("charge") == null ? OptionalInt.empty() : OptionalInt.of(number(rs, "charge"));
        var item = new ItemInstance(id, template, number(rs, "quantity"), charge, rs.getLong("version"),
                number(rs, "remaining"), number(rs, "durability"));
        Parent parent = rs.getString("root") == null ? new ItemId(uuid(rs, "parent")) : root(rs, "root");
        String name = rs.getString("place");
        Placement.Position pos = rs.getObject("x") == null ? new Placement.Slot(name)
                : new Placement.Grid(name, number(rs, "x"), number(rs, "y"),
                        Placement.Rotation.valueOf(rs.getString("rotation")));
        return new Entry(item, new Placement(id, parent, pos), rs.getInt("found") == 1);
    }

    RootId carry(Profile profile, long expected) throws SQLException {
        RootId from = profile.equipment;
        if (sql.update("UPDATE roots SET version=? WHERE id=? AND version=?",
                Math.incrementExact(expected), from.value(), expected) != 1) throw reject(VERSION_CHANGED);
        RootId carried = createRoot(1);
        for (var entry : stock(from, profile.slots()).entries()) {
            var item = entry.item();
            boolean direct = entry.placement().parent().equals(from);
            if (!direct && !entry.foundInRaid()) continue;
            // A direct move and clearing the mark together advance the item only once.
            int changed = sql.update("""
                    UPDATE items SET root=?, found=0, version=? WHERE id=? AND version=?
                    """, direct ? carried.value() : null, Math.incrementExact(item.version()),
                    item.id().value(), item.version());
            if (changed != 1) throw reject(VERSION_CHANGED);
        }
        return carried;
    }

    void checkDefinitions() throws SQLException {
        for (var template : sql.list("SELECT * FROM templates", rs -> {
            var saved = JSON.fromJson(rs.getString("definition"), ItemTemplate.class);
            if (!saved.key().equals(rs.getString("name")) || saved.revision() != number(rs, "revision")) {
                throw new SQLException("Mismatched template key");
            }
            return saved;
        })) {
            if (catalog.find(template.key(), template.revision()).filter(template::equals).isEmpty()) {
                throw new SQLException("Missing or changed template " + template.key());
            }
        }
    }

    // A newly collected marker starts in the collector's secure case. It can change
    // hands only after a recorded grid move into transferable equipment in this raid.
    boolean repackedPickup(UUID raid, ItemId item) throws SQLException {
        return sql.rearranges() && sql.integer("""
                SELECT count(*) FROM field_pickups f JOIN participants p ON p.id=f.actor AND p.raid=f.raid
                WHERE f.item=? AND f.raid=? AND EXISTS
                (SELECT 1 FROM carry_moves m WHERE m.actor=f.actor AND m.item=f.item)
                """, item.value(), raid) == 1;
    }

    /** Rejoin just this owner's private branches for v1 validation. The stored roots stay separate. */
    int validate(Profile profile, Optional<Receipt> receipt, Set<RootId> used) throws SQLException {
        var prep = preparation(profile);
        var stash = prep.stash();
        var gear = prep.equipment();
        var roots = new ArrayList<InventoryRoot>();
        var participants = new ArrayList<Participation>();
        var items = new ArrayList<ItemInstance>();
        var places = new ArrayList<Placement>();
        var pid = profile.owner.profileId();
        roots.add(new InventoryRoot(stash.id(), new InventoryRoot.Stash(pid), profile.layout, stash.version()));
        var branches = new ArrayList<>(List.of(stash, gear));
        if (receipt.isPresent()) {
            var active = receipt.get();
            if (!gear.entries().isEmpty() && (!sql.scav() ||
                    sql.integer("SELECT scav FROM participants WHERE id=?", active.participation()) == 0)) {
                throw new SQLException("Active PMC still has lobby equipment");
            }
            var carried = stock(active.carried(), profile.slots());
            participants.add(new Participation(active.participation(), active.raid(), pid, Participation.State.ACTIVE));
            roots.add(new InventoryRoot(carried.id(), new InventoryRoot.Carried(active.participation()),
                    carried.layout(), carried.version()));
            branches.add(carried);
        }
        for (var branch : branches) {
            if (!used.add(branch.id())) throw new SQLException("Shared private root");
            for (var entry : branch.entries()) {
                if (branch != stash && branch != gear && entry.foundInRaid()
                        && (!sql.settles() || sql.integer("SELECT count(*) FROM field_pickups WHERE item=? AND actor=?",
                        entry.item().id().value(), receipt.orElseThrow().participation()) != 1
                        && !repackedPickup(receipt.orElseThrow().raid(), entry.item().id()))) {
                    throw new SQLException("Imported PMC item still marked after admission");
                }
                var p = entry.placement();
                if (p.position() instanceof Placement.Slot slot) {
                    if (branch == stash || !p.parent().equals(branch.id())
                            || !slot.name().equals(StashService.equipmentSlot(entry.item().template()))) {
                        throw new SQLException("Invalid equipment slot");
                    }
                    if (branch == gear) p = new Placement(p.item(), stash.id(), slot);
                } else if (branch != stash && p.parent() instanceof RootId) {
                    throw new SQLException("Non-slot item in equipment root");
                }
                items.add(entry.item());
                places.add(p);
            }
        }
        new InventorySnapshot(List.of(profile.owner), participants, roots, items, places);
        return items.size();
    }
}
