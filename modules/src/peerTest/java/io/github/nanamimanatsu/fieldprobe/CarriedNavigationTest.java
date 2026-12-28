package io.github.nanamimanatsu.fieldprobe;


import io.github.nanamimanatsu.mceft.domain.*;
import io.github.nanamimanatsu.mceft.domain.Parent.*;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

import static io.github.nanamimanatsu.fieldprobe.CarriedNavigation.*;
import static org.junit.jupiter.api.Assertions.*;

class CarriedNavigationTest {
    private static final ItemId NEEDLE = new ItemId(new UUID(1, 1));
    private static final RootId ROOT = new RootId(new UUID(2, 1));
    private static final RootId GROUND = new RootId(new UUID(2, 2));

    private static Entry entry(int index, String name, int revision) {
        var template = new ItemTemplate("mceft:" + name, revision, new Size(1, 1), 45, 1, false, Layout.EMPTY);
        var item = new ItemInstance(new ItemId(new UUID(1, index)), template, 1, OptionalInt.empty(), 0);
        return new Entry(item, new Placement(item.id(), ROOT,
                new Placement.Grid("main", index - 1, 0, Placement.Rotation.NORMAL)), false);
    }

    private static InRaid raid(Entry... entries) {
        var stock = new Stock(ROOT, 0, new Layout(Map.of("main", new Size(5, 1)), Set.of()), List.of(entries));
        return new InRaid(new Receipt(new UUID(0, 1), new UUID(0, 2), new UUID(0, 3), ROOT, GROUND), stock);
    }

    @Test void onlyInsideThisCarriedRoot() {
        var real = raid(entry(1, "field_compass", 1), entry(2, "depot_plan", 1));
        assertEquals(EMPTY, from(new Preparation(real.carried(), real.carried()), "depot", NEEDLE, 4));
        var stale = new InRaid(new Receipt(null, null, null, GROUND, ROOT), real.carried());
        assertEquals(EMPTY, from(stale, "depot", NEEDLE, 4));
        assertEquals(EMPTY, from(raid(), "depot", NEEDLE, 4));
        assertEquals(new CarriedNavigation(Chart.DEPOT, 4), from(real, "depot", NEEDLE, 4));
        assertEquals(new CarriedNavigation(Chart.OTHER, 4), from(real, "elsewhere", NEEDLE, 4));
    }

    @Test void wrongSheetCantDisplaceMatchingSheetOrBecomeIt() {
        var right = entry(2, "depot_plan", 1);
        var wrong = entry(3, "yard_plan", 1);
        assertEquals(Chart.DEPOT, from(raid(right, wrong), "depot", NEEDLE, 4).chart());
        assertEquals(Chart.DEPOT, from(raid(wrong, right), "depot", NEEDLE, 4).chart());
        assertEquals(Chart.OTHER, from(raid(wrong), "depot", NEEDLE, 4).chart());
        assertEquals(EMPTY, from(raid(entry(2, "depot_plan", 2)), "depot", NEEDLE, 4));
    }

    @Test void bindingNamesOneCompassAndDoesNotGrantIt() {
        assertEquals(EMPTY, from(raid(entry(3, "field_compass", 1)), "depot", NEEDLE, 4));
        assertEquals(EMPTY, from(raid(entry(1, "field_compass", 1)), "depot", null, 4));
        assertEquals(EMPTY, from(raid(entry(1, "other", 1)), "depot", NEEDLE, 4));
        assertEquals(new CarriedNavigation(Chart.NONE, 0),
                from(raid(entry(1, "field_compass", 1)), "depot", NEEDLE, 0));
        for (int slot : new int[]{-2, 1, 2, 3, 10, 127})
            assertThrows(IllegalArgumentException.class, () -> new CarriedNavigation(Chart.NONE, slot));
    }

    @Test void losingGearOrLeavingClearsViewsAndDoesNotRearm() {
        var s = new Selection();
        s.shortcut(4);
        s.showPlan(true);
        assertFalse(s.compass() || s.map());
        var access = new CarriedNavigation(Chart.DEPOT, 4);
        s.update(access);
        s.shortcut(4);
        assertTrue(s.compass());
        s.bag(true);
        assertFalse(s.compass());
        s.showPlan(true);
        assertTrue(s.map());
        s.update(new CarriedNavigation(Chart.OTHER, 4));
        assertFalse(s.map());
        s.bag(false);
        s.shortcut(4);
        s.update(EMPTY);
        s.update(access);
        assertFalse(s.map() || s.compass());
        s.shortcut(4);
        s.shortcut(4);
        assertFalse(s.compass());
    }

    @Test void headingsWrapAndDoNotExposeCoordinates() {
        for (int turn : new int[]{-720, 0, 720}) {
            assertEquals(0, bearing(turn + 180));
            assertEquals(90, bearing(turn - 90));
            assertEquals(180, bearing(turn));
            assertEquals(270, bearing(turn + 90));
        }
        assertEquals(0, bearing(179.8));
        assertEquals(359, bearing(179.2));
        assertThrows(IllegalArgumentException.class, () -> bearing(Double.NaN));
    }
}
