package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Box;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.environment.MapLibrary;
import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import static io.github.nanamimanatsu.mceft.environment.MapLayout.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class MapDraftTest {
    private static final String WORLD = "minecraft:overworld";
    private final MapDraft draft = new MapDraft("yard", WORLD, null);

    private void box(int start, int end) {
        draft.select(true, new BlockPos(start, 67, 1));
        draft.select(false, new BlockPos(end, 65, -1));
    }

    private void gates() {
        box(-6, -4);
        draft.mark(SPAWN, "west", 0);
        draft.mark(EXIT, "west", 1_000);
        box(6, 4);
        draft.mark(SPAWN, "east", 0);
        draft.mark(EXIT, "east", 300_000);
    }

    @Test void requiresBothCornersAndConvertsInclusiveReversedBlocksOnce() {
        assertTrue(draft.dirty());
        assertThrows(IllegalArgumentException.class, draft::requireClean);
        assertThrows(IllegalArgumentException.class, () -> draft.requireDimension("minecraft:the_end"));
        draft.select(true, new BlockPos(1, -2, 4));
        assertThrows(IllegalArgumentException.class, () -> draft.mark(INDOOR, "loft", 0));
        assertThrows(IllegalArgumentException.class, draft::undo);
        draft.select(false, draft.a());
        assertEquals(1, draft.mark(INDOOR, "loft", 0));
        assertEquals(new Box(1, -2, 4, 2, -1, 5), draft.map().zones().getFirst().box());
        box(-2, -5);
        assertEquals(2, draft.mark(INDOOR, "loft", 0));
        assertEquals(2, draft.mark(INDOOR, "loft", 0));
        assertEquals(new Box(-5, 65, -1, -1, 68, 2), draft.map().zones().getLast().box());
        draft.undo();
        assertEquals(1, draft.map().zones().size());
        assertEquals(new BlockPos(-2, 67, 1), draft.a());
        assertEquals(new BlockPos(-5, 65, -1), draft.b());
    }

    @Test void gateAndLinkReplacementKeepNumbersAndUndoRestoresDanglingReferences() {
        gates();
        assertEquals(4, draft.mark(EXIT, "east", 8_000));
        assertEquals(8_000, draft.map().zones().get(3).holdMs());
        assertThrows(IllegalArgumentException.class, () -> draft.mark(EXIT, "east", 0));
        draft.undo();
        assertEquals(300_000, draft.map().zones().get(3).holdMs());
        box(-6, -1);
        draft.mark(OUTDOOR, "yard", 0);
        box(1, 6);
        draft.mark(INDOOR, "cabin", 0);
        box(0, 0);
        assertEquals(7, draft.link(DOOR, "front", "yard", "cabin", false));
        var original = draft.map();
        original.validate();
        assertEquals(7, draft.link(WINDOW, "front", "yard", "cabin", true));
        assertThrows(IllegalArgumentException.class, () -> draft.link(OPENING, "front", "yard", "cabin", false));
        draft.remove(5);
        assertThrows(IllegalArgumentException.class, draft.map()::validate);
        assertThrows(IllegalArgumentException.class, () -> draft.remove(7));
        draft.undo();
        assertEquals(WINDOW, draft.map().zones().getLast().kind());
        draft.undo();
        assertEquals(original, draft.map());
    }

    @Test void markerNumbersAreScopedByTypeAndPersistAcrossReopen(@TempDir Path path) throws IOException {
        var maps = new MapLibrary(path);
        gates();
        box(-6, -1);
        draft.mark(OUTDOOR, "west", 0);
        box(1, 6);
        draft.mark(INDOOR, "cabin", 0);
        box(0, 0);
        draft.link(DOOR, "west", "west", "cabin", false);
        var base = draft.map();

        draft.select(true, new BlockPos(-1, 65, 0));
        draft.select(false, draft.a());
        assertEquals(8, draft.marker("loot", "west", "supplies"));
        assertEquals(new Box(-1, 65, 0, 0, 66, 1), draft.map().zones().get(7).box());
        assertEquals(9, draft.marker("ai", "west", "patrol"));
        assertEquals(10, draft.marker("event", "west", "signal"));
        var original = draft.map();
        box(-4, -6);
        assertEquals(8, draft.marker("loot", "west", "tools"));
        assertEquals(8, draft.marker("loot", "west", "tools"));
        var changed = draft.map();
        assertEquals(base, changed.forPlayers());
        assertEquals(new Box(-6, 65, -1, -3, 68, 2), changed.zones().get(7).box());
        assertEquals("tools", changed.zones().get(7).profile());
        assertEquals(original.zones().subList(8, 10), changed.zones().subList(8, 10));
        draft.undo();
        assertEquals(original, draft.map());
        draft.remove(9);
        assertTrue(draft.map().markers("ai").isEmpty());
        draft.undo();
        draft.save(maps);
        var reopened = new MapDraft("yard", WORLD, maps.load("yard"));
        assertEquals(original, reopened.map());
        assertEquals("patrol", reopened.map().markers("ai").getFirst().profile());
        assertEquals("signal", reopened.map().markers("event").getFirst().profile());
        reopened.requireClean();
    }

    @Test void invalidMarkerArgumentsLeaveDraftAndHistoryIntact() {
        assertThrows(IllegalArgumentException.class, () -> draft.marker("loot", "shelf", "tools"));
        box(0, 1);
        assertThrows(IllegalArgumentException.class, () -> draft.marker("Bad", "shelf", "tools"));
        assertThrows(IllegalArgumentException.class, () -> draft.marker("loot", "a".repeat(33), "tools"));
        assertThrows(IllegalArgumentException.class, () -> draft.marker("loot", "shelf", "../tools"));
        assertTrue(draft.map().zones().isEmpty());
        assertThrows(IllegalArgumentException.class, draft::undo);
    }

    @Test void invalidOrStaleSavePreservesWorkAndSaveAsUsesANewBaseline(@TempDir Path path) throws IOException {
        var maps = new MapLibrary(path);
        assertThrows(IllegalArgumentException.class, () -> draft.save(maps));
        assertTrue(maps.names().isEmpty());
        gates();
        draft.save(maps);
        draft.requireClean();
        var stored = maps.load("yard");
        assertThrows(IllegalArgumentException.class, () -> new MapDraft("yard", "minecraft:the_end", stored));
        var other = new MapDraft("yard", WORLD, stored);
        other.select(true, new BlockPos(0, 65, 0));
        other.select(false, new BlockPos(0, 65, 0));
        other.requireClean();
        other.mark(INDOOR, "cabin", 0);
        draft.mark(EXIT, "east", 10_000);
        draft.save(maps);
        assertThrows(IOException.class, () -> other.save(maps));
        assertThrows(IOException.class, () -> other.saveAs(maps, "yard"));
        assertThrows(IllegalArgumentException.class, other::requireClean);
        assertEquals(draft.map(), maps.load("yard"));
        assertEquals("yard", other.name());
        other.saveAs(maps, "copy");
        assertEquals("copy", other.name());
        assertEquals(other.map(), maps.load("copy"));
        other.requireClean();
        other.undo();
        assertTrue(other.dirty());
        other.save(maps);
        assertEquals(stored, maps.load("copy"));
        assertEquals(draft.map(), maps.load("yard"));
        assertEquals(List.of("copy", "yard"), maps.names());
    }

    @Test void fullDraftAllowsReplacementAndFailedAppendDoesNotConsumeUndo() {
        gates();
        for (int i = 4; i < MapLayout.MAX_ZONES; i++) {
            box(i, i);
            draft.mark(INDOOR, "loft", 0);
        }
        box(-6, -4);
        assertEquals(2, draft.mark(EXIT, "west", 5_000));
        assertThrows(IllegalArgumentException.class, () -> draft.mark(OUTDOOR, "yard", 0));
        draft.undo();
        assertEquals(1_000, draft.map().zones().get(1).holdMs());
        assertEquals(MapLayout.MAX_ZONES, draft.map().zones().size());
        for (int i = 1; i < 64; i++) draft.undo();
        assertThrows(IllegalArgumentException.class, draft::undo);
    }
}
