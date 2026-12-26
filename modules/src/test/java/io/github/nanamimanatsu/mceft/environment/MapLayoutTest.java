package io.github.nanamimanatsu.mceft.environment;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Box;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Kind;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Marker;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Zone;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static io.github.nanamimanatsu.mceft.environment.MapLayout.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class MapLayoutTest {
    private static final String DIMENSION = "minecraft:overworld";
    private static final Box WEST = span(-4, -1);
    private static final Box EAST = span(9, 12);
    private static final Zone HALL = area(INDOOR, "hall", span(0, 2));
    private static final Zone YARD = area(OUTDOOR, "yard", span(3, 8));
    private static final Zone DOORWAY = new Zone(DOOR, "door", span(2, 3), "hall", "yard", false, 0);

    private static Box span(int x0, int x1) {
        return new Box(x0, 0, 0, x1, 3, 2);
    }

    private static Zone area(Kind kind, String id, Box box) {
        return new Zone(kind, id, box, null, null, false, kind == EXIT ? 8_000 : 0);
    }

    private static Zone marker(String type, String id, Box box, String profile) {
        return new Zone(MARKER, id, box, null, null, false, 0, type, profile);
    }

    private static MapLayout complete(Zone... extras) {
        var zones = new ArrayList<>(List.of(area(SPAWN, "west", WEST), area(SPAWN, "east", EAST),
                area(EXIT, "west", WEST), area(EXIT, "east", EAST)));
        zones.addAll(List.of(extras));
        return new MapLayout(1, DIMENSION, zones);
    }

    @Test void draftsCopyTheirInputAndRoundTripBeforeReferencesAreResolved() {
        var zones = new ArrayList<>(List.of(DOORWAY));
        var draft = new MapLayout(1, DIMENSION, zones);
        zones.clear();
        assertEquals(List.of(DOORWAY), draft.zones());
        assertThrows(UnsupportedOperationException.class, () -> draft.zones().clear());
        assertEquals(draft, MapLayout.parse(draft.json()));
        assertThrows(IllegalArgumentException.class, draft::validate);
        var filled = complete(DOORWAY, HALL, YARD);
        assertEquals(filled, MapLayout.parse(filled.json()));
        assertDoesNotThrow(filled::validate);
    }

    @Test void bothGroupsMustBeDistinctButSameSideSpawnAndExitMayCoincide() {
        assertDoesNotThrow(complete()::validate);
        assertThrows(IllegalArgumentException.class, complete(area(SPAWN, "east", WEST))::validate);
        assertThrows(IllegalArgumentException.class, complete(area(EXIT, "east", WEST))::validate);
        var zones = new ArrayList<>(complete().zones());
        for (int i = 0; i < 4; i++) {
            var copy = new ArrayList<>(zones);
            copy.remove(i);
            assertThrows(IllegalArgumentException.class, new MapLayout(1, DIMENSION, copy)::validate);
        }
        zones.set(0, area(SPAWN, "west", span(8, 10)));
        assertThrows(IllegalArgumentException.class, new MapLayout(1, DIMENSION, zones)::validate);
        zones.set(1, area(SPAWN, "east", span(10, 11)));
        assertThrows(IllegalArgumentException.class, new MapLayout(1, DIMENSION, zones)::validate);
        zones.set(0, area(SPAWN, "west", WEST));
        zones.set(2, area(EXIT, "west", span(8, 10)));
        assertThrows(IllegalArgumentException.class, new MapLayout(1, DIMENSION, zones)::validate);
        zones.set(2, area(EXIT, "west", span(8, 9)));
        assertDoesNotThrow(new MapLayout(1, DIMENSION, zones)::validate);
    }

    @Test void roomPriorityUsesTheEntireRoomBoundsAndRealBoxIntersections() {
        var extension = area(INDOOR, "hall", span(4, 6));
        var tied = area(INDOOR, "kitchen", span(5, 11));
        assertThrows(IllegalArgumentException.class, complete(HALL, extension, tied)::validate);
        assertThrows(IllegalArgumentException.class, complete(HALL, HALL)::validate);
        assertThrows(IllegalArgumentException.class, complete(HALL, area(OUTDOOR, "hall", EAST))::validate);
        assertDoesNotThrow(complete(HALL, extension, area(INDOOR, "closet", span(1, 2)),
                area(INDOOR, "stairs", span(2, 4)), area(OUTDOOR, "street", span(0, 6)))::validate);
    }

    @Test void connectionsRequireUniqueIdsAndActualFaceContactAtBothEnds() {
        var window = new Zone(WINDOW, "window", span(2, 3), "yard", "hall", true, 0);
        assertDoesNotThrow(complete(HALL, YARD, DOORWAY, window)::validate);
        assertThrows(IllegalArgumentException.class, complete(HALL, DOORWAY)::validate);
        assertThrows(IllegalArgumentException.class, complete(HALL, YARD, DOORWAY,
                new Zone(OPENING, "door", span(2, 3), "yard", "hall", true, 0))::validate);
        var edge = area(INDOOR, "hall", new Box(0, 0, 2, 2, 3, 4));
        assertThrows(IllegalArgumentException.class, complete(edge, YARD, DOORWAY)::validate);
        assertThrows(IllegalArgumentException.class, complete(YARD, DOORWAY,
                area(INDOOR, "hall", span(0, 1)), area(INDOOR, "hall", span(4, 6)))::validate);
    }

    @Test void disallowsInvalidKindParametersEvenInDrafts() {
        for (long hold : new long[] {0, 999, 1_500, 301_000, Long.MAX_VALUE}) {
            assertThrows(IllegalArgumentException.class, () -> new Zone(EXIT, "west", WEST, null, null, false, hold));
        }
        for (long hold : new long[] {1_000, 300_000}) {
            assertDoesNotThrow(() -> new Zone(EXIT, "east", EAST, null, null, false, hold));
        }
        assertThrows(IllegalArgumentException.class, () -> area(SPAWN, "south", EAST));
        assertThrows(IllegalArgumentException.class, () -> new Zone(INDOOR, "a", EAST, null, null, false, 1));
        assertThrows(IllegalArgumentException.class, () -> new Zone(OUTDOOR, "a", EAST, "a", "b", false, 0));
        assertThrows(IllegalArgumentException.class, () -> new Zone(EXIT, "east", EAST, null, null, true, 1_000));
        assertThrows(IllegalArgumentException.class, () -> new Zone(OPENING, "a", EAST, "b", "c", false, 0));
        assertThrows(IllegalArgumentException.class, () -> new Zone(DOOR, "a", EAST, "b", "b", true, 0));
        assertThrows(IllegalArgumentException.class, () -> new Zone(WINDOW, "a", EAST, "b", null, false, 0));
    }

    @Test void boundsBothPacketSizeAndSelectionCount() {
        assertThrows(IllegalArgumentException.class, () -> new MapLayout(2, DIMENSION, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new MapLayout(1, "bad:../path", List.of()));
        assertThrows(IllegalArgumentException.class, () -> area(INDOOR, "a", span(-30_000_001, 0)));
        assertThrows(IllegalArgumentException.class, () -> area(INDOOR, "a", new Box(0, 0, 0, 1, 2049, 1)));
        assertThrows(IllegalArgumentException.class, () -> MapLayout.parse(" ".repeat(MapLayout.MAX_JSON_BYTES + 1)));
        int limit = MapLayout.MAX_ZONES;
        var max = new MapLayout(1, DIMENSION, Collections.nCopies(limit, DOORWAY));
        assertEquals(max, MapLayout.parse(max.json()));
        assertThrows(IllegalArgumentException.class,
                () -> new MapLayout(1, DIMENSION, Collections.nCopies(limit + 1, DOORWAY)));
        String tooMany = max.json().replaceFirst("\\[", "[" + new com.google.gson.Gson().toJson(DOORWAY) + ",");
        assertThrows(IllegalArgumentException.class, () -> MapLayout.parse(tooMany));
    }

    @Test void legacyV1HasNoMarkerFieldsAndPlayerCopiesKeepOnlyTheOriginalGeometry() {
        var old = MapLayout.parse("""
                {"version":1,"dimension":"minecraft:overworld","zones":[{"kind":"INDOOR","id":"hall",
                 "box":{"x0":0,"y0":0,"z0":0,"x1":2,"y1":3,"z1":2},"open":false,"holdMs":0}]}
                """);
        assertEquals(List.of(HALL), old.zones());
        assertTrue(old.markers("loot").isEmpty());
        assertEquals(old, old.forPlayers());
        var map = complete(HALL, marker("loot", "west", WEST, "crate"), DOORWAY,
                marker("ai", "guard", DOORWAY.box(), "patrol"), YARD);
        var players = map.forPlayers();
        assertEquals(complete(HALL, DOORWAY, YARD), players);
        assertDoesNotThrow(players::validate);
        assertFalse(players.json().contains("markerType"));
        assertFalse(players.json().contains("profile"));
        assertEquals(List.of(new Marker("west", WEST, "crate")), map.markers("loot"));
    }

    @Test void arbitraryMarkerTypesSurviveReloadAndOnlyTypeAndIdMustBeUnique(@TempDir Path dir) throws IOException {
        var loot = marker("loot", "hall", HALL.box(), "crate");
        var map = complete(HALL, loot, marker("ai", "hall", HALL.box(), "guard"),
                marker("custom_v2", "hall", HALL.box(), "special-1"), marker("loot", "second", WEST, "crate"));
        new MapLibrary(dir).save("test", map, null);
        var loaded = new MapLibrary(dir).load("test");
        assertEquals(map, loaded);
        assertEquals(List.of(new Marker("hall", HALL.box(), "crate"), new Marker("second", WEST, "crate")),
                loaded.markers("loot"));
        assertEquals(List.of(new Marker("hall", HALL.box(), "guard")), loaded.markers("ai"));
        assertEquals(List.of(new Marker("hall", HALL.box(), "special-1")), loaded.markers("custom_v2"));
        assertThrows(UnsupportedOperationException.class, () -> loaded.markers("ai").clear());
        var duplicates = complete(loot, marker("loot", "hall", EAST, "different"));
        assertThrows(IllegalArgumentException.class, duplicates::validate);
    }

    @Test void markerParametersAreExclusiveRequiredAndStrictlyTyped() {
        assertThrows(IllegalArgumentException.class, () -> area(MARKER, "a", WEST));
        assertThrows(IllegalArgumentException.class, () -> marker("loot", "a", WEST, null));
        assertThrows(IllegalArgumentException.class, () -> marker("", "a", WEST, "b"));
        assertThrows(IllegalArgumentException.class, () -> marker("loot", "a", WEST, "../b"));
        assertThrows(IllegalArgumentException.class, () -> marker("loot", "a".repeat(33), WEST, "b"));
        assertThrows(IllegalArgumentException.class, () -> complete().markers("BAD"));
        assertThrows(IllegalArgumentException.class, () -> new Zone(MARKER, "a", WEST, "a", "b", false, 0, "ai", "x"));
        assertThrows(IllegalArgumentException.class, () -> new Zone(MARKER, "a", WEST, null, null, true, 0, "ai", "x"));
        assertThrows(IllegalArgumentException.class, () -> new Zone(MARKER, "a", WEST, null, null, false, 1, "ai", "x"));
        String json = complete(marker("loot", "a", EAST, "crate")).json();
        for (String bad : List.of(json.replace("MARKER", "OUTDOOR"), json.replace(",\"profile\":\"crate\"", ""),
                json.replace("\"crate\"", "null"), json.replace("\"loot\"", "1"),
                json.replace("\"loot\"", "\"loot\",\"markerType\":\"ai\""))) {
            assertThrows(IllegalArgumentException.class, () -> MapLayout.parse(bad));
        }
    }

    @Test void markersShareTheZoneAndByteLimitsWithOrdinaryGeometry() {
        var zones = new ArrayList<>(complete().zones());
        String longest = "a".repeat(32);
        while (zones.size() < MapLayout.MAX_ZONES) {
            zones.add(marker(longest, "p" + zones.size(), WEST, longest));
        }
        var map = new MapLayout(1, DIMENSION, zones);
        assertDoesNotThrow(map::validate);
        String json = map.json();
        String atLimit = json + " ".repeat(MapLayout.MAX_JSON_BYTES - json.length());
        assertEquals(map, MapLayout.parse(atLimit));
        assertThrows(IllegalArgumentException.class, () -> MapLayout.parse(atLimit + " "));
        zones.add(marker("loot", "overflow", WEST, "crate"));
        assertThrows(IllegalArgumentException.class, () -> new MapLayout(1, DIMENSION, zones));
    }

    @Test void strictWireFormatRejectsUnknownDuplicateMissingOrCoercedFields() {
        String source = new MapLayout(1, DIMENSION, List.of(HALL)).json();
        for (String bad : List.of(source + "{}", source.replace("version", "unknown"),
                source.replace("\"version\":1", "\"version\":1,\"version\":1"),
                source.replace("\"version\":1", "\"version\":\"1\""),
                source.replace("\"id\":\"hall\"", "\"id\":42"),
                source.replace("\"open\":false", "\"open\":\"false\""),
                source.replace("\"x0\":0", "\"x0\":0,\"x0\":0"),
                source.replace("\"x0\":0,", ""), source.replace("\"x0\":0", "\"x0\":1.1"),
                source.replace("\"holdMs\":0", "\"holdMs\":4294967296"),
                source.replace("\"open\":false,", ""), source.replace("INDOOR", "TEST"))) {
            assertThrows(IllegalArgumentException.class, () -> MapLayout.parse(bad), bad);
        }
    }
}
