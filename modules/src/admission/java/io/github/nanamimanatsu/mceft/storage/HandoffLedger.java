package io.github.nanamimanatsu.mceft.storage;

import com.google.gson.Gson;
import io.github.nanamimanatsu.mceft.domain.*;
import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.domain.Parent.RootId;
import io.github.nanamimanatsu.mceft.storage.Admission.Entry;
import io.github.nanamimanatsu.mceft.storage.Admission.Stock;
import io.github.nanamimanatsu.mceft.storage.Scav.*;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.reject;
import static io.github.nanamimanatsu.mceft.storage.AdmissionInventory.root;
import static io.github.nanamimanatsu.mceft.storage.AdmissionInventory.uuid;
import static io.github.nanamimanatsu.mceft.storage.Scav.Action.*;

/** Pending transfer, mandatory tray and inaccessible sale/discard archive have disjoint roots. */
final class HandoffLedger {
    private static final Gson JSON = new Gson();
    private final AdmissionSql sql;
    private final AdmissionInventory inventory;
    private final LootLedger loot;

    HandoffLedger(AdmissionSql sql, AdmissionInventory inventory, LootLedger loot) {
        this.sql = sql;
        this.inventory = inventory;
        this.loot = loot;
    }

    private record State(UUID actor, UUID player, RootId source, RootId tray, RootId archive, long revision, boolean done) {
        static State read(ResultSet r) throws SQLException {
            return new State(uuid(r, "actor"), uuid(r, "player"), root(r, "source"), root(r, "tray"),
                    root(r, "archive"), r.getLong("revision"), r.getBoolean("complete"));
        }
    }

    RootId create(UUID actor, UUID player, boolean empty) throws SQLException {
        var source = inventory.createRoot(1);
        var tray = inventory.createRoot(0);
        var archive = inventory.createRoot(0);
        sql.update("INSERT INTO handoffs(actor,player,source,tray,archive,revision,complete) VALUES(?,?,?,?,?,0,?)",
                actor, player, source.value(), tray.value(),
                archive.value(), empty ? 1 : 0);
        return source;
    }

    RootId createClaim(UUID request, UUID player) throws SQLException {
        var source = inventory.createRoot(1);
        sql.update("INSERT INTO handoffs(actor,player,source,tray,archive,revision,complete,mail) VALUES(?,?,?,?,?,0,0,?)",
                request, player, source.value(), inventory.createRoot(0).value(), inventory.createRoot(0).value(), request);
        return source;
    }

    Stock slots(RootId id) throws SQLException {
        var slots = sql.list("SELECT id FROM items WHERE root=?", r -> r.getString(1), id.value());
        return inventory.stock(id, new Layout(Map.of(), Set.copyOf(slots)));
    }

    static InventorySnapshot snapshot(Stock stock, UUID scope) {
        var layout = stock.layout().isEmpty() ? new Layout(Map.of(), Set.of("empty")) : stock.layout();
        var root = new InventoryRoot(stock.id(), new InventoryRoot.Ground(scope), layout, stock.version());
        return new InventorySnapshot(List.of(), List.of(), List.of(root), stock.entries().stream().map(Entry::item).toList(),
                stock.entries().stream().map(Entry::placement).toList());
    }

    private Stock stash(UUID player) throws SQLException {
        var profile = inventory.profile(player);
        return inventory.stock(profile.owner().stashId(), new Layout(profile.layout().grids(), Set.of()));
    }

    private Panel view(State state) throws SQLException {
        boolean mail = sql.insured() && sql.integer("SELECT count(*) FROM handoffs WHERE mail=? AND player=?",
                state.actor, state.player) == 1;
        return new Panel(state.actor, state.revision, slots(state.source), slots(state.tray), stash(state.player), mail);
    }

    Optional<Panel> pending(UUID player) throws SQLException {
        var state = sql.find("SELECT * FROM handoffs WHERE player=? AND complete=0", State::read, player);
        return state.isEmpty() ? Optional.empty() : Optional.of(view(state.get()));
    }

    Optional<Receipt> previous(UUID player, Command command) throws SQLException {
        return sql.find("""
                SELECT l.command,l.result,h.player FROM handoff_log l JOIN handoffs h ON l.actor=h.actor WHERE l.request=?
                """, rs -> {
            if (!uuid(rs, "player").equals(player)) throw reject(FORBIDDEN);
            if (!command.equals(JSON.fromJson(rs.getString("command"), Command.class))) throw reject(REQUEST_CONFLICT);
            return JSON.fromJson(rs.getString("result"), Receipt.class);
        }, command.request());
    }

    private record Selection(State state, Panel panel, Stock origin, List<Entry> direct, int count, long price) {}

    private Selection select(UUID player, Command c) throws SQLException {
        var state = sql.find("SELECT * FROM handoffs WHERE player=? AND actor=?", State::read, player, c.actor())
                .orElseThrow(() -> reject(FORBIDDEN));
        if (state.done || state.revision != c.revision()) throw reject(VERSION_CHANGED);
        var panel = view(state);
        if (panel.sorting() != c.action().sorting()) throw reject(panel.sorting() ? SORT_REQUIRED : FORBIDDEN);
        var origin = switch (c.action()) {
            case MAKE_ROOM -> panel.stash();
            case STORE_TRAY, DESTROY_TRAY -> panel.tray();
            default -> panel.remaining();
        };
        var byId = new HashMap<ItemId, Entry>();
        for (var e : origin.entries()) byId.put(e.item().id(), e);
        var selection = new LinkedHashSet<>(c.selection());
        if (c.action().whole()) {
            for (var e : origin.entries()) {
                if (e.placement().parent().equals(origin.id())) selection.add(e.item().id());
            }
        }
        if (selection.isEmpty() || !byId.keySet().containsAll(selection)) throw reject(FORBIDDEN);
        int count = 0;
        long price = 0;
        for (var e : origin.entries()) {
            boolean included = selection.contains(e.item().id());
            var cursor = e.placement().parent();
            while (cursor instanceof ItemId parent) {
                if (selection.contains(parent)) {
                    if (included) throw reject(FORBIDDEN); // A parent and its child cannot be moved twice.
                    included = true;
                }
                cursor = byId.get(parent).placement().parent();
            }
            if (included) {
                count++;
                // Synthetic value for the fixture only, one unit per physical piece, including descendants.
                if (c.action() == SELL_REST) price = Math.addExact(price, e.item().quantity());
            }
        }
        return new Selection(state, panel, origin, selection.stream().map(byId::get).toList(), count, price);
    }

    Confirmation preview(UUID player, Command command) throws SQLException {
        var s = select(player, command);
        return new Confirmation(UUID.randomUUID(), s.count, s.price);
    }

    private static Placement.Grid fit(UUID player, Stock stock, ItemInstance item) {
        var inventory = snapshot(stock, player);
        for (String grid : new TreeSet<>(stock.layout().grids().keySet())) {
            try {
                return inventory.firstFit(item, stock.id(), grid);
            } catch (IllegalArgumentException full) {
                // All grids are validated by the snapshot. Continue searching the other partitions.
            }
        }
        return null;
    }

    Insurance.Estimate estimate(UUID player, Insurance.Claim claim, Map<ItemId, ItemInstance> originals)
            throws SQLException {
        var stock = stash(player);
        var entries = new ArrayList<>(stock.entries());
        int stored = 0;
        for (var id : claim.items()) {
            var item = originals.get(id);
            if (item == null) throw reject(VERSION_CHANGED);
            var grid = fit(player, stock, item);
            if (grid == null) continue;
            entries.add(new Entry(item, new Placement(id, stock.id(), grid), false));
            stock = new Stock(stock.id(), stock.version(), stock.layout(), entries);
            stored++;
        }
        return new Insurance.Estimate(claim, stock.version(), stored, claim.items().size() - stored);
    }

    private void move(Entry e, RootId to, Placement.Grid grid) throws SQLException {
        var item = e.item();
        if (e.placement().parent() instanceof ItemId parent) {
            sql.update("UPDATE items SET version=version+1 WHERE id=?", parent.value());
        }
        if (sql.update("""
                UPDATE items SET root=?,parent=NULL,place=?,x=?,y=?,rotation=?,version=version+1 WHERE id=? AND version=?
                """, to.value(), grid == null ? item.id().value().toString() : grid.name(),
                grid == null ? null : grid.x(), grid == null ? null : grid.y(),
                grid == null ? null : grid.rotation().name(), item.id().value(), item.version()) != 1) {
            throw reject(VERSION_CHANGED);
        }
    }

    Receipt apply(UUID player, Command c, long now, Runnable moved) throws SQLException {
        var s = select(player, c);
        var affected = new HashSet<>(List.of(s.origin.id()));
        int stored = 0, overflow = 0;
        for (var e : s.direct) {
            RootId destination;
            Placement.Grid grid = null;
            if (c.action().irreversible()) destination = s.state.archive;
            else if (c.action() == MAKE_ROOM) destination = s.state.tray;
            else {
                grid = fit(player, stash(player), e.item());
                if (grid == null && c.action() == STORE_TRAY) throw reject(NO_ROOM);
                destination = grid == null ? s.state.tray : s.panel.stash().id();
            }
            if (destination.equals(s.state.tray)) overflow++;
            if (grid != null) stored++;
            move(e, destination, grid);
            affected.add(destination);
        }
        moved.run();
        for (var id : affected) loot.bump(id, inventory.version(id));
        boolean done = empty(s.state);
        long revision = Math.incrementExact(s.state.revision);
        if (sql.update("UPDATE handoffs SET revision=?,complete=? WHERE actor=? AND revision=? AND complete=0",
                revision, done ? 1 : 0, c.actor(), c.revision()) != 1) throw reject(VERSION_CHANGED);
        var result = new Receipt(c.request(), revision, stored, overflow, s.price, done);
        sql.update("INSERT INTO handoff_log VALUES(?,?,?,?,?)", c.request(), c.actor(), revision,
                JSON.toJson(c), JSON.toJson(result));
        if (s.price > 0) sql.update("INSERT INTO scav_payment VALUES(?,?,?,?,NULL)", c.actor(), s.price, now,
                Math.addExact(now, Scav.PAYMENT_SECONDS));
        return result;
    }

    private boolean empty(State s) throws SQLException {
        return sql.integer("SELECT count(*) FROM items WHERE root IN (?,?)", s.source.value(), s.tray.value()) == 0;
    }

    Optional<Payment> payment(UUID actor) throws SQLException {
        return sql.find("SELECT * FROM scav_payment WHERE actor=?", rs -> new Payment(actor, rs.getLong("amount"),
                rs.getLong("sent"), rs.getLong("expires"), rs.getObject("claimed") == null ? null : rs.getLong("claimed")),
                actor);
    }

    Payment claim(UUID actor, long now) throws SQLException {
        var row = payment(actor).orElseThrow(() -> reject(FORBIDDEN));
        if (row.claimedSeconds() != null) return row;
        if (now < row.deliveredSeconds() || now >= row.expiresSeconds()) throw reject(EXPIRED);
        if (sql.update("UPDATE scav_payment SET claimed=? WHERE actor=? AND claimed IS NULL", now, actor) != 1) {
            throw reject(VERSION_CHANGED);
        }
        return payment(actor).orElseThrow();
    }

    int audit(Set<RootId> roots) throws SQLException {
        int items = 0;
        for (var state : sql.list("SELECT * FROM handoffs", State::read)) {
            if (state.done != empty(state)) throw new SQLException("Incorrect pending transfer flag");
            for (var id : List.of(state.source, state.tray, state.archive)) {
                if (!roots.add(id)) throw new SQLException("Shared transfer inventory");
                var branch = slots(id);
                snapshot(branch, state.actor);
                items += branch.entries().size();
            }
            long revision = 0, proceeds = 0;
            for (var receipt : sql.list("SELECT * FROM handoff_log WHERE actor=? ORDER BY revision", rs -> {
                var command = JSON.fromJson(rs.getString("command"), Command.class);
                var result = JSON.fromJson(rs.getString("result"), Receipt.class);
                if (!command.actor().equals(state.actor) || !command.request().equals(uuid(rs, "request"))
                        || !command.request().equals(result.request()) || command.revision() + 1 != result.revision()
                        || result.revision() != rs.getLong("revision") || (command.action() == SELL_REST) != (result.proceeds() > 0)) {
                    throw new SQLException("Bad transfer receipt");
                }
                return result;
            }, state.actor)) {
                if (++revision != receipt.revision() || receipt.done() != (state.done && revision == state.revision)) {
                    throw new SQLException("Transfer receipt gap");
                }
                proceeds = Math.addExact(proceeds, receipt.proceeds());
            }
            var payment = payment(state.actor);
            if (revision != state.revision || proceeds != payment.map(Payment::amount).orElse(0L)
                    || payment.filter(p -> p.expiresSeconds() - p.deliveredSeconds() != Scav.PAYMENT_SECONDS).isPresent()) {
                throw new SQLException("Missing transfer or sale receipt");
            }
        }
        return items;
    }
}
