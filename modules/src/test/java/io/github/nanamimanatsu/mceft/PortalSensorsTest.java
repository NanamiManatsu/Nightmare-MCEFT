package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.PortalSensors.Cell;
import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Box;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Kind;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Zone;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static io.github.nanamimanatsu.mceft.PortalSensors.Cell.*;
import static io.github.nanamimanatsu.mceft.environment.MapLayout.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class PortalSensorsTest {
    private static Zone link(Kind kind, String id, int x, int width, boolean open) {
        return new Zone(kind, id, new Box(x, 70, -1, x + width, 71, 0), "inside", "outside", open, 0);
    }

    private static PortalSensors sensors(Zone... zones) {
        return new PortalSensors(new MapLayout(1, "minecraft:overworld", List.of(zones)));
    }

    @Test void ignoresNonLinksAndDoesNotScanPermanentOrOversizedLinks() {
        var sensors = sensors(new Zone(INDOOR, "room", new Box(0, 0, 0, 1, 1, 1), null, null, false, 0),
                link(OPENING, "arch", 0, 1, true),
                link(DOOR, "large", 0, 65, false),
                link(WINDOW, "huge", -30_000_000, 60_000_000, true));
        var initial = sensors.sampleBlocks((x, y, z) -> fail("Static links must never read blocks"));
        assertEquals(Map.of("arch", 100, "large", 0, "huge", 100), initial);
        assertThrows(UnsupportedOperationException.class, () -> initial.put("arch", 0));
        assertSame(initial, sensors.sample(null));
    }

    @Test void doorLeavesShareAreaAndOnlyPreviouslyObservedCellsCount() {
        var sensors = sensors(link(DOOR, "gate", -1, 4, true));
        var cells = new Cell[]{GLASS, EMPTY, OTHER, EMPTY};
        PortalSensors.Reader blocks = (x, y, z) -> {
            assertEquals(70, y);
            assertEquals(-1, z);
            return cells[x + 1];
        };
        var initial = sensors.sampleBlocks(blocks);
        assertEquals(Map.of("gate", 100), initial);
        cells[1] = cells[2] = CLOSED_DOOR;
        var shut = sensors.sampleBlocks(blocks);
        assertEquals(Map.of("gate", 0), shut);
        assertSame(shut, sensors.sampleBlocks(blocks));
        cells[1] = OPEN_DOOR;
        var half = sensors.sampleBlocks(blocks);
        assertEquals(Map.of("gate", 50), half);
        cells[1] = EMPTY;
        assertSame(half, sensors.sampleBlocks(blocks));
        cells[2] = OPEN_DOOR;
        assertEquals(initial, sensors.sampleBlocks(blocks));
        assertEquals(Map.of("gate", 0), shut);
        cells[1] = cells[2] = CLOSED_DOOR;
        assertEquals(shut, sensors.sampleBlocks(blocks));
    }

    @Test void brokenAndReplacedPanesRoundToNearestPercentAndDoNotCarryOverToAnotherRound() {
        var window = link(WINDOW, "panes", 0, 4, false);
        var sensors = sensors(window);
        var cells = new Cell[]{GLASS, GLASS, GLASS, OPEN_DOOR};
        PortalSensors.Reader blocks = (x, y, z) -> cells[x];
        assertEquals(Map.of("panes", 0), sensors.sampleBlocks(blocks));
        cells[0] = EMPTY;
        assertEquals(Map.of("panes", 33), sensors.sampleBlocks(blocks));
        cells[1] = EMPTY;
        assertEquals(Map.of("panes", 67), sensors.sampleBlocks(blocks));
        cells[2] = EMPTY;
        assertEquals(Map.of("panes", 100), sensors.sampleBlocks(blocks));
        assertEquals(Map.of("panes", 0), sensors(window).sampleBlocks(blocks));
        cells[0] = OTHER;
        cells[1] = GLASS;
        assertEquals(Map.of("panes", 33), sensors.sampleBlocks(blocks));
    }

    @Test void unavailableChunkFreezesOnlyItsLinkAndDoesNotCommitPartialDiscoveries() {
        var sensors = sensors(link(WINDOW, "panes", 15, 2, true), link(DOOR, "gate", 3, 1, false));
        var cells = new Cell[]{GLASS, UNLOADED};
        PortalSensors.Reader blocks = (x, y, z) -> x == 3 ? OPEN_DOOR : cells[x - 15];
        assertEquals(Map.of("panes", 100, "gate", 100), sensors.sampleBlocks(blocks));
        cells[0] = EMPTY;
        cells[1] = GLASS;
        var closed = sensors.sampleBlocks(blocks);
        assertEquals(Map.of("panes", 0, "gate", 100), closed);
        cells[0] = UNLOADED;
        cells[1] = EMPTY;
        assertSame(closed, sensors.sampleBlocks(blocks));
        cells[0] = EMPTY;
        assertEquals(Map.of("panes", 100, "gate", 100), sensors.sampleBlocks(blocks));
    }

    @Test void tracksTheLastBlockOfAFullSixtyFourBlockSelection() {
        var zone = new Zone(WINDOW, "last", new Box(-2, -1, -2, 2, 3, 2), "inside", "outside", true, 0);
        var sensors = sensors(zone);
        assertEquals(Map.of("last", 0), sensors.sampleBlocks((x, y, z) ->
                x == 1 && y == 2 && z == 1 ? GLASS : EMPTY));
        assertEquals(Map.of("last", 100), sensors.sampleBlocks((x, y, z) -> EMPTY));
    }
}
