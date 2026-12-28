package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import java.util.*;

public final class GearWeight {
    private GearWeight() {}

    /** A top-level grid item belongs to storage. Follow each equipped slot and its descendants only. */
    public static int grams(List<Entry> items) {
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
