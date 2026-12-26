package io.github.nanamimanatsu.mceft.environment;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Box;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Zone;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static io.github.nanamimanatsu.mceft.environment.MapLayout.Kind.*;
import static org.junit.jupiter.api.Assertions.*;

class MapLibraryTest {
    @TempDir Path directory;

    private static MapLayout layout(long hold) {
        var west = new Box(0, 0, 0, 2, 3, 2);
        var east = new Box(8, 0, 0, 10, 3, 2);
        return new MapLayout(1, "minecraft:overworld", List.of(
                new Zone(SPAWN, "west", west, null, null, false, 0),
                new Zone(SPAWN, "east", east, null, null, false, 0),
                new Zone(EXIT, "west", west, null, null, false, hold),
                new Zone(EXIT, "east", east, null, null, false, hold)));
    }

    @Test void readOnlyAccessCreatesNothingAndSuggestionsIgnoreUnrelatedFiles() throws IOException {
        var root = directory.resolve("maps");
        var library = new MapLibrary(root);
        assertTrue(library.names().isEmpty());
        assertThrows(IOException.class, () -> library.load("missing"));
        assertFalse(Files.exists(root));
        library.save("yard_2", layout(2_000), null);
        library.save("a-1", layout(1_000), null);
        Files.writeString(root.resolve("misc.txt"), "text");
        Files.writeString(root.resolve("bad.name.json"), "text");
        Files.createDirectory(root.resolve("directory.json"));
        assertEquals(List.of("a-1", "yard_2"), library.names());
    }

    @Test void fileNamesStayInsideTheLibraryAndInvalidDraftsNeverReplaceExistingMaps() throws IOException {
        var library = new MapLibrary(directory);
        for (String bad : List.of("", ".", "../map", "sub/map", "sub\\map", "map.json", "C:map",
                "UPPER", "com1", "con", "nul", "lpt7", "a".repeat(33))) {
            assertThrows(IllegalArgumentException.class, () -> library.save(bad, layout(1_000), null));
            assertThrows(IllegalArgumentException.class, () -> library.load(bad));
        }
        var initial = layout(3_000);
        library.save("yard", initial, null);
        var incomplete = new MapLayout(1, "minecraft:overworld", List.of());
        assertThrows(IllegalArgumentException.class, () -> library.save("yard", incomplete, initial));
        assertEquals(initial, library.load("yard"));
    }

    @Test void editsRequireTheOriginalSnapshotAndNeverOverwriteExternalChanges() throws IOException {
        var library = new MapLibrary(directory);
        var path = directory.resolve("yard.json");
        var initial = layout(3_000);
        var changed = layout(4_000);
        library.save("yard", initial, null);
        assertThrows(IOException.class, () -> library.save("yard", changed, null));
        assertEquals(initial, library.load("yard"));
        library.save("yard", changed, initial);
        assertEquals(changed, new MapLibrary(directory).load("yard"));
        Files.writeString(path, initial.json());
        assertThrows(IOException.class, () -> library.save("yard", layout(5_000), changed));
        assertEquals(initial, library.load("yard"));
        Files.delete(path);
        assertThrows(IOException.class, () -> library.save("yard", changed, initial));
        try (var files = Files.list(directory)) {
            assertEquals(0, files.count());
        }
    }

    @Test void corruptIncompleteOrOversizedFilesAreNotSilentlyReplaced() throws IOException {
        var library = new MapLibrary(directory);
        var path = directory.resolve("yard.json");
        for (String text : List.of("{", new MapLayout(1, "minecraft:overworld", List.of()).json(),
                layout(3_000).json() + " ".repeat(MapLayout.MAX_JSON_BYTES))) {
            Files.writeString(path, text);
            assertThrows(IOException.class, () -> library.load("yard"));
            assertThrows(IOException.class, () -> library.save("yard", layout(4_000), layout(3_000)));
            assertThrows(IOException.class, () -> library.save("yard", layout(4_000), null));
            assertEquals(text, Files.readString(path));
        }
    }

    @Test void twoEditorsWithTheSameBaseCannotBothPublish() throws Exception {
        var initial = layout(3_000);
        var library = new MapLibrary(directory);
        library.save("yard", initial, null);
        var start = new CountDownLatch(1);
        try (var executor = Executors.newFixedThreadPool(2)) {
            var first = executor.submit(() -> saveAfter(start, initial, layout(4_000)));
            var second = executor.submit(() -> saveAfter(start, initial, layout(5_000)));
            start.countDown();
            assertNotEquals(first.get(), second.get());
            assertEquals(first.get() ? layout(4_000) : layout(5_000), library.load("yard"));
        }
    }

    private boolean saveAfter(CountDownLatch start, MapLayout original, MapLayout edited) throws InterruptedException {
        start.await();
        try {
            new MapLibrary(directory).save("yard", edited, original);
            return true;
        } catch (IOException ex) {
            return false;
        }
    }
}
