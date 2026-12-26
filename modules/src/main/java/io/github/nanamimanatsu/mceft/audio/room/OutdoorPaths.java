package io.github.nanamimanatsu.mceft.audio.room;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Box;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Kind;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Zone;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Single-thread propagation cache. Ambient and footstep paths use separate instances. */
public final class OutdoorPaths {
    private static final double CLOSED = 0.08;
    private static final double OPEN = 0.80;
    private static final double HALF_DISTANCE = 8.0;

    // Keep one arrival per direction, not per room. A quieter entrance may be nearer the listener.
    private static final class Arrival {
        final Zone portal;
        final String source;
        final boolean fromOutside;
        final List<Step> next = new ArrayList<>();
        double transmission, gain;
        boolean settled;

        Arrival(Zone portal, String source, boolean fromOutside) {
            this.portal = portal;
            this.source = source;
            this.fromOutside = fromOutside;
        }
    }

    private record Step(Arrival target, double falloff) {}

    private final Map<String, List<Arrival>> entrances = new HashMap<>();
    private final List<Arrival> arrivals = new ArrayList<>();
    private String sourceRoom;
    private double sx, sy, sz;
    private boolean dirty;

    public OutdoorPaths(MapLayout layout) {
        this(layout, false);
    }

    static OutdoorPaths forSteps(MapLayout layout) {
        return new OutdoorPaths(layout, true);
    }

    private OutdoorPaths(MapLayout layout, boolean includeOutdoorDestinations) {
        var rooms = new HashMap<String, Kind>();
        for (Zone zone : layout.zones()) {
            if (zone.kind() == Kind.INDOOR || zone.kind() == Kind.OUTDOOR) rooms.put(zone.id(), zone.kind());
        }
        for (Zone portal : layout.zones()) {
            if (portal.from() == null) continue;
            add(rooms, portal, portal.from(), portal.to(), includeOutdoorDestinations);
            add(rooms, portal, portal.to(), portal.from(), includeOutdoorDestinations);
        }
        for (Arrival target : arrivals) {
            for (Arrival previous : entrances.getOrDefault(target.source, List.of())) {
                if (previous.portal == target.portal) continue;
                previous.next.add(new Step(target, falloff(previous.portal.box(), target.portal.box())));
            }
        }
    }

    private void add(Map<String, Kind> rooms, Zone portal, String from, String to, boolean includeOutdoorDestinations) {
        if (!rooms.containsKey(from) || !rooms.containsKey(to)) return;
        boolean outdoors = rooms.get(to) == Kind.OUTDOOR;
        if (outdoors && !includeOutdoorDestinations) return;
        var arrival = new Arrival(portal, from, rooms.get(from) == Kind.OUTDOOR);
        entrances.computeIfAbsent(to, ignored -> new ArrayList<>()).add(arrival);
        // An unmarked listener can hear outdoor arrivals. Never join different outdoor IDs through this alias.
        if (outdoors) entrances.computeIfAbsent("", ignored -> new ArrayList<>()).add(arrival);
        arrivals.add(arrival);
    }

    /** Additional outdoor weight. Unmarked space and outdoor rooms already hear the outdoor mix. */
    public double exposure(String roomId, double x, double y, double z, Map<String, Integer> openness) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            throw new IllegalArgumentException("Invalid listener position");
        }
        return transfer(null, 0, 0, 0, roomId, x, y, z, openness);
    }

    // Null denotes diffuse ambience. An empty ID denotes a point in unmarked outdoor space.
    double transfer(String source, double sourceX, double sourceY, double sourceZ,
                    String roomId, double x, double y, double z, Map<String, Integer> openness) {
        var candidates = entrances.get(roomId);
        if (candidates == null) return 0;
        if (!Objects.equals(sourceRoom, source) || sx != sourceX || sy != sourceY || sz != sourceZ) {
            sourceRoom = source;
            sx = sourceX;
            sy = sourceY;
            sz = sourceZ;
            dirty = true;
        }
        for (Arrival arrival : arrivals) {
            var portal = arrival.portal;
            int percent = portal.kind() == Kind.OPENING ? 100
                    : openness.getOrDefault(portal.id(), portal.open() ? 100 : 0);
            double factor = transmission(percent);
            if (factor != arrival.transmission) {
                arrival.transmission = factor;
                dirty = true;
            }
        }
        if (dirty) propagate();

        double best = 0;
        for (Arrival arrival : candidates) {
            if (arrival.gain <= best) continue;
            best = Math.max(best, arrival.gain * falloff(arrival.portal.box(), x, y, z));
        }
        return best;
    }

    // Maximum-product Dijkstra. Every factor is <= 1, so cycles cannot improve a settled arrival.
    // At most two arrivals per portal. Reuse the quadratic pass for all listeners of one source.
    private void propagate() {
        for (Arrival arrival : arrivals) {
            boolean first = sourceRoom == null || sourceRoom.isEmpty()
                    ? arrival.fromOutside : arrival.source.equals(sourceRoom);
            arrival.gain = first ? arrival.transmission : 0;
            if (first && sourceRoom != null) arrival.gain *= falloff(arrival.portal.box(), sx, sy, sz);
            arrival.settled = false;
        }
        while (true) {
            Arrival best = null;
            for (Arrival arrival : arrivals) {
                if (!arrival.settled && arrival.gain > 0 && (best == null || arrival.gain > best.gain)) best = arrival;
            }
            if (best == null) break;
            best.settled = true;
            for (Step step : best.next) {
                Arrival target = step.target;
                target.gain = Math.max(target.gain, best.gain * step.falloff * target.transmission);
            }
        }
        dirty = false;
    }

    static double transmission(int percent) {
        if (percent < 0 || percent > 100) throw new IllegalArgumentException("Invalid portal openness");
        return CLOSED + (OPEN - CLOSED) * (percent / 100.0);
    }

    private static double falloff(Box b, double x, double y, double z) {
        return falloff(gap(x, x, b.x0(), b.x1()), gap(y, y, b.y0(), b.y1()), gap(z, z, b.z0(), b.z1()));
    }

    private static double falloff(Box a, Box b) {
        return falloff(gap(a.x0(), a.x1(), b.x0(), b.x1()), gap(a.y0(), a.y1(), b.y0(), b.y1()),
                gap(a.z0(), a.z1(), b.z0(), b.z1()));
    }

    private static double gap(double a0, double a1, double b0, double b1) {
        return Math.max(0, Math.max(a0 - b1, b0 - a1));
    }

    static double falloff(double x, double y, double z) {
        return Math.pow(0.5, Math.sqrt(x * x + y * y + z * z) / HALF_DISTANCE);
    }
}
