package io.github.nanamimanatsu.mceft.storage;

import com.google.gson.Gson;
import io.github.nanamimanatsu.mceft.domain.ItemInstance;
import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.storage.Insurance.*;

import java.sql.SQLException;
import java.util.*;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.reject;
import static io.github.nanamimanatsu.mceft.storage.AdmissionInventory.root;
import static io.github.nanamimanatsu.mceft.storage.AdmissionInventory.uuid;

/** Claim tickets use the same mandatory sorting tray as the SCAV transfer. Only the unclaimed part can expire. */
final class InsuranceMail {
    private record Delivery(UUID batch, UUID raid, UUID player, Trader trader, long sealed,
                            long due, Long sent, Long expires) {
        static Delivery read(java.sql.ResultSet r) throws SQLException {
            return new Delivery(uuid(r, "batch"), uuid(r, "raid"), uuid(r, "player"),
                    Trader.valueOf(r.getString("trader")), r.getLong("sealed"), r.getLong("due"),
                    r.getObject("delivered") == null ? null : r.getLong("delivered"),
                    r.getObject("expires") == null ? null : r.getLong("expires"));
        }

        State state(long now) {
            if (sent == null || now < sent) return State.SEARCHING;
            return now >= expires ? State.EXPIRED : State.READY;
        }
    }

    private static final Gson JSON = new Gson();
    private static final String BATCHES = """
            SELECT b.*,r.sealed FROM return_batches b JOIN insured_raids r ON r.raid=b.raid
            """;
    private final AdmissionSql sql;
    private final HandoffLedger handoffs;
    private final AdmissionInventory inventory;

    InsuranceMail(AdmissionSql sql, HandoffLedger handoffs, AdmissionInventory inventory) {
        this.sql = sql;
        this.handoffs = handoffs;
        this.inventory = inventory;
    }

    int deliver(long now) throws SQLException {
        int count = 0;
        for (var d : sql.list(BATCHES + " WHERE b.delivered IS NULL AND b.due<=?", Delivery::read, now)) {
            count += sql.update("UPDATE return_batches SET delivered=?,expires=? WHERE batch=? AND delivered IS NULL",
                    now, Math.addExact(now, d.trader.retentionSeconds), d.batch);
        }
        return count;
    }

    List<Batch> inbox(UUID player, long now) throws SQLException {
        var entries = new ArrayList<Batch>();
        for (var d : sql.list(BATCHES + " WHERE b.player=? ORDER BY b.due,b.batch", Delivery::read, player)) {
            var pieces = sql.list("SELECT item,claimed FROM field_archive WHERE batch=? ORDER BY item",
                    rs -> new Piece(new ItemId(uuid(rs, "item")), rs.getString("claimed") != null
                            ? State.CLAIMED : d.state(now)), d.batch);
            entries.add(new Batch(d.batch, d.raid, d.trader, d.sealed, d.due, d.sent, d.expires, pieces));
        }
        return List.copyOf(entries);
    }

    /** Only fetch currently claimable originals. Uninsured neighbours and former owners are out of scope. */
    private List<ItemInstance> attachments(UUID player, UUID batch, long now) throws SQLException {
        return sql.list("""
                SELECT i.* FROM return_batches b JOIN insured_raids r ON r.raid=b.raid
                JOIN field_archive a ON a.batch=b.batch AND a.raid=b.raid
                JOIN items i ON i.id=a.item AND i.root=r.vault
                WHERE b.player=? AND b.batch=? AND b.delivered<=? AND b.expires>?
                    AND a.claimed IS NULL AND a.burial IS NULL ORDER BY i.id
                """, rs -> inventory.entry(rs).item(), player, batch, now, now);
    }

    Mailbox mailbox(UUID player, long now) throws SQLException {
        var letters = new ArrayList<Letter>();
        for (var d : sql.list(BATCHES + " WHERE b.player=? AND b.delivered<=? ORDER BY b.expires,b.batch",
                Delivery::read, player, now)) {
            var counts = sql.one("SELECT count(*),count(claimed) FROM field_archive WHERE batch=?",
                    r -> new int[]{r.getInt(1), r.getInt(2)}, d.batch);
            int remaining = counts[0] - counts[1];
            boolean expired = now >= d.expires;
            List<ItemInstance> ready = expired ? List.of() : attachments(player, d.batch, now);
            if (!expired && ready.size() != remaining) throw new SQLException("Missing insurance attachment");
            letters.add(new Letter(d.batch, d.trader, d.sent, d.expires, counts[1], expired ? remaining : 0, ready));
        }
        return new Mailbox(now, letters);
    }

    private Delivery available(UUID player, Claim c, long now) throws SQLException {
        var d = sql.find(BATCHES + " WHERE b.batch=? AND b.player=?", Delivery::read, c.batch(), player)
                .orElseThrow(() -> reject(FORBIDDEN));
        if (d.state(now) == State.SEARCHING) throw reject(NOT_READY);
        if (d.state(now) == State.EXPIRED) throw reject(EXPIRED);
        return d;
    }

    Estimate preview(UUID player, Claim c, long now) throws SQLException {
        var d = available(player, c, now);
        var originals = new HashMap<ItemId, ItemInstance>();
        for (var item : attachments(player, d.batch, now)) originals.put(item.id(), item);
        return handoffs.estimate(player, c, originals);
    }

    private static Scav.Command transfer(Claim c) {
        return new Scav.Command(c.request(), c.request(), 0, Scav.Action.TRANSFER, c.items());
    }

    Optional<Scav.Receipt> prior(UUID player, Claim c) throws SQLException {
        var old = sql.find("SELECT * FROM insurance_claims WHERE request=?", rs -> {
            if (!player.equals(uuid(rs, "player"))) throw reject(FORBIDDEN);
            if (!c.equals(JSON.fromJson(rs.getString("command"), Claim.class))) throw reject(REQUEST_CONFLICT);
            return true;
        }, c.request());
        if (old.isEmpty()) return Optional.empty();
        return Optional.of(handoffs.previous(player, transfer(c)).orElseThrow(() -> new SQLException("Missing mail log")));
    }

    Scav.Receipt collect(UUID player, Claim c, long now, Runnable moved) throws SQLException {
        var d = available(player, c, now);
        if (sql.integer("SELECT count(*) FROM handoff_log WHERE request=?", c.request()) != 0
                || sql.integer("SELECT count(*) FROM participants WHERE id=?", c.request()) != 0) throw reject(REQUEST_CONFLICT);
        sql.update("INSERT INTO insurance_claims VALUES(?,?,?,?,?)", c.request(), player, c.batch(), now, JSON.toJson(c));
        var vault = sql.one("SELECT vault FROM insured_raids WHERE raid=?", rs -> root(rs, "vault"), d.raid);
        var source = handoffs.createClaim(c.request(), player);
        for (var id : c.items()) {
            if (sql.update("UPDATE field_archive SET claimed=? WHERE batch=? AND item=? AND claimed IS NULL",
                    c.request(), c.batch(), id.value()) != 1) throw reject(VERSION_CHANGED);
            if (sql.update("UPDATE items SET root=?,version=version+1 WHERE id=? AND root=?",
                    source.value(), id.value(), vault.value()) != 1) throw new SQLException("Missing return");
        }
        sql.update("UPDATE roots SET version=version+1 WHERE id=?", vault.value());
        return handoffs.apply(player, transfer(c), now, moved);
    }

    void audit() throws SQLException {
        for (var d : sql.list(BATCHES, Delivery::read)) {
            long wait = d.due - d.sealed;
            if (d.sealed < 1 || wait < d.trader.minimumSeconds || wait > d.trader.maximumSeconds
                    || d.sent != null && d.expires - d.sent != d.trader.retentionSeconds
                    || sql.integer("SELECT count(*) FROM field_archive WHERE batch=?", d.batch) == 0) {
                throw new SQLException("Bad insurance timing or empty return");
            }
        }
        if (sql.integer("""
                SELECT count(*) FROM field_archive a JOIN insured_raids r ON r.raid=a.raid
                LEFT JOIN participants p ON p.raid=a.raid AND p.scav=0
                    AND EXISTS(SELECT 1 FROM insured_entry e WHERE e.actor=p.id AND e.item=a.item)
                LEFT JOIN insured_entry i ON i.actor=p.id AND i.item=a.item
                LEFT JOIN insurance_orders o ON o.request=i.request
                LEFT JOIN return_batches b ON b.batch=a.batch
                LEFT JOIN burials t ON t.event=a.burial
                JOIN items x ON x.id=a.item
                WHERE ((a.burial IS NULL AND r.enabled=1 AND i.request IS NOT NULL)<>(a.batch IS NOT NULL))
                    OR (b.batch IS NOT NULL AND (b.raid<>a.raid OR b.player<>p.player OR b.trader<>o.trader))
                    OR (a.burial IS NULL AND r.sealed IS NULL) OR t.raid<>a.raid
                    OR (a.claimed IS NULL AND x.version<>a.revision+1)
                """) != 0) throw new SQLException("Invalid return eligibility");
        for (var c : sql.list("""
                SELECT c.*,b.player AS recipient,b.delivered,b.expires FROM insurance_claims c
                JOIN return_batches b ON b.batch=c.batch
                """, rs -> {
            var claim = JSON.fromJson(rs.getString("command"), Claim.class);
            if (!uuid(rs, "recipient").equals(uuid(rs, "player")) || !uuid(rs, "batch").equals(claim.batch())
                    || !uuid(rs, "request").equals(claim.request()) || rs.getObject("delivered") == null
                    || rs.getLong("taken") < rs.getLong("delivered") || rs.getLong("taken") >= rs.getLong("expires")) {
                throw new SQLException("Invalid mail receipt");
            }
            return Map.entry(uuid(rs, "player"), claim);
        })) {
            var claim = c.getValue();
            var claimed = sql.list("SELECT item FROM field_archive WHERE claimed=? AND batch=?",
                    rs -> new ItemId(uuid(rs, "item")), claim.request(), claim.batch());
            if (!new HashSet<>(claimed).equals(new HashSet<>(claim.items())) || prior(c.getKey(), claim).isEmpty()
                    || sql.integer("SELECT count(*) FROM handoffs WHERE mail=? AND player=?", claim.request(), c.getKey()) != 1) {
                throw new SQLException("Missing claimed piece or tray");
            }
        }
    }
}
