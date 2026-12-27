package io.github.nanamimanatsu.mceft.storage;

import com.google.gson.Gson;
import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.storage.Admission.Entry;
import io.github.nanamimanatsu.mceft.storage.Insurance.*;

import java.sql.SQLException;
import java.util.*;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.reject;
import static io.github.nanamimanatsu.mceft.storage.AdmissionInventory.uuid;

/** Trial price list and opening balances. No access to a live economy or an unclaimed attachment. */
final class InsurancePricing {
    private static final Gson JSON = new Gson();
    private final AdmissionSql sql;
    private final AdmissionLedger admissions;

    InsurancePricing(AdmissionSql sql, AdmissionLedger admissions) {
        this.sql = sql;
        this.admissions = admissions;
    }

    private Map<String, Long> prices = Map.of();

    void priceList(Map<String, Long> values) {
        for (var entry : values.entrySet()) {
            price(entry.getKey()); // Only templates already eligible for the trial.
            if (entry.getValue() <= 0) throw new IllegalArgumentException("Invalid trial price");
        }
        prices = values;
    }

    private static long price(String template) {
        return switch (template) {
            case "mceft:canvas_pack" -> 18_397;
            case "mceft:cell" -> 101;
            case "mceft:field_rig" -> 1_333;
            case "mceft:safe_case" -> 12_001;
            case "mceft:ceramic_bead" -> 31;
            case "mceft:flask" -> 111;
            default -> throw reject(FORBIDDEN);
        };
    }

    boolean enabled(String map) throws SQLException {
        return sql.find("SELECT enabled FROM insurance_rule WHERE map=?", rs -> rs.getBoolean(1), map)
                .orElseThrow(() -> reject(WRONG_TEMPLATE));
    }

    long balance(UUID player) throws SQLException {
        return sql.find("""
                SELECT a.funding-coalesce(sum(o.paid),0) FROM insurance_accounts a
                LEFT JOIN insurance_orders o ON o.player=a.player WHERE a.player=? GROUP BY a.player
                """, rs -> rs.getLong(1), player).orElseThrow(() -> reject(FORBIDDEN));
    }

    Quote quote(UUID player, Trader trader, List<ItemId> ids) throws SQLException {
        var map = FieldTemplate.DEPOT.map();
        int tier = sql.find("SELECT tier FROM insurance_accounts WHERE player=?", rs -> rs.getInt(1), player)
                .orElseThrow(() -> reject(FORBIDDEN));
        var profile = admissions.inventory.profile(player);
        var gear = admissions.inventory.stock(profile.equipment(), profile.slots());
        var byId = new HashMap<ItemId, Entry>();
        for (var e : gear.entries()) byId.put(e.item().id(), e);
        var lines = new ArrayList<Line>();
        long total = 0;
        for (var id : Insurance.selection(ids)) {
            var e = byId.get(id);
            if (e == null) throw reject(FORBIDDEN);
            var old = sql.find("""
                    SELECT o.trader FROM policies p JOIN insurance_orders o ON o.request=p.request
                    WHERE p.player=? AND p.item=? AND p.ended IS NULL
                    """, rs -> Trader.valueOf(rs.getString(1)), player, id.value()).orElse(null);
            String key = e.item().template().key();
            long base = prices.getOrDefault(key, price(key));
            long fee = old == null ? trader.fee(base, tier) : 0;
            lines.add(new Line(id, e.item().version(), base, fee, old));
            total = Math.addExact(total, fee);
        }
        return new Quote(player, map, enabled(map), gear.version(), trader, tier, lines, total);
    }

    Optional<Purchase> prior(UUID player, UUID request, Quote quote) throws SQLException {
        return sql.find("SELECT * FROM insurance_orders WHERE request=?", rs -> {
            if (!player.equals(uuid(rs, "player"))) throw reject(FORBIDDEN);
            if (!quote.equals(JSON.fromJson(rs.getString("quote"), Quote.class))) throw reject(REQUEST_CONFLICT);
            return new Purchase(request, quote);
        }, request);
    }

    Purchase buy(UUID player, UUID request, Quote expected, Runnable paid) throws SQLException {
        var current = quote(player, Objects.requireNonNull(expected.trader()), expected.lines().stream().map(Line::id).toList());
        if (!current.equals(expected)) throw reject(VERSION_CHANGED);
        if (current.total() <= 0) throw reject(FORBIDDEN);
        if (balance(player) < current.total()) throw reject(INSUFFICIENT_FUNDS);
        sql.update("INSERT INTO insurance_orders VALUES(?,?,?,?,?)", request, player, current.trader().name(),
                JSON.toJson(current), current.total());
        paid.run();
        for (var line : current.lines()) {
            if (line.previous() == null) sql.update("INSERT INTO policies VALUES(?,?,?,NULL)", request, player, line.id().value());
        }
        return new Purchase(request, current);
    }

    void audit() throws SQLException {
        for (var player : sql.list("SELECT player FROM insurance_accounts", rs -> uuid(rs, "player"))) {
            if (balance(player) < 0) throw new SQLException("Insurance overdraft");
        }
        for (var purchase : sql.list("SELECT * FROM insurance_orders", rs -> {
            var q = JSON.fromJson(rs.getString("quote"), Quote.class);
            if (!q.player().equals(uuid(rs, "player")) || !q.trader().name().equals(rs.getString("trader"))
                    || q.total() != rs.getLong("paid")) throw new SQLException("Insurance order mismatch");
            return new Purchase(uuid(rs, "request"), q);
        })) {
            var q = purchase.quote();
            var covered = new HashSet<>(sql.list("SELECT item FROM policies WHERE request=? AND player=?",
                    rs -> new ItemId(uuid(rs, "item")), purchase.request(), q.player()));
            long total = 0;
            for (var line : q.lines()) {
                long expected = line.previous() == null ? q.trader().fee(line.base(), q.tier()) : 0;
                if (line.fee() != expected || covered.remove(line.id()) != (line.previous() == null)) {
                    throw new SQLException("Invalid insurance line");
                }
                total = Math.addExact(total, expected);
            }
            if (total != q.total() || !covered.isEmpty()) throw new SQLException("Incorrect premium");
        }
    }
}
