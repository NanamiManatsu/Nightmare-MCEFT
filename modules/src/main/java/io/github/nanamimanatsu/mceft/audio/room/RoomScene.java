package io.github.nanamimanatsu.mceft.audio.room;

import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Immutable map annotations. A session holds one listener's blend and a private copy of door state. */
public final class RoomScene {
    /** Block bounds include the lower corner and exclude the upper corner on every axis. */
    public record Box(int x0, int y0, int z0, int x1, int y1, int z1) {
        public Box {
            if (x0 >= x1 || y0 >= y1 || z0 >= z1) throw new IllegalArgumentException("Empty room selection");
        }

        public boolean contains(double x, double y, double z) {
            return x >= x0 && x < x1 && y >= y0 && y < y1 && z >= z0 && z < z1;
        }

        public Box unionBounds(Box other) {
            return new Box(Math.min(x0, other.x0), Math.min(y0, other.y0), Math.min(z0, other.z0),
                    Math.max(x1, other.x1), Math.max(y1, other.y1), Math.max(z1, other.z1));
        }

        public double volume() {
            return ((double) x1 - x0) * ((double) y1 - y0) * ((double) z1 - z0);
        }
    }

    public record Room(String id, boolean indoor, List<Box> areas) {
        public Room {
            areas = List.copyOf(areas);
            if (id.isBlank() || areas.isEmpty()) throw new IllegalArgumentException("Invalid room");
        }

        // Bounds rank overlaps only. Empty corners of an L-shaped room are never a hit.
        private double size() {
            return areas.stream().reduce(Box::unionBounds).orElseThrow().volume();
        }

        private boolean contains(double x, double y, double z) {
            for (Box area : areas) if (area.contains(x, y, z)) return true;
            return false;
        }
    }

    public record Door(String id, String a, String b, boolean initiallyOpen) {
        private boolean connects(String from, String to) {
            return (a.equals(from) && b.equals(to)) || (a.equals(to) && b.equals(from));
        }
    }

    /** Empty IDs denote unmarked space. The first update always reports a change. */
    public record State(String roomId, String outdoorId, float indoorMix, boolean changed) {}

    private final List<Room> rooms;
    private final Map<String, Door> doors;

    public RoomScene(List<Room> rooms, List<Door> doors) {
        Set<String> ids = new HashSet<>();
        for (Room room : rooms) {
            if (!ids.add(room.id)) throw new IllegalArgumentException("Duplicate room " + room.id);
        }
        Map<String, Door> byId = new HashMap<>();
        for (Door door : doors) {
            if (door.id.isBlank() || !ids.contains(door.a) || !ids.contains(door.b)
                    || door.a.equals(door.b) || byId.putIfAbsent(door.id, door) != null) {
                throw new IllegalArgumentException("Invalid door " + door.id);
            }
        }
        this.rooms = rooms.stream().sorted(Comparator.comparingDouble(Room::size).thenComparing(Room::id)).toList();
        this.doors = Map.copyOf(byId);
    }

    /** Follow +X at y=1, z=0 from the stone yard onto the wood floor. The seam at x=4 is internal. */
    public static RoomScene demo() {
        return new RoomScene(List.of(
                new Room("yard", false, List.of(new Box(-16, -4, -16, 16, 12, 16))),
                new Room("cabin", true, List.of(new Box(0, 0, -2, 4, 4, 5), new Box(4, 0, -2, 8, 4, 2))),
                new Room("upstairs", true, List.of(new Box(0, 4, -2, 4, 8, 5)))),
                List.of(new Door("front", "yard", "cabin", true), new Door("side", "yard", "cabin", false)));
    }

    public List<Room> rooms() { return rooms; }

    public Session open() {
        return open(0.5);
    }

    public Session open(double fadeSeconds) {
        return new Session(fadeSeconds);
    }

    public final class Session {
        private final Set<String> openDoors = new HashSet<>();
        private final double fadeSeconds;
        private String roomId, outdoorId;
        private double start, elapsed, mix;

        private Session(double fadeSeconds) {
            if (fadeSeconds < 0 || !Double.isFinite(fadeSeconds)) throw new IllegalArgumentException("Invalid fade");
            this.fadeSeconds = fadeSeconds;
            for (Door door : doors.values()) if (door.initiallyOpen) openDoors.add(door.id);
        }

        public boolean isOpen(String id) {
            if (!doors.containsKey(id)) throw new IllegalArgumentException("Unknown door " + id);
            return openDoors.contains(id);
        }

        public void setOpen(String id, boolean open) {
            if (isOpen(id) == open) return;
            if (open) openDoors.add(id);
            else openDoors.remove(id);
        }

        public boolean directlyConnected(String from, String to) {
            for (String id : openDoors) if (doors.get(id).connects(from, to)) return true;
            return false;
        }

        public State update(double x, double y, double z, double deltaSeconds) {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                    || deltaSeconds < 0 || !Double.isFinite(deltaSeconds)) {
                throw new IllegalArgumentException("Invalid listener update");
            }
            String inside = "", outside = "";
            for (Room room : rooms) {
                if (!room.contains(x, y, z)) continue;
                if (room.indoor && inside.isEmpty()) inside = room.id;
                if (!room.indoor && outside.isEmpty()) outside = room.id;
                if (!inside.isEmpty() && !outside.isEmpty()) break;
            }
            String current = inside.isEmpty() ? outside : inside;
            double target = inside.isEmpty() ? 0 : 1;
            boolean changed = !current.equals(roomId) || !outside.equals(outdoorId);
            if (changed) {
                start = roomId == null ? target : mix;
                elapsed = 0;
                roomId = current;
                outdoorId = outside;
            }
            elapsed = Math.min(fadeSeconds, elapsed + deltaSeconds);
            mix = elapsed >= fadeSeconds ? target : start + (target - start) * (elapsed / fadeSeconds);
            return new State(roomId, outdoorId, (float) mix, changed);
        }
    }
}
