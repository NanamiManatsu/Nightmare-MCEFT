package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;
import io.github.nanamimanatsu.mceft.storage.Loot.*;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.*;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Loot.Direction.*;
import static org.junit.jupiter.api.Assertions.*;

class LootRaceTest extends LootFixture {
    @Test void firstMessageWinsWhenOwnerPicksUpFirst() throws Exception { ordered(false); }
    @Test void firstMessageWinsWhenPartnerPicksUpFirst() throws Exception { ordered(true); }

    private void ordered(boolean partner) throws Exception {
        drop();
        await(loot.begin(b, bag()));
        time(3_000);
        var first = partner ? loot.move(b, takeB()) : loot.move(a, takeA());
        var second = partner ? loot.move(a, takeA()) : loot.move(b, takeB());
        var result = await(first);
        rejects(VERSION_CHANGED, second);
        assertEquals(new Result(id(partner ? 103 : 102), 3, partner ? 2 : 3, 2), result);
        assertTrue(near(a).drops().isEmpty());
        await(store.disconnect(a));
        rejects(STALE_CONNECTION, loot.move(a, takeA()));
        a = await(store.connect(A));
        assertEquals(result, await(loot.move(partner ? b : a, partner ? takeB() : takeA())));
        assertTrue(carried(partner ? a : b).entries().stream().noneMatch(e -> e.item().id().equals(BAG)));
        var won = carried(partner ? b : a);
        assertEquals(72, find(won, CELL).item().chargePercent().orElseThrow());
        assertEquals(1, find(won, CELL).item().version());
        assertEquals(BAG, find(won, CELL).placement().parent());
        assertEquals(3, find(won, BAG).item().version());
        closePool();
        try (var sql = new AdmissionSql(file, false, 3)) {
            assertEquals(2, sql.integer("SELECT count(*) FROM loot_moves"));
            assertEquals(9, sql.integer("SELECT count(*) FROM items"));
            assertEquals(1, sql.integer("SELECT count(*) FROM items WHERE id=? AND parent=? AND charge=72",
                    CELL.value(), BAG.value()));
            assertEquals(1, sql.integer("SELECT count(*) FROM items WHERE id=? AND root=?", BAG.value(), won.id().value()));
        }
    }

    private CompletionStage<Result> race(CyclicBarrier gate, Session session, Move move) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                gate.await(5, TimeUnit.SECONDS);
            } catch (Exception e) { throw new CompletionException(e); }
            return await(loot.move(session, move));
        });
    }

    @Test void simultaneousClaimAndRetransmitHaveOneWinner() throws Exception {
        drop();
        var gate = new CyclicBarrier(2);
        var f = race(gate, a, takeA());
        var g = race(gate, b, takeB());
        List<Result> successes = new ArrayList<>();
        for (var future : List.of(f, g)) {
            try {
                successes.add(await(future));
            } catch (CompletionException e) {
                assertEquals(VERSION_CHANGED, assertInstanceOf(Rejected.class, e.getCause()).reason());
            }
        }
        assertEquals(1, successes.size());
        boolean owner = successes.getFirst().request().equals(takeA().request());
        restart();
        assertEquals(successes.getFirst(), await(loot.move(owner ? a : b, owner ? takeA() : takeB())));
        assertTrue(near(b).drops().isEmpty());
        assertEquals(2, near(a).version());
        assertEquals(3, find(carried(owner ? a : b), BAG).item().version());
        assertTrue(carried(owner ? b : a).entries().stream().noneMatch(e -> e.item().id().equals(BAG)));
    }

    @Test void unauthorizedReplaysAndStaleVersionsNeverChangeTheWinner() throws Exception {
        drop();
        rejects(REQUEST_CONFLICT, loot.move(b, dropA()));
        rejects(REQUEST_CONFLICT, loot.move(a, new Move(id(101), key, TAKE, BAG, 2, 2, 1)));
        rejects(VERSION_CHANGED, loot.move(b, new Move(id(91), key, TAKE, BAG, 1, 1, 1)));
        rejects(VERSION_CHANGED, loot.move(b, new Move(id(91), key, TAKE, BAG, 2, 2, 1)));
        rejects(VERSION_CHANGED, loot.move(b, new Move(id(91), key, TAKE, BAG, 2, 1, 0)));
        rejects(FORBIDDEN, loot.move(b, new Move(id(91), key, TAKE, CELL, 1, 1, 1)));
        rejects(FORBIDDEN, loot.move(a, new Move(id(92), key, DROP, SAFE, 1, 2, 1)));
        rejects(FORBIDDEN, loot.move(a, new Move(id(93), key, DROP, IN_SAFE, 1, 2, 1)));
        var old = bag();
        var success = await(loot.move(b, takeB()));
        var next = new Move(id(104), key, DROP, BAG, 3, 2, 2);
        await(loot.move(b, next));
        rejects(VERSION_CHANGED, loot.begin(b, old));
        rejects(VERSION_CHANGED, loot.move(a, takeA()));
        assertEquals(success, await(loot.move(b, takeB())));
        assertEquals(3, near(a).version());
        assertEquals(4, near(a).drops().getFirst().entry().item().version());
        assertTrue(revealed(b).isEmpty());
        assertEquals(4, revealed(a).size());
    }

    @Test void connectionFieldAndBodyCannotBeSubstituted() throws Exception {
        drop();
        var other = team(2);
        var separate = start(other);
        var c = other.leader();
        await(fields.move(c, separate.stamp(), HALL));
        assertTrue(await(loot.nearby(c, separate.key())).drops().isEmpty());
        rejects(FORBIDDEN, loot.nearby(c, key));
        rejects(FORBIDDEN, loot.move(c, takeB()));
        rejects(FORBIDDEN, loot.begin(c, bag()));
        rejects(STALE_FIELD, loot.nearby(b, new Key(key.dimension(), 2, key.raid())));
        var t = bag();
        at(b, EXIT);
        assertTrue(near(b).drops().isEmpty());
        rejects(FORBIDDEN, loot.begin(b, t));
        rejects(FORBIDDEN, loot.move(b, takeB()));
        at(b, HALL);
        await(loot.begin(b, t));
        run = await(fields.sample(run.stamp(), run.scene().bodies().getLast().participation(), HALL, 20));
        rejects(FORBIDDEN, loot.move(b, takeB()));
        rejects(FORBIDDEN, loot.nearby(b, key));
        time(END);
        rejects(FIELD_BUSY, loot.move(a, takeA()));
    }

    @Test void doorAndRangeAreRecheckedOnTheServer() throws Exception {
        enter();
        at(a, new Point(2.5, 64, 7.5));
        at(b, new Point(3.5, 64, 7.5));
        await(loot.move(a, dropA()));
        rejects(FORBIDDEN, loot.move(b, takeB()));
        run = await(fields.environment(run.stamp(), Weather.CLEAR, true, false, false));
        assertEquals(1, near(b).drops().size());
        await(loot.begin(b, bag()));
        run = await(fields.environment(run.stamp(), Weather.CLEAR, false, false, false));
        assertTrue(await(loot.searching(b, key)).isEmpty());
        run = await(fields.environment(run.stamp(), Weather.CLEAR, true, false, false));
        at(b, new Point(3.801, 64, 7.5));
        rejects(FORBIDDEN, loot.move(b, takeB()));
        at(b, new Point(3.8, 64, 7.5));
        await(loot.move(b, takeB()));
        assertEquals(1, carried(b).entries().size());
    }

    @Test void mismatchedSchemaAndDamagedHistoryFailClosed() throws Exception {
        drop();
        closePool();
        assertThrows(SQLException.class, () -> AdmissionStore.openFields(file, catalog, 4));
        assertThrows(SQLException.class, () -> AdmissionStore.open(file, catalog, 4));
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + file); var q = db.createStatement()) {
            assertEquals(1, q.executeUpdate("DELETE FROM loot_moves"));
        }
        assertThrows(SQLException.class, () -> AdmissionStore.openLoot(file, catalog, 4));
        var oldFile = dir.resolve("v2.sqlite");
        try (var old = AdmissionStore.createFields(oldFile, catalog, 4)) {
            assertThrows(IllegalStateException.class, old::loot);
        }
        assertThrows(SQLException.class, () -> AdmissionStore.openLoot(oldFile, catalog, 4));
        try (var old = AdmissionStore.openFields(oldFile, catalog, 4)) {
            assertNotNull(old.fields());
        }
    }
}
