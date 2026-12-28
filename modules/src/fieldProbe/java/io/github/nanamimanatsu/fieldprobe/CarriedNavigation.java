package io.github.nanamimanatsu.fieldprobe;


import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.storage.Admission.InRaid;
import io.github.nanamimanatsu.mceft.storage.Admission.Stock;
import io.github.nanamimanatsu.mceft.storage.Admission.View;
import io.github.nanamimanatsu.mceft.storage.FieldTemplate;

import java.util.Objects;

/** Only the current participant's carried root may grant a chart or their bound compass.
 *  Publishing this value reveals no grid addresses, positions or equipment IDs. */
record CarriedNavigation(Chart chart, int compassSlot) {
    enum Chart { NONE, OTHER, DEPOT }
    static final CarriedNavigation EMPTY = new CarriedNavigation(Chart.NONE, -1);

    CarriedNavigation {
        Objects.requireNonNull(chart);
        if (compassSlot != -1 && compassSlot != 0 && (compassSlot < 4 || compassSlot > 9))
            throw new IllegalArgumentException("Invalid utility binding");
    }

    static CarriedNavigation from(View view, String map, ItemId bound, int slot) {
        if (!(view instanceof InRaid raid) || !raid.carried().id().equals(raid.receipt().carried())) return EMPTY;
        return inspect(raid.carried(), map, bound, slot);
    }

    private static CarriedNavigation inspect(Stock carried, String map, ItemId bound, int slot) {
        Chart paper = Chart.NONE;
        int compass = -1;
        for (var entry : carried.entries()) {
            var item = entry.item();
            if (item.template().revision() != 1) continue;
            switch (item.template().key()) {
                case "mceft:depot_plan" -> paper = FieldTemplate.DEPOT.map().equals(map) ? Chart.DEPOT : Chart.OTHER;
                case "mceft:yard_plan" -> {
                    if (paper == Chart.NONE) paper = Chart.OTHER;
                }
                case "mceft:field_compass" -> {
                    if (item.id().equals(bound)) compass = slot;
                }
            }
        }
        return new CarriedNavigation(paper, compass);
    }

    /** Minecraft yaw 0 faces south. The trial drawing has its north edge along negative Z. */
    static int bearing(double yaw) {
        if (!Double.isFinite(yaw)) throw new IllegalArgumentException("Invalid heading");
        return Math.floorMod(Math.round(yaw % 360.0 + 180.0), 360);
    }

    static final class Selection {
        private CarriedNavigation access = EMPTY;
        private boolean compass, map;

        void update(CarriedNavigation next) {
            if (access.compassSlot != next.compassSlot) compass = false;
            if (next.chart != Chart.DEPOT) map = false;
            access = next;
        }

        void shortcut(int slot) {
            if (slot >= 0) compass = slot == access.compassSlot && !compass;
        }

        void bag(boolean open) {
            if (open) compass = false;
            else map = false;
        }

        void showPlan(boolean show) {
            map = show && access.chart == Chart.DEPOT;
        }

        CarriedNavigation access() { return access; }
        boolean compass() { return compass; }
        boolean map() { return map; }
    }
}
