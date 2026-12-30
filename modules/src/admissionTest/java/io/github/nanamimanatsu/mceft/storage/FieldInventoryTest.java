package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.domain.Placement;
import io.github.nanamimanatsu.mceft.domain.Placement.Grid;
import io.github.nanamimanatsu.mceft.storage.Admission.Stock;
import io.github.nanamimanatsu.mceft.storage.Loot.*;
import io.github.nanamimanatsu.mceft.storage.LootStore.Cut;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;

import static io.github.nanamimanatsu.mceft.domain.Placement.Rotation.*;
import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

class FieldInventoryTest extends InsuranceFixture {
    private static final Rearrange TUCK = new Rearrange(1, CELL, RIG, grid("right", 0));

    @Override AdmissionStore trial(boolean fresh) throws Exception {
        var s = fresh ? AdmissionStore.createFieldInventory(file, catalog, 32)
                : AdmissionStore.openFieldInventory(file, catalog, 32);
        await(s.maintenance().configure(END));
        return s;
    }

    private static void checkContents(Stock stock) {
        assertEquals(7, stock.entries().size());
        var cell = find(stock, CELL);
        assertEquals(RIG, cell.placement().parent());
        assertEquals(TUCK.target(), cell.placement().position());
        assertEquals(72, cell.item().chargePercent().orElseThrow());
        var flask = find(stock, FLASK);
        assertEquals(17, flask.item().remaining());
        assertEquals(92, flask.item().durability());
        assertEquals(RIG, find(stock, NESTED).placement().parent());
    }

    @Test void twoDropsOnOneVersionThenReconnectRestartAndSettleOnlyOnce() throws Exception {
        enter();
        var listener = await(fields.subscribe(a, key));
        var before = carried(a);
        var firstDrop = loot.rearrange(a, listener, TUCK);
        var competing = loot.rearrange(a, listener, new Rearrange(1, FLASK, RIG, TUCK.target()));
        var after = await(firstDrop).carried();
        rejects(VERSION_CHANGED, competing);
        rejects(VERSION_CHANGED, loot.rearrange(a, listener, TUCK));
        assertEquals(before.version() + 1, after.version());
        assertEquals(find(before, CELL).item().version() + 1, find(after, CELL).item().version());
        assertEquals(0, near(a).version());
        checkContents(after);
        await(store.disconnect(a));
        a = await(store.connect(A));
        assertEquals(after, carried(a));
        var fresh = await(fields.subscribe(a, key));
        var turn = new Rearrange(2, FLASK, BAG, new Grid("main", 1, 2, QUARTER_TURN));
        rejects(STALE_CONNECTION, loot.rearrange(a, listener, turn));
        var moved = await(loot.rearrange(a, fresh, turn)).carried();
        restart();
        assertEquals(moved, carried(a));
        var current = await(fields.subscribe(a, key));
        var id = current.actor();
        at(a, EXIT);
        time(10_000);
        var result = read(a, id);
        assertEquals(result, read(a, id));
        var home = home(a);
        assertEquals(1, home.stash().entries().size());
        assertTrue(find(home.stash(), HOME).foundInRaid());
        checkContents(home.equipment());
        assertEquals(turn.target(), find(home.equipment(), FLASK).placement().position());
        assertInstanceOf(Admission.Rejected.class, failure(loot.rearrange(a, current, TUCK)));
        restart();
        assertEquals(home, home(a));
        assertEquals(result, read(a, id));
    }

    @Test void badCellsForeignIdsEquippedRootsAndStaleSubscriptionsAreReadOnly() throws Exception {
        enter();
        var old = await(fields.subscribe(a, key));
        var live = await(fields.subscribe(a, key));
        var other = await(fields.subscribe(b, key));
        var before = carried(a);
        rejects(STALE_CONNECTION, loot.rearrange(a, old, TUCK));
        rejects(STALE_CONNECTION, loot.rearrange(b, live, TUCK));
        rejects(FORBIDDEN, loot.rearrange(b, other, TUCK));
        for (var move : List.of(
                new Rearrange(1, BAG, SAFE, grid("main", 0)),
                new Rearrange(1, CELL, CELL, grid("main", 0)),
                new Rearrange(1, CELL, AWAY, grid("main", 0)),
                new Rearrange(1, HOME, BAG, grid("main", 0)),
                new Rearrange(1, CELL, BAG, grid("main", 0)))) {
            rejects(FORBIDDEN, loot.rearrange(a, live, move));
        }
        for (var move : List.of(
                new Rearrange(1, CELL, BAG, grid("side", 0)),
                new Rearrange(1, CELL, BAG, grid("missing", 0)),
                new Rearrange(1, CELL, BAG, grid("main", Integer.MAX_VALUE)),
                new Rearrange(1, CELL, RIG, new Grid("right", 0, 0, QUARTER_TURN)),
                new Rearrange(1, CELL, RIG, new Grid("right", 0, 1, NORMAL)),
                new Rearrange(1, FLASK, RIG, grid("left", 0)))) {
            rejects(NO_ROOM, loot.rearrange(a, live, move));
        }
        assertEquals(before, carried(a));
        assertTrue(carried(b).entries().isEmpty());
    }

    @Test void bagTransferAndInnerMoveSerializeAndDoNotRevealHiddenContents() throws Exception {
        enter();
        var giver = await(fields.subscribe(a, key));
        var receiver = await(fields.subscribe(b, key));
        var moved = loot.rearrange(a, giver, TUCK);
        var collision = loot.move(a, actor(0), dropA());
        checkContents(await(moved).carried());
        rejects(VERSION_CHANGED, collision);
        await(loot.move(a, actor(0), new Move(id(370), key, Direction.DROP, BAG, 1, 2, 0)));
        await(loot.move(b, actor(1), takeB()));
        var hidden = new Rearrange(2, CELL, BAG, grid("main", 0));
        rejects(FORBIDDEN, loot.rearrange(b, receiver, hidden));
        rejects(FORBIDDEN, loot.rearrange(a, giver, new Rearrange(3, CELL, SAFE, grid("main", 1))));
        assertEquals(1, carried(b).entries().size());
        restart();
        assertEquals(1, carried(b).entries().size());
        assertEquals(2, carried(a).entries().size());
    }

    @Test void markerRepackedFromSecureTravelsWithItsBagAndOnlyLosesItsMarkAtQuickExit() throws Exception {
        enter();
        var sample = collect();
        at(a, HALL);
        var listener = await(fields.subscribe(a, key));
        var target = new Grid("main", 3, 2, NORMAL);
        var moved = await(loot.rearrange(a, listener, new Rearrange(2, sample, BAG, target)));
        assertTrue(find(moved.carried(), sample).foundInRaid());
        await(loot.move(a, actor(0), new Move(id(371), key, Direction.DROP, BAG, 1, 3, 0)));
        restart();
        assertTrue(near(b).revealed().isEmpty());
        await(loot.begin(b, actor(1), bag()));
        time(8_000);
        await(loot.move(b, actor(1), takeB()));
        assertTrue(find(carried(b), sample).foundInRaid());
        at(b, EXIT);
        time(18_000);
        var out = find(home(b).equipment(), sample);
        assertFalse(out.foundInRaid());
        assertEquals(new Placement(sample, BAG, target),out.placement());
        restart();
        assertEquals(out, find(home(b).equipment(), sample));
    }

    @Test void secureCaseIsDecidedAtSettlementAndNotAtAdmission() throws Exception {
        enter();
        var listener = await(fields.subscribe(a, key));
        var target = grid("main", 2);
        await(loot.rearrange(a, listener, new Rearrange(1, CELL, SAFE, target)));
        run = await(fields.sample(run.stamp(), listener.actor(), HALL, 20));
        var secure = home(a).equipment();
        assertEquals(3, secure.entries().size());
        assertEquals(new Placement(CELL, SAFE, target), find(secure, CELL).placement());
        assertFalse(find(secure, CELL).foundInRaid());
        restart();
        assertEquals(secure, home(a).equipment());
    }

    public static void main(String[] args) throws Exception {
        var file = Path.of(args[0]);
        var catalog = ItemCatalog.load(file.getParent().resolve("templates"));
        var stop = Cut.valueOf(args[1]);
        try (var store = new AdmissionStore(file, catalog, 4, false, ignored -> {}, 8, point -> {
            if (point == stop) Runtime.getRuntime().halt(AdmissionCrashTest.CRASH);
        })) {
            var session = await(store.connect(A));
            var run = await(store.fields().inspect(FieldTemplate.WEST));
            await(store.fields().verify(run.stamp(), true));
            // Keep a committed tick in the WAL across all cuts, even before the grid update commits.
            await(store.fields().advance(run.stamp(), 500));
            await(store.loot().rearrange(session, await(store.fields().subscribe(session, run.key())), TUCK));
        }
        throw new AssertionError("Missed probe");
    }

    private void interrupt(Cut cut) throws Exception {
        enter();
        var before = carried(a);
        closePool();
        AdmissionCrashTest.crashChild(getClass(), file, cut);
        restart();
        var listener = await(fields.subscribe(a, key));
        assertEquals(500, run.scene().elapsedMs());
        if (cut == Cut.AFTER_COMMIT) rejects(VERSION_CHANGED, loot.rearrange(a, listener, TUCK));
        else {
            assertEquals(before, carried(a));
            await(loot.rearrange(a, listener, TUCK));
        }
        restart();
        assertEquals(2, carried(a).version());
        checkContents(carried(a));
    }

    @Test void cutBetweenReparentAndVersions() throws Exception { interrupt(Cut.REPARENTED); }
    @Test void cutBeforeCommit() throws Exception { interrupt(Cut.BEFORE_COMMIT); }
    @Test void cutAfterCommit() throws Exception { interrupt(Cut.AFTER_COMMIT); }
}
