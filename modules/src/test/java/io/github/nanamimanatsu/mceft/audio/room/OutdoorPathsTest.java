package io.github.nanamimanatsu.mceft.audio.room;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Box;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Kind;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Zone;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static io.github.nanamimanatsu.mceft.environment.MapLayout.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class OutdoorPathsTest {
    private static final double EPS = 1e-9;
    private static final Zone YARD = new Zone(OUTDOOR, "yard", box(-10, 30, -5, 15), null, null, false, 0);
    private static final Zone HALL = indoor("hall", 1, 9, 0, 8);
    private static final Zone DEPOT = indoor("depot", 10, 20, 0, 8);
    private static final Zone FRONT = portal(DOOR, "front", box(0, 1, 0, 2), "yard", "hall");
    private static final Zone INNER = portal(WINDOW, "inner", box(9, 10, 0, 2), "depot", "hall");

    private static Box box(int x0, int x1, int z0, int z1) {
        return new Box(x0, 0, z0, x1, 3, z1);
    }

    private static Zone indoor(String id, int x0, int x1, int z0, int z1) {
        return new Zone(INDOOR, id, box(x0, x1, z0, z1), null, null, false, 0);
    }

    private static Zone portal(Kind kind, String id, Box box, String from, String to) {
        return new Zone(kind, id, box, from, to, true, 0);
    }

    private static OutdoorPaths paths(Zone... areas) {
        var zones = new ArrayList<>(List.of(YARD));
        for (String side : List.of("west", "east")) {
            int x = side.equals("west") ? -5 : 25;
            zones.add(new Zone(SPAWN, side, box(x, x + 1, 0, 1), null, null, false, 0));
            zones.add(new Zone(EXIT, side, box(x, x + 1, 0, 1), null, null, false, 8_000));
        }
        zones.addAll(List.of(areas));
        var layout = new MapLayout(1, "minecraft:overworld", zones);
        layout.validate();
        return new OutdoorPaths(layout);
    }

    @Test void outdoorUnmarkedAndDisconnectedRoomsHaveNoAdditionalMix() {
        var paths = paths(HALL, DEPOT, INNER);
        for (String room : List.of("yard", "", "unknown", "hall", "depot")) {
            assertEquals(0, paths.exposure(room, 1, 1, 1, Map.of()));
        }
        assertEquals(0, paths(HALL, FRONT).exposure("yard", 0, 1, 1, Map.of()));
    }

    @Test void nearestSurfaceDistanceAndMutableOpennessBothAffectTheListener() {
        var paths = paths(HALL, FRONT);
        var open = new HashMap<String, Integer>();
        assertEquals(.8, paths.exposure("hall", 1, 1, 1, open), EPS);
        // Relative to the nearest point (1, 1, 2) the gaps are 3 and 4 blocks.
        assertEquals(.8 * Math.pow(.5, 5.0 / 8), paths.exposure("hall", 4, 1, 6, open), EPS);
        open.put("front", 50);
        assertEquals(.44, paths.exposure("hall", 1, 1, 1, open), EPS);
        open.put("front", 0);
        assertEquals(.08, paths.exposure("hall", 1, 1, 1, open), EPS);
        open.clear();
        assertEquals(.8, paths.exposure("hall", 1, 1, 1, open), EPS);
    }

    @Test void permanentlyOpenPassagesIgnoreOverridesAndClosedWindowsLeak() {
        var opening = portal(OPENING, "arch", FRONT.box(), "hall", "yard");
        var window = new Zone(WINDOW, "window", FRONT.box(), "hall", "yard", false, 0);
        assertEquals(.8, paths(HALL, opening).exposure("hall", 1, 1, 1, Map.of("arch", 0)), EPS);
        var paths = paths(HALL, window);
        assertEquals(.08, paths.exposure("hall", 1, 1, 1, Map.of()), EPS);
        assertEquals(.26, paths.exposure("hall", 1, 1, 1, Map.of("window", 25)), EPS);
    }

    @Test void competingEntrancesSwitchWithMovementWithoutAddingTheirGains() {
        var hall = indoor("hall", 1, 17, 0, 8);
        var back = portal(WINDOW, "back", box(17, 18, 0, 2), "hall", "yard");
        var paths = paths(hall, FRONT, back);
        assertEquals(.4, paths.exposure("hall", 9, 1, 1, Map.of()), EPS);
        assertEquals(.2, paths.exposure("hall", 1, 1, 1, Map.of("front", 0)), EPS);
        var partial = Map.of("front", 50);
        assertEquals(.44, paths.exposure("hall", 1, 1, 1, partial), EPS);
        assertEquals(.8 * Math.pow(.5, 1.0 / 8), paths.exposure("hall", 16, 1, 1, partial), EPS);
    }

    @Test void distancesAndTransmissionsAccumulateThroughIntermediateRooms() {
        var paths = paths(HALL, DEPOT, FRONT, INNER);
        // Eight blocks between portals, then eight from the inner window to the listener.
        assertEquals(.8 * .8 / 4, paths.exposure("depot", 18, 1, 1, Map.of()), EPS);
        assertEquals(.44 * .08 / 4, paths.exposure("depot", 18, 1, 1, Map.of("front", 50, "inner", 0)), EPS);
        assertEquals(.8 / 2, paths.exposure("hall", 9, 1, 1, Map.of()), EPS);
    }

    @Test void cycleSelectsTheStrongerDetourAndCannotAmplifyItself() {
        var landing = indoor("landing", 1, 20, 9, 11);
        var a = portal(OPENING, "a", box(1, 3, 8, 9), "hall", "landing");
        var b = portal(OPENING, "b", box(12, 14, 8, 9), "landing", "depot");
        var paths = paths(landing, b, INNER, DEPOT, a, HALL, FRONT);
        double direct = .8 * .8 * Math.pow(.5, (8 + 2) / 8.0);
        double detour = .8 * .8 * .8 * Math.pow(.5, (6 + 9 + 6) / 8.0);
        assertEquals(direct, paths.exposure("depot", 12, 1, 2, Map.of()), EPS);
        assertEquals(detour, paths.exposure("depot", 12, 1, 2, Map.of("inner", 0)), EPS);
        assertEquals(direct, paths.exposure("depot", 12, 1, 2, Map.of()), EPS);
        assertEquals(0, paths(HALL, DEPOT, landing, a, b, INNER).exposure("hall", 1, 1, 1, Map.of()));
    }

    @Test void invalidSamplesCannotPoisonTheNextUpdate() {
        var paths = paths(HALL, DEPOT, FRONT, INNER);
        assertThrows(IllegalArgumentException.class, () -> paths.exposure("hall", Double.NaN, 0, 0, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> paths.exposure("hall", 1, 1, 1, Map.of("front", -1)));
        assertThrows(IllegalArgumentException.class,
                () -> paths.exposure("hall", 1, 1, 1, Map.of("front", 20, "inner", 101)));
        assertEquals(.224, paths.exposure("hall", 1, 1, 1, Map.of("front", 20)), EPS);
    }
}
