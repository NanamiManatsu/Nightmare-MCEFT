package io.github.nanamimanatsu.fieldprobe;


import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.domain.ItemInstance;
import io.github.nanamimanatsu.mceft.domain.Parent;
import io.github.nanamimanatsu.mceft.domain.Placement;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.OptionalInt;

import static io.github.nanamimanatsu.fieldprobe.CampaignTeams.BAG;
import static io.github.nanamimanatsu.fieldprobe.TrialTeams.id;

/** The private stash always contains anything deliberately left at home. */
enum NavigationLoadout {
    OFF, BARE, WRONG, DEPOT;

    static final int SLOT = 4;
    static final Parent.ItemId NEEDLE = new Parent.ItemId(id(61));

    static NavigationLoadout prepare(Path dir, String step) throws IOException {
        var choice = valueOf(System.getProperty("mceft.trial.navigation", "OFF"));
        if (choice == OFF) return choice;
        if (!"controls".equals(step) && !"manual".equals(step)) throw new IllegalArgumentException("Use a fresh solo case");
        var file = Files.createDirectories(dir.resolve("templates")).resolve("navigation.json");
        try (var data = NavigationLoadout.class.getResourceAsStream("/mceft_fields/navigation.json")) {
            if (data == null) throw new IOException("Missing trial navigation templates");
            Files.copy(data, file);
        }
        return choice;
    }

    void supply(ItemCatalog catalog, Parent.RootId stash, List<ItemInstance> items, List<Placement> places) {
        if (this == OFF) return;
        add(catalog, NEEDLE, "field_compass", stash, 0, this != BARE, items, places);
        add(catalog, new Parent.ItemId(id(62)), "depot_plan", stash, 1, this == DEPOT, items, places);
        add(catalog, new Parent.ItemId(id(63)), "yard_plan", stash, 2, this == WRONG, items, places);
    }

    private static void add(ItemCatalog catalog, Parent.ItemId id, String key, Parent.RootId stash,
                            int index, boolean carry, List<ItemInstance> items, List<Placement> places) {
        var template = catalog.latest("mceft:" + key).orElseThrow();
        items.add(new ItemInstance(id, template, 1, OptionalInt.empty(), 0));
        var spot = carry ? new Placement.Grid("side", 0, index == 0 ? 0 : 1, Placement.Rotation.NORMAL)
                : new Placement.Grid("main", index % 2, index / 2, Placement.Rotation.NORMAL);
        places.add(new Placement(id, carry ? BAG : stash, spot));
    }
}
