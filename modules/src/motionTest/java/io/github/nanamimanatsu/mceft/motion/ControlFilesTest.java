package io.github.nanamimanatsu.mceft.motion;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static io.github.nanamimanatsu.mceft.motion.ControlFiles.*;
import static io.github.nanamimanatsu.mceft.motion.ControlProfile.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class ControlFilesTest {
    @Test void freshCheckoutIsExplicitAboutWhatIsMissing(@TempDir Path path) throws IOException {
        var profiles = load(path.resolve("absent"));
        var standard = profiles.select(Selection.DEFAULT);
        assertEquals(80, standard.buttons().size());
        assertEquals(7, standard.axes().size());
        assertEquals(8, standard.shared().size());
        assertEquals(300, standard.doubleClickMs());
        assertEquals(Selection.DEFAULT, profiles.trial(false));
        assertThrows(IllegalStateException.class, () -> profiles.select(Selection.PERSONAL));
        assertEquals(List.of(Chord.of("Delete")), standard.buttons().get("ThrowItem").options());
        assertThrows(UnsupportedOperationException.class, () -> standard.buttons().clear());
        assertThrows(UnsupportedOperationException.class, () -> standard.axes().get("LeanX").pairs().clear());
    }

    @Test void corruptLocalSettingsCannotSilentlyBecomeDefaultTests(@TempDir Path path) throws IOException {
        assertThrows(IOException.class, () -> load(path));
        Path index = path.resolve("test-selection.json");
        Files.writeString(index, "broken");
        assertThrows(IOException.class, () -> load(path));
        String bad = """
                {"firstUse":"default","restoreDefaults":"default","preservePersonalOnReset":true,
                "manualTest":"P","automatedTest":"P","profiles":{"default":{"file":"A.json","sha256":"0"}}}
                """;
        Files.writeString(path.resolve("A.json"), "{}");
        Files.writeString(index, bad);
        assertTrue(assertThrows(IOException.class, () -> load(path)).getMessage().contains("checksum"));
        Files.writeString(index, bad.replace("A.json", "../A.json"));
        assertTrue(assertThrows(IOException.class, () -> load(path)).getMessage().contains("filename"));
    }

    @Test void bothActualProfilesAreIndependentAndRestorable() throws IOException {
        var dir = Path.of(System.getProperty("mceft.motion.controls"));
        var library = load(dir);
        assumeTrue(library.personal().isPresent(), "Local P unavailable. Personal profile validation not performed.");
        var standard = library.select(Selection.DEFAULT);
        var test = library.select(library.trial(false));
        assertEquals(Selection.PERSONAL, library.trial(false));
        assertEquals(Selection.PERSONAL, library.trial(true));
        assertEquals(9, test.shared().size());
        assertEquals(standard.axes(), test.axes());
        assertEquals(standard.doubleClickMs(), test.doubleClickMs());
        assertEquals(Set.of("LeanLockRight","LeanLockLeft","LeftStance","CheckChamber","Knife","QuickKnife","ThrowItem"),
                standard.buttons().keySet().stream().filter(k -> !standard.buttons().get(k).equals(test.buttons().get(k)))
                        .collect(Collectors.toSet()));
        assertEquals(new Binding(Trigger.Press, List.of(Chord.of("Mouse1+LeftControl"))), test.buttons().get("ThrowItem"));
        assertEquals(Trigger.Continuous, standard.buttons().get("LeanLockRight").trigger());
        assertEquals(Trigger.Press, test.buttons().get("LeanLockRight").trigger());
        assertEquals(defaults(), library.select(Selection.DEFAULT));
        assertSame(test, library.select(library.trial(true)));
        assertEquals(library, load(dir));
    }
}
