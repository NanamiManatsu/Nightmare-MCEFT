package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.*;
import io.github.nanamimanatsu.mceft.storage.Loot.*;
import org.junit.jupiter.api.Test;

import java.util.*;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

class LootSearchTest extends LootFixture {
    @Test void cancelDuringOpeningAndAfterFirstDiscovery() throws Exception {
        drop();
        assertEquals(1, near(b).drops().size());
        assertTrue(revealed(b).isEmpty());
        assertEquals(Set.of(CELL, FLASK, RIG, NESTED), Set.copyOf(revealed(a)));
        var s = await(loot.begin(b, bag())).orElseThrow();
        assertEquals(2_000, s.dueMs());
        assertEquals(s, await(loot.begin(b, bag())).orElseThrow());
        time(1_999);
        await(loot.cancel(b, s.handle()));
        time(2_100);
        assertTrue(revealed(b).isEmpty());
        assertEquals(4_100, await(loot.begin(b, bag())).orElseThrow().dueMs());
        time(4_100);
        await(loot.cancel(a, await(loot.searching(b, key)).getFirst().handle()));
        time(5_099);
        assertTrue(revealed(b).isEmpty());
        time(5_100);
        assertEquals(List.of(CELL), revealed(b));
        var cell = near(b).revealed().getFirst().item();
        assertEquals(72, cell.chargePercent().orElseThrow());
        assertEquals(1, cell.version());
        time(6_099);
        await(loot.cancel(b, await(loot.searching(b, key)).getFirst().handle()));
        time(6_200);
        assertEquals(7_200, await(loot.begin(b, bag())).orElseThrow().dueMs());
        time(8_200);
        assertEquals(List.of(CELL, FLASK, RIG), revealed(b));
        assertTrue(await(loot.searching(b, key)).isEmpty());
        assertTrue(await(loot.begin(b, bag())).isEmpty());
        assertEquals(17, near(b).revealed().get(1).item().remaining());
        assertEquals(92, near(b).revealed().get(1).item().durability());
    }

    @Test void cannotGuessNestedContentsOrBypassSearchByTakingAnUnopenedPack() throws Exception {
        drop();
        rejects(FORBIDDEN, loot.begin(b, new Target(key, near(b).ground(), 1, RIG, 0)));
        rejects(FORBIDDEN, loot.begin(b, new Target(key, near(b).ground(), 1, CELL, 1)));
        rejects(FORBIDDEN, loot.begin(b, new Target(key, near(b).ground(), 1, item(998), 1)));
        await(loot.move(b, takeB()));
        assertEquals(1, carried(b).entries().size());
        restart();
        assertEquals(1, carried(b).entries().size());
        var own = new Target(key, carried(b).id(), 2, BAG, 3);
        await(loot.begin(b, own));
        time(5_000);
        assertEquals(4, carried(b).entries().size());
        var rig = find(carried(b), RIG);
        await(loot.begin(b, new Target(key, carried(b).id(), 2, RIG, rig.item().version())));
        time(7_999);
        assertEquals(4, carried(b).entries().size());
        time(8_000);
        assertEquals(RIG, find(carried(b), NESTED).placement().parent());
        rejects(FORBIDDEN, loot.begin(a, own));
        restart();
        assertEquals(5, carried(b).entries().size());
    }

    @Test void interruptionPreservesOnlyFinishedStepsAndRevalidatesEveryFrame() throws Exception {
        drop();
        await(loot.begin(b, bag()));
        time(3_999);
        assertEquals(List.of(CELL), revealed(b));
        var old = b;
        b = await(store.connect(B));
        rejects(STALE_CONNECTION, loot.begin(old, bag()));
        assertEquals(4_999, await(loot.begin(b, bag())).orElseThrow().dueMs());
        time(4_998);
        restart();
        time(5_000);
        assertEquals(List.of(CELL), revealed(b));
        assertTrue(await(loot.searching(b, key)).isEmpty());
        await(loot.begin(b, bag()));
        at(b, EXIT);
        at(b, HALL);
        time(6_000);
        assertEquals(List.of(CELL), revealed(b));
        await(loot.begin(b, bag()));
        await(fields.verify(run.stamp(), false));
        rejects(FIELD_UNVERIFIED, loot.nearby(b, key));
        verify(run);
        time(7_000);
        assertEquals(List.of(CELL), revealed(b));
        await(loot.begin(b, bag()));
        await(loot.move(a, takeA()));
        assertTrue(await(loot.searching(b, key)).isEmpty());
        time(9_000);
        assertTrue(near(b).drops().isEmpty());
        assertTrue(revealed(b).isEmpty());
    }

    @Test void skillsAffectStepsButNotTheOpeningAndEquippedRootMatters() throws Exception {
        drop();
        var levels = new Skills(50, 50, false, false);
        assertEquals(1_000, levels.itemMs(2, false));
        assertEquals(800, levels.itemMs(2, true));
        assertEquals(970, new Skills(1, 1, false, false).itemMs(1, true));
        configure(levels);
        var t = bag();
        assertEquals(2_000, await(loot.begin(b, t)).orElseThrow().dueMs());
        time(2_499);
        assertTrue(revealed(b).isEmpty());
        time(2_500);
        assertEquals(List.of(CELL), revealed(b));
        await(loot.move(b, takeB()));
        assertEquals(2_900, await(loot.begin(b, new Target(key, carried(b).id(), 2, BAG, 3))).orElseThrow().dueMs());
        time(2_899);
        assertEquals(2, carried(b).entries().size());
        time(2_900);
        assertEquals(3, carried(b).entries().size());
    }

    @Test void emptyBagConcurrentSearchLimitAndAnOccupiedSlot() throws Exception {
        var owner = bob.profile;
        var stash = bob.inventory.root(owner.stashId());
        var spare = item(777);
        var rig = item(778);
        var alternate = new InventorySnapshot(List.of(owner), List.of(), List.of(stash),
                List.of(bob.inventory.item(AWAY), instance(spare, "canvas_pack"), instance(rig, "field_rig")),
                List.of(bob.inventory.placementOf(AWAY), new Placement(spare, stash.id(), new Placement.Slot("bag")),
                        new Placement(rig, stash.id(), new Placement.Slot("rig"))));
        var path = dir.resolve("spare");
        try (var copy = RaidStore.create(path, alternate)) {
            assertEquals(3, copy.snapshot().items().size());
        }
        bob = PreparationCopy.read(path, B, Set.of(AWAY));
        drop();
        rejects(SLOT_OCCUPIED, loot.move(b, takeB()));
        await(loot.move(b, new Move(id(201), key, Direction.DROP, spare, 1, 1, 1)));
        await(loot.move(b, new Move(id(202), key, Direction.DROP, rig, 1, 2, 2)));
        var empty = new Target(key, near(a).ground(), 3, spare, 2);
        var other = new Target(key, near(a).ground(), 3, rig, 2);
        var full = new Target(key, near(a).ground(), 3, BAG, 2);
        await(loot.begin(a, empty));
        await(loot.begin(b, full));
        rejects(SEARCH_BUSY, loot.begin(a, other));
        configure(new Skills(50, 50, false, true));
        await(loot.begin(a, other));
        assertEquals(2, await(loot.searching(a, key)).size());
        time(1_999);
        assertEquals(2, await(loot.searching(a, key)).size());
        time(2_000);
        assertTrue(await(loot.begin(a, empty)).isEmpty());
        assertTrue(await(loot.searching(a, key)).isEmpty());
        assertTrue(revealed(b).isEmpty());
        assertEquals(1, await(loot.searching(b, key)).size());
        time(3_000);
        assertEquals(List.of(CELL), revealed(b));
    }

    @Test void luckyStillCannotSeeInsideAnUnknownNestedContainer() throws Exception {
        drop();
        configure(new Skills(50, 50, true, true));
        assertTrue(await(loot.begin(b, bag())).isEmpty());
        assertEquals(List.of(CELL, FLASK, RIG), revealed(b));
        assertTrue(await(loot.begin(b, new Target(key, near(b).ground(), 1, RIG, 0))).isEmpty());
        assertEquals(4, revealed(b).size());
    }
}
