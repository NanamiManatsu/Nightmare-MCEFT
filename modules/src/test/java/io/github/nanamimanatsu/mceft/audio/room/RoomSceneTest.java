package io.github.nanamimanatsu.mceft.audio.room;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Box;
import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Door;
import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Room;
import io.github.nanamimanatsu.mceft.audio.room.RoomScene.State;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RoomSceneTest {
    @Test void seamInsideCabinDoesNotRestartFadeAndMissingCornerIsOutside() {
        var rooms = RoomScene.demo().open();
        assertEquals(new State("yard", "yard", 0, true), rooms.update(-1, 1, 0, 0));
        assertEquals(new State("cabin", "yard", 0.5f, true), rooms.update(0, 1, 0, 0.25));
        assertEquals(new State("cabin", "yard", 1, false), rooms.update(4, 1, 0, 0.25));
        assertEquals("cabin", rooms.update(1, 1, 3, 0).roomId());
        assertEquals("yard", rooms.update(6, 1, 3, 0).roomId());
        assertEquals(new State("", "", 0, true), rooms.update(20, 1, 0, 1));
    }

    @Test void upperFloorIsSeparateAndReconnectStartsAtCurrentMix() {
        var map = RoomScene.demo();
        var first = map.open();
        assertEquals("cabin", first.update(2, 3.99, 0, 0).roomId());
        assertEquals(new State("upstairs", "yard", 1, true), first.update(2, 4, 0, 0));
        first.update(-1, 1, 0, 0.2);
        assertEquals(1, map.open().update(2, 4, 0, 0).indoorMix());
    }

    @Test void rapidReturnsBlendFromTheCurrentLevel() {
        var rooms = RoomScene.demo().open(1);
        rooms.update(-1, 1, 0, 0);
        assertEquals(0.5f, rooms.update(1, 1, 0, 0.5).indoorMix());
        assertEquals(0.5f, rooms.update(-1, 1, 0, 0).indoorMix());
        assertEquals(0.25f, rooms.update(-1, 1, 0, 0.5).indoorMix());
        assertEquals(0.625f, rooms.update(1, 1, 0, 0.5).indoorMix());
        assertEquals(1, rooms.update(1, 1, 0, 10).indoorMix());
        var instant = RoomScene.demo().open(0);
        instant.update(0, 1, 0, 0);
        assertEquals(0, instant.update(8, 1, 0, 0).indoorMix());
    }

    @Test void smallerIndoorWinsTiesUseStableIdAndOutdoorChangesAreVisible() {
        var large = new Room("hall", true, List.of(new Box(-10, 0, 0, 10, 8, 10)));
        var small = new Room("stairs", true, List.of(new Box(-4, 0, 0, 4, 8, 10)));
        var alsoSmall = new Room("upper", true, small.areas());
        var east = new Room("east", false, List.of(new Box(0, 0, 0, 2, 3, 2)));
        for (var order : List.of(List.of(large, small, alsoSmall, east), List.of(east, alsoSmall, small, large))) {
            var rooms = new RoomScene(order, List.of()).open();
            assertEquals(new State("stairs", "", 1, true), rooms.update(-1, 1, 1, 0));
            assertEquals(new State("stairs", "east", 1, true), rooms.update(1, 1, 1, 0));
            assertFalse(rooms.update(1, 1, 1, 0).changed());
            assertEquals("hall", rooms.update(4, 1, 1, 0).roomId());
        }
    }

    @Test void closingOneDoorLeavesTheOtherRouteAndOtherSessionsUnaffected() {
        var map = RoomScene.demo();
        var a = map.open();
        var b = map.open();
        a.update(1, 1, 1, 0);
        a.setOpen("side", true);
        a.setOpen("front", false);
        assertTrue(a.directlyConnected("cabin", "yard"));
        assertFalse(a.update(1, 1, 1, 0).changed());
        a.setOpen("side", false);
        assertFalse(a.directlyConnected("yard", "cabin"));
        assertTrue(b.isOpen("front"));
        assertFalse(b.isOpen("side"));
        assertTrue(b.directlyConnected("yard", "cabin"));
    }

    @Test void rejectsInvalidDefinitionsAndBadFrameInput() {
        assertThrows(IllegalArgumentException.class, () -> new Box(0, 0, 0, 1, 0, 1));
        var box = new Box(0, 0, 0, 5, 5, 5);
        var room = new Room("room", true, List.of(box));
        var yard = new Room("yard", false, List.of(box));
        var door = new Door("front", "room", "yard", true);
        assertThrows(IllegalArgumentException.class, () -> new RoomScene(List.of(room, room), List.of()));
        assertThrows(IllegalArgumentException.class, () -> new RoomScene(List.of(room), List.of(door)));
        assertThrows(IllegalArgumentException.class, () -> new RoomScene(List.of(room, yard), List.of(door, door)));
        assertThrows(IllegalArgumentException.class, () -> RoomScene.demo().open(Double.NaN));
        var session = RoomScene.demo().open();
        assertThrows(IllegalArgumentException.class, () -> session.update(1, 1, 1, -1));
        assertThrows(IllegalArgumentException.class, () -> session.setOpen("missing", true));
    }
}
