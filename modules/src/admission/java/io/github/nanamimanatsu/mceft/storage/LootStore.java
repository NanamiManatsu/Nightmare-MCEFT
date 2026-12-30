package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;
import io.github.nanamimanatsu.mceft.storage.Loot.*;

import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.random.RandomGenerator;
import java.util.stream.Collectors;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.reject;
import static io.github.nanamimanatsu.mceft.storage.Loot.Direction.DROP;

/** Runs entirely on the admission writer. Only the server advances time, supplies effective skills and rolls costs. */
public final class LootStore {
    enum Cut { REPARENTED, BEFORE_COMMIT, AFTER_COMMIT }
    private final AdmissionStore store;
    private final AdmissionSql sql;
    private final AdmissionLedger ledger;
    private final LootLedger loot;
    private final Consumer<Cut> probe;
    private final Map<UUID, Job> jobs = new HashMap<>();
    private Function<UUID, Skills> levels = actor -> Skills.BASE;
    private RandomGenerator random = RandomGenerator.getDefault();

    LootStore(AdmissionStore store, AdmissionSql sql, AdmissionLedger ledger, Consumer<Cut> probe) {
        this.store = store;
        this.sql = sql;
        this.ledger = ledger;
        this.loot = ledger.loot;
        this.probe = probe;
    }

    // Host wiring before admitting players. No corresponding player command.
    void configure(Function<UUID, Skills> skills, RandomGenerator rolls) {
        levels = Objects.requireNonNull(skills);
        random = Objects.requireNonNull(rolls);
    }

    private record Access(UUID player, Receipt receipt, FieldRun run, Point position) {
        UUID actor() { return receipt.participation(); }
        boolean canReach(Point point) { return point != null && Loot.reachable(position, point, run.scene().open()); }
    }

    private Access access(UUID player, FieldRun run) throws SQLException {
        var receipt = ledger.current(player).orElseThrow(() -> reject(FORBIDDEN));
        if (!receipt.raid().equals(run.key().raid())) throw reject(FORBIDDEN);
        var body = run.scene().body(receipt.participation());
        if (body.outcome() != Outcome.ALIVE) throw reject(FORBIDDEN);
        return new Access(player, receipt, run, body.position());
    }

    private Access access(Session session, Key key) throws SQLException {
        UUID who = store.player(session);
        return access(who, store.fields().live(key));
    }

    private Stock carried(Access a) throws SQLException {
        return ledger.inventory.stock(a.receipt.carried(), ledger.inventory.profile(a.player).slots());
    }

    private Stock visible(Access a, LootLedger.Ground ground) throws SQLException {
        return loot.visible(a.actor(), ground.stock(), id -> a.canReach(ground.points().get(id)));
    }

    public CompletionStage<Nearby> nearby(Session session, Key key) {
        return store.submit(() -> {
            var a = access(session, key);
            var g = loot.ground(key.raid(), a.receipt.ground());
            var visible = visible(a, g);
            var exterior = new ArrayList<Exterior>();
            var revealed = new ArrayList<Entry>();
            for (var e : visible.entries()) {
                var position = g.points().get(e.item().id());
                if (position == null) revealed.add(e);
                else exterior.add(new Exterior(position, e));
            }
            return new Nearby(key, visible.id(), visible.version(), exterior, revealed);
        });
    }

    private static Entry require(Stock stock, ItemId id, long expected) {
        var entry = stock.entries().stream().filter(e -> e.item().id().equals(id)).findFirst()
                .orElseThrow(() -> reject(FORBIDDEN));
        if (entry.item().version() != expected) throw reject(VERSION_CHANGED);
        return entry;
    }

    private void requireActor(Access access, UUID actor) {
        // On a same-raid role change both the connection and the field key can legitimately be identical.
        if ((actor != null || sql.scav()) && !access.actor().equals(actor)) throw reject(FORBIDDEN);
    }

    /** Subscription and root revision are both consumed on the writer, never checked on an earlier tick. */
    public CompletionStage<InRaid> rearrange(Session session, FieldStore.Listener listener, Rearrange m) {
        return store.submit(() -> {
            if (!sql.rearranges()) throw reject(FORBIDDEN);
            store.fields().requireListener(session, listener);
            var a = access(session, listener.key());
            requireActor(a, listener.actor());
            var result = sql.transaction(() -> {
                var profile = ledger.inventory.profile(a.player);
                var stock = ledger.inventory.stock(a.receipt.carried(), profile.slots());
                loot.rearrange(a.receipt, profile, stock, m, () -> probe.accept(Cut.REPARENTED));
                var updated = (InRaid) ledger.view(a.player);
                probe.accept(Cut.BEFORE_COMMIT);
                return updated;
            });
            jobs.values().removeIf(j -> j.player.equals(a.player)
                    && j.search.target().root().equals(a.receipt.carried()));
            probe.accept(Cut.AFTER_COMMIT);
            return result;
        });
    }

    public CompletionStage<Result> move(Session session, Move m) { return move(session, null, m); }

    public CompletionStage<Result> move(Session session, UUID actor, Move m) {
        return store.submit(() -> {
            UUID player = store.player(session);
            var fresh = sql.transaction(() -> {
                var a = access(session, m.key());
                requireActor(a, actor);
                if (loot.committed(a.actor(), m)) return false;
                var g = loot.ground(a.receipt.raid(), a.receipt.ground());
                var bag = carried(a);
                if (bag.version() != m.carriedVersion() || g.stock().version() != m.groundVersion()) {
                    throw reject(VERSION_CHANGED);
                }
                boolean drop = m.direction() == DROP;
                var source = drop ? bag : g.stock();
                var point = drop ? a.position : g.points().get(m.item());
                if (!a.canReach(point)) throw reject(FORBIDDEN);
                // Check direct ownership before inspecting the revision, even for guessed nested identifiers.
                var entry = source.entries().stream().filter(e -> e.placement().parent().equals(source.id())
                        && e.item().id().equals(m.item())).findFirst().orElseThrow(() -> reject(FORBIDDEN));
                String slot = StashService.equipmentSlot(entry.item().template());
                if (!("bag".equals(slot) || "rig".equals(slot))) throw reject(FORBIDDEN);
                loot.transfer(a.receipt, m, point, slot, () -> probe.accept(Cut.REPARENTED));
                ledger.audit();
                probe.accept(Cut.BEFORE_COMMIT);
                return true;
            });
            if (fresh) {
                jobs.values().removeIf(j -> j.search.target().key().equals(m.key())
                        && (j.search.target().root().equals(j.receipt.ground()) || j.player.equals(player)));
                probe.accept(Cut.AFTER_COMMIT);
            }
            return new Result(m.request(), m.itemVersion() + 1, m.carriedVersion() + 1, m.groundVersion() + 1);
        });
    }

    private record Job(UUID player, Receipt receipt, Search search, Skills skills, boolean opening) {}
    private record Remaining(boolean equipped, List<Entry> unknown) {}

    private Remaining remaining(Access a, Target t) throws SQLException {
        boolean equipped = t.root().equals(a.receipt.carried());
        Stock all, shown;
        if (equipped) {
            all = carried(a);
            shown = loot.visible(a.actor(), all, id -> true);
        } else if (t.root().equals(a.receipt.ground())) {
            var g = loot.ground(a.receipt.raid(), t.root());
            all = g.stock();
            shown = visible(a, g);
        } else throw reject(FORBIDDEN);
        if (t.rootVersion() != all.version()) throw reject(VERSION_CHANGED);
        var e = require(shown, t.container(), t.version());
        if (e.item().template().layout().isEmpty()) throw reject(FORBIDDEN);
        var seen = shown.entries().stream().map(row -> row.item().id()).collect(Collectors.toSet());
        return new Remaining(equipped, all.entries().stream()
                .filter(row -> row.placement().parent().equals(t.container()) && !seen.contains(row.item().id()))
                .toList());
    }

    private long delay(Skills skills, boolean equipped) {
        return skills.itemMs(random.nextInt(1, 3), equipped);
    }

    /** Empty means the current layer is already complete. No implicit recursive search. */
    public CompletionStage<Optional<Search>> begin(Session session, Target t) { return begin(session, null, t); }

    public CompletionStage<Optional<Search>> begin(Session session, UUID actor, Target t) {
        return store.submit(() -> {
            var a = access(session, t.key());
            requireActor(a, actor);
            var remaining = remaining(a, t);
            int active = 0;
            for (var j : jobs.values()) {
                if (!j.player.equals(a.player)) continue;
                if (j.search.target().equals(t)) return Optional.of(j.search);
                active++;
            }
            var skills = levels.apply(a.actor());
            if (active >= (skills.parallel() ? 2 : 1)) throw reject(SEARCH_BUSY);
            boolean opening = !loot.opened(a.actor(), t.container());
            if (!opening && remaining.unknown.isEmpty()) return Optional.empty();
            if (skills.lucky(random)) {
                sql.transaction(() -> {
                    loot.open(a.actor(), t.container());
                    for (var e : remaining.unknown) loot.discover(a.actor(), t.container(), e);
                    return null;
                });
                return Optional.empty();
            }
            long wait = opening ? Loot.OPEN_MS : delay(skills, remaining.equipped);
            var s = new Search(UUID.randomUUID(), t, a.run.scene().elapsedMs() + wait);
            jobs.put(s.handle(), new Job(a.player, a.receipt, s, skills, opening));
            return Optional.of(s);
        });
    }

    public CompletionStage<List<Search>> searching(Session session, Key key) {
        return store.submit(() -> {
            var a = access(session, key);
            return jobs.values().stream().filter(j -> j.receipt.equals(a.receipt)).map(Job::search).toList();
        });
    }

    public CompletionStage<Void> cancel(Session session, UUID handle) {
        return store.submit(() -> {
            UUID player = store.player(session);
            var j = jobs.get(handle);
            if (j != null && j.player.equals(player)) jobs.remove(handle);
            return null;
        });
    }

    void disconnect(UUID player) { jobs.values().removeIf(j -> j.player.equals(player)); }
    void invalidate(Key key) { jobs.values().removeIf(j -> j.search.target().key().equals(key)); }

    /** Sample on every authoritative field change, including crossing out of reach and immediately back. */
    Runnable simulate(FieldRun run) throws SQLException {
        if (jobs.isEmpty()) return () -> {};
        var next = new HashMap<>(jobs);
        for (var job : jobs.values()) {
            if (!job.search.target().key().equals(run.key())) continue;
            next.remove(job.search.handle());
            if (run.phase() != Phase.RUNNING) continue;
            try {
                var a = access(job.player, run);
                if (!a.receipt.equals(job.receipt)) continue;
                var updated = advance(a, job);
                if (updated != null) next.put(job.search.handle(), updated);
            } catch (Rejected refused) {
                if (refused.reason() != FORBIDDEN && refused.reason() != VERSION_CHANGED) throw refused;
            }
        }
        return () -> { jobs.clear(); jobs.putAll(next); };
    }

    private Job advance(Access a, Job job) throws SQLException {
        var t = job.search.target();
        var layer = remaining(a, t);
        long now = a.run.scene().elapsedMs(), due = job.search.dueMs();
        if (now < due) return job;
        if (job.opening) loot.open(a.actor(), t.container());
        boolean roll = job.opening;
        for (var entry : layer.unknown) {
            if (roll) due += delay(job.skills, layer.equipped);
            if (now < due) return new Job(a.player, a.receipt, new Search(job.search.handle(), t, due), job.skills, false);
            loot.discover(a.actor(), t.container(), entry);
            roll = true;
        }
        return null;
    }
}
