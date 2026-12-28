package io.github.nanamimanatsu.mceft.motion;

import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import io.github.nanamimanatsu.mceft.storage.StashService.View;

import io.github.nanamimanatsu.mceft.GearWeight;
import java.util.List;
import java.util.UUID;

public record Loadout(UUID bag, UUID battery, int charge, int grams) {
    public static Loadout from(View view) {
        var bag = item(view, "mceft:canvas_pack");
        var cell = item(view, "mceft:cell");
        if (!bag.id().equals(cell.container()) || cell.charge() != 72) {
            throw new IllegalStateException("Expected original 72% cell in the sample pack");
        }
        return new Loadout(bag.id(), cell.id(), cell.charge(), equippedGrams(view.items()));
    }

    public static Entry item(View view, String key) {
        var matching = view.items().stream().filter(item -> item.template().key().equals(key)).toList();
        if (matching.size() != 1) throw new IllegalStateException("Expected one sample " + key);
        return matching.getFirst();
    }

    public static int equippedGrams(List<Entry> items) {
        return GearWeight.grams(items);
    }
}
