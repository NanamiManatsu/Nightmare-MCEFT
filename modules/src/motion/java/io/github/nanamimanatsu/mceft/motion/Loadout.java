package io.github.nanamimanatsu.mceft.motion;

import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import io.github.nanamimanatsu.mceft.storage.StashService.View;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.ArrayList;
import java.util.Set;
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

    /** A top-level grid item belongs to storage. Follow each equipped slot and its descendants only. */
    public static int equippedGrams(List<Entry> items) {
        var children = new HashMap<UUID, List<Entry>>();
        var queue = new ArrayDeque<Entry>();
        Set<UUID> ids = new HashSet<>();
        for (var item : items) {
            if (!ids.add(item.id())) throw new IllegalArgumentException("Duplicate instance");
            if (item.container() != null) {
                children.computeIfAbsent(item.container(), ignored -> new ArrayList<>()).add(item);
            } else if (item.slot() != null) {
                queue.add(item);
            }
        }
        int grams = 0;
        while (!queue.isEmpty()) {
            var next = queue.remove();
            grams = Math.addExact(grams, Math.multiplyExact(next.quantity(), next.template().weightGrams()));
            queue.addAll(children.getOrDefault(next.id(), List.of()));
        }
        return grams;
    }
}
