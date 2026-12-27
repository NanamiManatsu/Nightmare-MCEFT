package io.github.nanamimanatsu.mceft.motion;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;

import static io.github.nanamimanatsu.mceft.motion.ControlProfile.*;

final class TrialProfiles {
    private TrialProfiles() {}
    static final ControlProfile TEST = load();

    private static ControlProfile load() {
        try {
            var library = ControlFiles.load(Path.of(System.getProperty("mceft.motion.controls")));
            if (library.personal().isPresent()) return library.select(library.trial(true));
            // Public CI only. A fixture exercises the two trigger modes without claiming a private replay.
            var b = library.defaults();
            var buttons = new LinkedHashMap<>(b.buttons());
            for (String name : List.of("LeanLockLeft", "LeanLockRight"))
                buttons.put(name, new Binding(Trigger.Press, buttons.get(name).options()));
            buttons.put("ThrowItem", new Binding(Trigger.Press, List.of(Chord.of("LeftControl+Mouse1"))));
            return new ControlProfile(buttons, b.axes(), b.doubleClickMs(), b.sensitivity(), b.aimSensitivity(),
                    b.invertX(), b.invertY());
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
