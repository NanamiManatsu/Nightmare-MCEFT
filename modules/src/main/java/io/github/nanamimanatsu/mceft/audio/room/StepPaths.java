package io.github.nanamimanatsu.mceft.audio.room;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Room;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.environment.RouteLayout;

import java.util.List;
import java.util.Map;

/** Server-thread point-source acoustics. Keep one instance per round and query all listeners of a step together. */
public final class StepPaths {
    private static final double RANGE = 32;
    private final List<Room> rooms;
    private final OutdoorPaths paths;
    private final RoomScene.Session demo;

    public StepPaths(MapLayout layout) {
        var scene = layout == null ? RoomScene.demo() : RouteLayout.compile(layout).scene();
        rooms = scene.rooms();
        paths = layout == null ? null : OutdoorPaths.forSteps(layout);
        demo = layout == null ? scene.open() : null;
    }

    /** Both positions are feet in map coordinates. No point outside the hearing radius is sent a step. */
    public double gain(double sx, double sy, double sz, double lx, double ly, double lz, Map<String, Integer> openness) {
        double dx = sx - lx, dy = sy - ly, dz = sz - lz;
        if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(dz)) {
            throw new IllegalArgumentException("Invalid footstep position");
        }
        if (dx * dx + dy * dy + dz * dz >= RANGE * RANGE) return 0;
        var source = roomAt(sx, sy, sz);
        var listener = roomAt(lx, ly, lz);
        if (source == listener || (outside(source) && outside(listener))) {
            return OutdoorPaths.falloff(dx, dy, dz);
        }
        if (demo != null) {
            // The built-in scene names the two cabin doors but has no portal boxes.
            if (!demo.directlyConnected(source == null ? "yard" : source.id(),
                    listener == null ? "yard" : listener.id())) return 0;
            return OutdoorPaths.falloff(dx, dy, dz) * Math.max(demoDoor("front", openness), demoDoor("side", openness));
        }
        return paths.transfer(source == null ? "" : source.id(), sx, sy, sz,
                listener == null ? "" : listener.id(), lx, ly, lz, openness);
    }

    private double demoDoor(String id, Map<String, Integer> openness) {
        return OutdoorPaths.transmission(openness.getOrDefault(id, demo.isOpen(id) ? 100 : 0));
    }

    private static boolean outside(Room room) {
        return room == null || !room.indoor();
    }

    // RoomScene has already sorted by enclosing volume. Inspect actual sub-boxes without touching a listener fade.
    private Room roomAt(double x, double y, double z) {
        Room outdoor = null;
        for (var room : rooms) {
            if (!room.indoor() && outdoor != null) continue;
            for (var box : room.areas()) {
                if (!box.contains(x, y, z)) continue;
                if (room.indoor()) return room;
                outdoor = room;
                break;
            }
        }
        return outdoor;
    }
}
