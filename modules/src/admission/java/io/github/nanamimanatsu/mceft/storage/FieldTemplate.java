package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Box;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Zone;
import io.github.nanamimanatsu.mceft.environment.RouteLayout;

import java.util.List;

import static io.github.nanamimanatsu.mceft.environment.MapLayout.Kind.*;

/** One controlled one-chunk depot. The source layout is never bound to an editor's live world. */
public record FieldTemplate(String map, int revision, long durationMs, MapLayout layout) {
    public static final String WEST = "mceft_fields:west";
    public static final String EAST = "mceft_fields:east";
    public static final List<String> SITES = List.of(WEST, EAST);
    public static final Box AREA = new Box(0, 64, 4, 15, 68, 11);

    public FieldTemplate {
        if (map.isBlank() || revision < 1 || durationMs <= 0) throw new IllegalArgumentException("Invalid field");
        layout.validate();
        for (var zone : layout.zones()) {
            if (!AREA.unionBounds(zone.box()).equals(AREA)) throw new IllegalArgumentException("Outside field");
        }
    }

    public MapLayout bind(String dimension) {
        if (!SITES.contains(dimension)) throw new IllegalArgumentException("Unknown field");
        return new MapLayout(layout.version(), dimension, layout.zones());
    }

    public static final FieldTemplate DEPOT = new FieldTemplate("depot", 1, 30_000, new MapLayout(1,
            "mceft_fields:template", List.of(
            new Zone(SPAWN, "west", new Box(0, 64, 5, 2, 67, 10), null, null, false, 0),
            new Zone(SPAWN, "east", new Box(12, 64, 5, 15, 67, 10), null, null, false, 0),
            new Zone(EXIT, "west", new Box(0, 64, 5, 2, 67, 10), null, null, false, 4_000),
            new Zone(EXIT, "east", new Box(12, 64, 5, 15, 67, 10), null, null, false, 10_000),
            new Zone(OUTDOOR, "yard", new Box(0, 64, 4, 3, 68, 11), null, null, false, 0),
            new Zone(INDOOR, "hall", new Box(3, 64, 4, 11, 68, 11), null, null, false, 0),
            new Zone(DOOR, "front", new Box(3, 64, 7, 4, 66, 8), "yard", "hall", false, 0),
            new Zone(WINDOW, "glass", new Box(3, 65, 9, 4, 66, 10), "yard", "hall", false, 0),
            new Zone(MARKER, "crate", new Box(7, 64, 5, 8, 65, 6), null, null, false, 0, "loot", "sample"),
            new Zone(MARKER, "guard", new Box(9, 64, 8, 10, 65, 9), null, null, false, 0, "ai", "sentry")
    )));

    static final RouteLayout ROUTE = RouteLayout.compile(DEPOT.layout);
}
