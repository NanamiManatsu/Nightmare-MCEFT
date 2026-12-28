package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.storage.QuickSlots;
import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import io.github.nanamimanatsu.mceft.storage.StashService.View;

/** Reassign the local compass toggle without changing what the server says the actor carries. */
final class FieldShortcuts {
    private View view;
    private QuickSlots assigned = QuickSlots.EMPTY;
    private int issued = -1;

    void receive(PeerProtocol.Bind binding, CarriedGear update) {
        if (!update.accepts(binding,view)) return;
        var next = update.view();
        if (view == null || !next.session().equals(view.session()) || !view.quickSlots().equals(next.quickSlots())) {
            assigned = next.quickSlots();
            issued = -1;
        }
        view = next;
    }

    void clear() {
        view = null;
        assigned = QuickSlots.EMPTY;
        issued = -1;
    }

    View view() { return view; }

    private Entry available() {
        return view == null || issued < 0 ? null : view.quickSlots().resolve(issued,view.items());
    }

    QuickSlots slots() { return available() == null ? QuickSlots.EMPTY : assigned; }

    CarriedNavigation update(CarriedNavigation permission) {
        issued = permission.compassSlot();
        var compass = available();
        int key = compass == null ? -1 : assigned.key(compass.id());
        return key == issued ? permission : new CarriedNavigation(permission.chart(),key);
    }

    boolean accepts(Entry entry) { return entry != null && entry == available(); }

    void change(int key, Entry entry, boolean remove) {
        if (!accepts(entry) || !QuickSlots.assignable(key)) return;
        if (remove && assigned.key(entry.id()) != key) return;
        assigned = remove ? assigned.remove(key,entry.id()) : assigned.put(key,entry.id());
    }
}
