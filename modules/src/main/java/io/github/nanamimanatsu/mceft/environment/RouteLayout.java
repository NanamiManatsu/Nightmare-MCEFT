package io.github.nanamimanatsu.mceft.environment;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene;
import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Box;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Gate;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Kind;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Zone;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/** Immutable lookup tables, compiled once per map and round, shared by all visits. */
public final class RouteLayout {
    public record Endpoint(Box spawn, Box exit, long holdMs) {}

    private static final RouteLayout DEMO = new RouteLayout(demoGate(Gate.WEST), demoGate(Gate.EAST), RoomScene.demo());
    private final Endpoint west, east;
    private final RoomScene scene;

    private RouteLayout(Endpoint west, Endpoint east, RoomScene scene) {
        this.west = west;
        this.east = east;
        this.scene = scene;
    }

    public RoomScene scene() { return scene; }
    public Endpoint gate(Gate gate) { return switch (gate) { case WEST -> west; case EAST -> east; }; }
    public static RouteLayout demo() { return DEMO; }

    private static Endpoint demoGate(Gate gate) {
        var box = new Box(gate.centerX() - 1, -2, -1, gate.centerX() + 2, 3, 2);
        return new Endpoint(box, box, MapCourse.HOLD_MS);
    }

    public static RouteLayout compile(MapLayout map) {
        map.validate();
        var groups = new LinkedHashMap<String, List<Zone>>();
        var doors = new ArrayList<RoomScene.Door>();
        for (var zone : map.zones()) {
            switch (zone.kind()) {
                case INDOOR, OUTDOOR -> groups.computeIfAbsent(zone.id(), id -> new ArrayList<>()).add(zone);
                case DOOR, WINDOW, OPENING -> doors.add(new RoomScene.Door(zone.id(), zone.from(), zone.to(), zone.open()));
                case SPAWN, EXIT, MARKER -> { }
            }
        }
        var rooms = new ArrayList<RoomScene.Room>();
        groups.forEach((id, areas) -> rooms.add(new RoomScene.Room(id, areas.getFirst().kind() == Kind.INDOOR,
                areas.stream().map(Zone::box).toList())));
        return new RouteLayout(endpoint(map, "west"), endpoint(map, "east"), new RoomScene(rooms, doors));
    }

    private static Endpoint endpoint(MapLayout map, String id) {
        var spawn = find(map, Kind.SPAWN, id);
        var exit = find(map, Kind.EXIT, id);
        return new Endpoint(spawn.box(), exit.box(), exit.holdMs());
    }

    private static Zone find(MapLayout map, Kind kind, String id) {
        return map.zones().stream().filter(z -> z.kind() == kind && id.equals(z.id())).findFirst().orElseThrow();
    }
}
