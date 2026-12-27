package io.github.nanamimanatsu.mceft.motion;

import io.github.nanamimanatsu.depot.DepotRoute;
import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.environment.MapCourse;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Phase;
import io.github.nanamimanatsu.mceft.environment.MapLibrary;
import io.github.nanamimanatsu.mceft.environment.RouteLayout;
import io.github.nanamimanatsu.mceft.storage.StashService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class DepotFixtureTest {
    @TempDir Path dir;

    @Test void savedGeometryUsesTenAndFourSecondsAndResetsOnLeavingTheZone() throws IOException {
        var maps = new MapLibrary(dir);
        maps.save("depot", DepotRoute.layout(), null);
        var saved = maps.load("depot");
        assertEquals(DepotRoute.layout(), saved);
        var course = new MapCourse(UUID.randomUUID(), 60000, RouteLayout.compile(saved));
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        int y = DepotRoute.Y;
        course.visit(a, .5, y, .5, 10);
        course.visit(b, 13.5, y, .5, 10);
        assertEquals(10000, course.visit(a, 12, y, .5, 2000).remainingMs());
        assertEquals(4000, course.visit(b, .5, y, .5, 2000).remainingMs());
        assertEquals(Phase.TRAVELLING, course.visit(a, 15, y, .5, 5999).phase());
        assertEquals(Phase.EXTRACTED, course.visit(b, .5, y, .5, 6000).phase());
        assertEquals(10000, course.visit(a, 13, y, .5, 6000).remainingMs());
        assertEquals(1, course.visit(a, 13, y, .5, 15999).remainingMs());
        assertEquals(Phase.EXTRACTED, course.visit(a, 13, y, .5, 16000).phase());
    }

    @Test void nestedBatteryCountsOnlyWhenEquippedAndSurvivesReopen() throws IOException {
        var catalog = ItemCatalog.load(dir.resolve("templates"));
        var player = UUID.randomUUID();
        try (var store = new StashService(dir.resolve("stashes"), catalog)) {
            var session = store.handle(player, true, null, 0, "enter").view().session();
            var sample = store.handle(player, true, session, 0, "sample").view();
            var bag = Loadout.item(sample, "mceft:canvas_pack");
            var cell = Loadout.item(sample, "mceft:cell");
            var packed = store.handle(player, true, session, sample.version(),
                    "move " + cell.id() + " " + bag.id() + " main 0 0 0").view();
            var base = Loadout.from(packed);
            assertEquals(0, base.grams());
            var equipped = store.handle(player, true, session, packed.version(), "equip " + bag.id()).view();
            assertEquals(new Loadout(bag.id(), cell.id(), 72, 930), Loadout.from(equipped));
            var duplicate = new ArrayList<>(equipped.items());
            duplicate.add(cell);
            assertThrows(IllegalArgumentException.class, () -> Loadout.equippedGrams(duplicate));
            store.disconnect(player);
            var restored = store.handle(player, true, null, 0, "enter").view();
            assertEquals(Loadout.from(equipped), Loadout.from(restored));
            var back = store.handle(player, true, restored.session(), restored.version(), "unequip " + bag.id()).view();
            assertEquals(base, Loadout.from(back));
        }
    }
}
