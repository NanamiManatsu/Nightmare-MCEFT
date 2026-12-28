package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.storage.StashService.Entry;

import java.util.*;

/** A binding names one instance. It neither owns that instance nor supplies a usable amount. */
public record QuickSlots(Map<Integer, UUID> items) {
    public static final QuickSlots EMPTY = new QuickSlots(Map.of());

    public QuickSlots {
        items = Map.copyOf(items);
        if (items.keySet().stream().anyMatch(k -> !assignable(k))
                || new HashSet<>(items.values()).size() != items.size())
            throw new IllegalArgumentException("Invalid quick slot references");
    }

    public static boolean assignable(int key) {
        return key == 0 || key >= 4 && key <= 9;
    }

    public int key(UUID item) {
        for (var entry : items.entrySet()) if (entry.getValue().equals(item)) return entry.getKey();
        return -1;
    }

    public Entry resolve(int key, List<Entry> carried) {
        UUID id = items.get(key);
        if (id != null) for (var e : carried) if (id.equals(e.id())) return e;
        return null;
    }

    public QuickSlots put(int key, UUID item) {
        if (!assignable(key)) throw new IllegalArgumentException("Reserved slot");
        var next = new HashMap<>(items);
        next.values().remove(Objects.requireNonNull(item));
        next.put(key, item);
        return new QuickSlots(next);
    }

    public QuickSlots remove(int key, UUID expected) {
        var next = new HashMap<>(items);
        if (!next.remove(key, expected)) throw new IllegalArgumentException("Stale quick slot");
        return new QuickSlots(next);
    }

    /** Current stash has no physical pocket items. A nested bag inside a rig is not a pocket. */
    public static boolean accessible(Entry e, List<Entry> carried) {
        if (e == null || e.grid() == null || e.container() == null || e.remaining() <= 0 || e.durability() <= 0
                || e.template().revision() != 1 || !"mceft:flask".equals(e.template().key())) return false;
        for (var parent : carried) {
            if (parent.id().equals(e.container())) return parent.container() == null && "rig".equals(parent.slot())
                    && "rig".equals(StashService.equipmentSlot(parent.template()));
        }
        return false;
    }

    QuickSlots retain(List<Entry> carried) {
        if (items.isEmpty()) return this;
        var next = new HashMap<>(items);
        next.keySet().removeIf(k -> !accessible(resolve(k, carried), carried));
        return items.size() == next.size() ? this : new QuickSlots(next);
    }
}
