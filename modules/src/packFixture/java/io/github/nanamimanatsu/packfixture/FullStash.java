package io.github.nanamimanatsu.packfixture;

import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.domain.*;
import io.github.nanamimanatsu.mceft.storage.RaidStore;
import io.github.nanamimanatsu.mceft.storage.StashService;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

import static io.github.nanamimanatsu.mceft.domain.Placement.Rotation.NORMAL;

/** The case takes 2x2 cells externally and has 3x3 cells inside. */
final class FullStash {
    static void seed(Path directory, ItemCatalog catalog, UUID player) throws IOException {
        var root = new Parent.RootId(UUID.randomUUID());
        var profile = new PlayerProfile(UUID.randomUUID(), player, root);
        var layout = new Layout(Map.of("main", new Size(10, 12)), Set.of("rig", "bag", "secure"));
        var stash = new InventoryRoot(root, new InventoryRoot.Stash(profile.profileId()), layout, 0);
        var pack = catalog.create("mceft:canvas_pack", 1, OptionalInt.empty());
        var safe = catalog.create("mceft:safe_case", 1, OptionalInt.empty());
        var cell = catalog.create("mceft:cell", 1, OptionalInt.of(72));
        var items = new ArrayList<>(List.of(pack, safe, cell));
        var placements = new ArrayList<>(List.of(
                new Placement(pack.id(), root, new Placement.Slot("bag")),
                new Placement(safe.id(), root, new Placement.Slot("secure")),
                new Placement(cell.id(), pack.id(), new Placement.Grid("main", 0, 0, NORMAL))));
        for (int y = 0; y < 12; y += 2) {
            for (int x = 0; x < 10; x++) {
                var bottle = catalog.create("mceft:flask", 1, OptionalInt.empty());
                items.add(bottle);
                placements.add(new Placement(bottle.id(), root, new Placement.Grid("main", x, y, NORMAL)));
            }
        }
        var snapshot = new InventorySnapshot(List.of(profile), List.of(), List.of(stash), items, placements);
        try (var store = RaidStore.create(directory.resolve(player.toString()), snapshot)) {
            if (store.snapshot().items().size() != 63) throw new IllegalStateException("Expected full stash");
        }
    }

    static void audit(StashService.View start, StashService.View end) {
        var pack = start.items().stream().filter(item -> "bag".equals(item.slot())).findFirst().orElseThrow();
        var expected = start.items().stream().map(e -> {
            if (!"secure".equals(e.slot())) return e;
            return new StashService.Entry(e.id(), e.template(), 1, e.charge(), pack.id(),
                    new Placement.Grid("main", 1, 0, NORMAL), null, e.remaining(), e.durability());
        }).toList();
        if (end.version() != 14 || !expected.equals(end.items()))
            throw new IllegalStateException("Unexpected equipped contents, identity or number of commits");
    }

    private FullStash() {}
}
