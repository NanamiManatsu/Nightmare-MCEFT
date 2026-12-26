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

class StepPathsTest {
    private static final double EPS = 1e-9;
    private static final Zone HALL = room("hall", 1, 9, 0, 8);
    private static final Zone DEPOT = room("depot", 10, 20, 0, 8);
    private static final Zone FRONT = link(DOOR, "front", "yard", "hall", 0, 1, 0, 2);
    private static final Zone INNER = link(WINDOW, "inner", "depot", "hall", 9, 10, 0, 2);

    private static Zone room(String id, int x0, int x1, int z0, int z1) {
        return new Zone(INDOOR, id, new Box(x0, 0, z0, x1, 6, z1), null, null, false, 0);
    }

    private static Zone link(Kind kind, String id, String from, String to, int x0, int x1, int z0, int z1) {
        return new Zone(kind, id, new Box(x0, 0, z0, x1, 3, z1), from, to, true, 0);
    }

    private static StepPaths paths(Zone... areas) {
        var zones = new ArrayList<Zone>();
        for (String side : List.of("west", "east")) {
            int x = side.equals("west") ? -5 : 25;
            var gate = new Box(x, 0, 0, x + 1, 3, 1);
            zones.add(new Zone(SPAWN, side, gate, null, null, false, 0));
            zones.add(new Zone(EXIT, side, gate, null, null, false, 8_000));
        }
        zones.add(new Zone(OUTDOOR, "yard", new Box(-8, 0, 0, 0, 6, 8), null, null, false, 0));
        zones.addAll(List.of(areas));
        return new StepPaths(new MapLayout(1, "minecraft:overworld", zones));
    }

    private static double attenuate(double distance) {
        return Math.pow(.5, distance / 8);
    }

    @Test void directSoundUsesThreeDimensionalFeetDistanceAndStopsAtTheRadius() {
        var paths = paths(HALL);
        assertEquals(1, paths.gain(1, 1, 1, 1, 1, 1, Map.of()));
        assertEquals(attenuate(5), paths.gain(1, 1, 1, 4, 5, 1, Map.of()), EPS);
        assertEquals(.5, paths.gain(-9, 1, 1, -1, 1, 1, Map.of()), EPS);
        assertTrue(paths.gain(-32, 1, 1, -.01, 1, 1, Map.of()) > 0);
        assertEquals(0, paths.gain(-33, 1, 1, -1, 1, 1, Map.of()));
        assertEquals(0, paths.gain(-1, 1, 1, -1, 33, 1, Map.of()));
        assertThrows(IllegalArgumentException.class, () -> paths.gain(Double.NaN, 1, 1, 1, 1, 1, Map.of()));
    }

    @Test void pointSourcesPayBothEndDistancesAndThePortalGapInEitherDirection() {
        var paths = paths(HALL, DEPOT, FRONT, INNER);
        var state = Map.of("front", 50, "inner", 0);
        double expected = .44 * .08 * attenuate(2 + 8 + 3);
        assertEquals(expected, paths.gain(-2, 1, 1, 13, 1, 1, state), EPS);
        assertEquals(expected, paths.gain(13, 1, 1, -2, 1, 1, state), EPS);
        assertEquals(.8 * attenuate(1 + Math.sqrt(18)), paths.gain(-1, 1, 1, 2, 4, 6, Map.of()), EPS);
        assertEquals(0, paths.gain(-19, 1, 1, 13, 1, 1, state));
    }

    @Test void unmarkedEndpointsHearOutsideWithoutBridgingUnrelatedNamedAreas() {
        var court = new Zone(OUTDOOR, "court", new Box(20, 0, 0, 30, 6, 8), null, null, false, 0);
        var east = link(DOOR, "east_gate", "court", "depot", 19, 20, 0, 2);
        var paths = paths(HALL, DEPOT, court, FRONT, east);
        assertEquals(.8 * attenuate(9 + 1), paths.gain(-9, 1, 1, 2, 1, 1, Map.of()), EPS);
        assertEquals(.8 * attenuate(9 + 1), paths.gain(2, 1, 1, -9, 1, 1, Map.of()), EPS);
        assertEquals(attenuate(22), paths.gain(-1, 1, 1, 21, 1, 1, Map.of()), EPS);
        assertEquals(0, paths.gain(-1, 1, 1, 11, 1, 1, Map.of()));
        assertEquals(0, paths.gain(8, 1, 1, 11, 1, 1, Map.of()));
        assertEquals(0, paths.gain(8, 1, 1, 21, 1, 1, Map.of()));
    }

    @Test void overlappingOutdoorAndLargerIndoorBoxesCannotBypassASealedRoom() {
        var large = room("large", -4, 7, 0, 8);
        var small = room("small", -3, -1, 0, 2);
        var paths = paths(large, small);
        assertEquals(0, paths.gain(-2, 1, 1, -1, 1, 1, Map.of()));
        assertEquals(0, paths.gain(-1, 1, 1, -2, 1, 1, Map.of()));
        assertEquals(0, paths.gain(-2, 1, 1, -5, 1, 1, Map.of()));
        assertEquals(attenuate(2), paths.gain(-1, 1, 1, 1, 1, 1, Map.of()), EPS);
    }

    @Test void changesToSourceOpeningsAndListenerCannotLeaveStaleRoutes() {
        var side = link(WINDOW, "side", "hall", "yard", 0, 1, 6, 8);
        var paths = paths(HALL, FRONT, side);
        var state = new HashMap<String, Integer>();
        assertEquals(.8 * attenuate(2), paths.gain(-1, 1, 1, 2, 1, 1, state), EPS);
        state.put("front", 0);
        assertEquals(.8 * attenuate(2 * Math.sqrt(26)), paths.gain(-1, 1, 1, 2, 1, 1, state), EPS);
        assertEquals(.8 * attenuate(1 + Math.sqrt(26)), paths.gain(-1, 1, 1, 2, 1, 7, state), EPS);
        assertEquals(.8 * attenuate(2), paths.gain(-1, 1, 7, 2, 1, 7, state), EPS);
        state.clear();
        assertEquals(.8 * attenuate(2), paths.gain(-1, 1, 1, 2, 1, 1, state), EPS);
    }

    @Test void indoorCycleUsesTheBestPathAndFixedOpeningsCannotBeClosed() {
        var landing = room("landing", 1, 20, 9, 11);
        var a = link(OPENING, "a", "hall", "landing", 1, 3, 8, 9);
        var b = link(OPENING, "b", "landing", "depot", 12, 14, 8, 9);
        var paths = paths(DEPOT, INNER, HALL, landing, b, a);
        assertEquals(.8 * attenuate(3), paths.gain(8, 1, 2, 12, 1, 2, Map.of()), EPS);
        var closed = Map.of("inner", 0, "a", 0, "b", 0);
        double detour = .8 * .8 * attenuate(Math.sqrt(61) + 9 + 6);
        assertEquals(detour, paths.gain(8, 1, 2, 12, 1, 2, closed), EPS);
        assertEquals(detour, paths.gain(12, 1, 2, 8, 1, 2, closed), EPS);
    }

    @Test void demoUsesRelativeCoordinatesAndBothDoorDefaultsWithoutInventingUpstairsAccess() {
        var demo = new StepPaths(null);
        assertEquals(attenuate(2), demo.gain(3, 1, 1, 5, 1, 1, Map.of()), EPS);
        assertEquals(.8 * attenuate(2), demo.gain(-1, 1, 1, 1, 1, 1, Map.of()), EPS);
        assertEquals(.08 * attenuate(2), demo.gain(-1, 1, 1, 1, 1, 1, Map.of("front", 0)), EPS);
        assertEquals(.44 * attenuate(2), demo.gain(1, 1, 1, -1, 1, 1, Map.of("front", 0, "side", 50)), EPS);
        assertEquals(0, demo.gain(1, 1, 1, 1, 5, 1, Map.of()));
    }
}
