package io.github.nanamimanatsu.mceft.motion;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

import static io.github.nanamimanatsu.mceft.motion.ControlProfile.*;

/** Read-only import for local trials. No discovery of installations and no writes to control files. */
public final class ControlFiles {
    private ControlFiles() {}

    public enum Selection { DEFAULT, PERSONAL }
    public record Library(ControlProfile defaults, Optional<ControlProfile> personal,
                          Selection manual, Selection automated) {
        public ControlProfile select(Selection which) {
            return which == Selection.DEFAULT ? defaults :
                    personal.orElseThrow(() -> new IllegalStateException("Personal controls unavailable"));
        }
        public Selection trial(boolean replay) { return replay ? automated : manual; }
    }

    public static Library load(Path path) throws IOException {
        var standard = defaults();
        if (Files.notExists(path)) {
            return new Library(standard, Optional.empty(), Selection.DEFAULT, Selection.DEFAULT);
        }
        Path root = path.toRealPath();
        try {
            var index = json(read(root, "test-selection.json"));
            var profiles = index.getAsJsonObject("profiles");
            String first = index.get("firstUse").getAsString();
            String test = index.get("manualTest").getAsString();
            if (!"default".equals(first) || !first.equals(index.get("restoreDefaults").getAsString())
                    || first.equals(test) || !test.equals(index.get("automatedTest").getAsString())
                    || !index.get("preservePersonalOnReset").getAsBoolean())
                throw new IllegalArgumentException("Invalid default or test control selection");
            var base = profile(root, profiles.getAsJsonObject(first));
            if (!base.equals(standard)) throw new IllegalArgumentException("Default controls differ from project settings");
            var personal = profile(root, profiles.getAsJsonObject(test));
            return new Library(standard, Optional.of(personal), Selection.PERSONAL, Selection.PERSONAL);
        } catch (RuntimeException ex) {
            throw new IOException("Cannot verify trial controls. Check the selection, bindings and checksums.", ex);
        }
    }

    private static byte[] read(Path root, String name) throws IOException {
        if (!name.matches("[a-zA-Z0-9_-]{1,64}\\.json")) throw new IOException("Invalid control filename");
        Path file = root.resolve(name);
        if (Files.isSymbolicLink(file) || !Files.isRegularFile(file) || !file.toRealPath().getParent().equals(root))
            throw new IOException("Missing or invalid control file");
        try (var in = Files.newInputStream(file)) {
            var bytes = in.readNBytes(262145);
            if (bytes.length > 262144) throw new IOException("Control file exceeds 256 KiB");
            return bytes;
        }
    }

    private static ControlProfile profile(Path root, JsonObject ref) throws IOException {
        byte[] bytes = read(root, ref.get("file").getAsString());
        try {
            var hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            if (!hash.equalsIgnoreCase(ref.get("sha256").getAsString()))
                throw new IOException("Control checksum mismatch. Verify the local copy before a trial.");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        return parse(json(bytes));
    }

    private static JsonObject json(byte[] bytes) {
        return JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    static ControlProfile parse(JsonObject profile) {
        var buttons = new LinkedHashMap<String, Binding>();
        var axes = new LinkedHashMap<String, Axis>();
        for (var row : profile.getAsJsonArray("keyBindings")) {
            var key = row.getAsJsonObject();
            var options = new ArrayList<Chord>();
            for (var option : key.getAsJsonArray("variants")) options.add(chord(option.getAsJsonObject()));
            var binding = new Binding(Trigger.valueOf(key.get("pressType").getAsString()), options);
            if (buttons.put(key.get("keyName").getAsString(), binding) != null)
                throw new IllegalArgumentException("Duplicate button");
        }
        for (var row : profile.getAsJsonArray("axisBindings")) {
            var axis = row.getAsJsonObject();
            var pairs = new ArrayList<Pair>();
            for (var item : axis.getAsJsonArray("pairs")) {
                var pair = item.getAsJsonObject();
                pairs.add(new Pair(chord(pair.getAsJsonObject("positive")), chord(pair.getAsJsonObject("negative"))));
            }
            if (axes.put(axis.get("axisName").getAsString(), new Axis(pairs, flag(axis, "isInverted"))) != null)
                throw new IllegalArgumentException("Duplicate axis");
        }
        var standard = defaults();
        if (!buttons.keySet().equals(standard.buttons().keySet()) || !axes.keySet().equals(standard.axes().keySet()))
            throw new IllegalArgumentException("Incomplete or incompatible action/axis set");
        return new ControlProfile(buttons, axes,
                Math.toIntExact(Math.round(profile.get("DoubleClickTimeout").getAsDouble() * 1000)),
                profile.get("MouseSensitivity").getAsDouble(), profile.get("MouseAimingSensitivity").getAsDouble(),
                flag(profile, "InvertedXAxis"), flag(profile, "InvertedYAxis"));
    }

    private static boolean flag(JsonObject item, String key) { return item.has(key) && item.get(key).getAsBoolean(); }

    private static Chord chord(JsonObject item) {
        var keys = new HashSet<String>();
        for (var key : item.getAsJsonArray("keyCode")) {
            if (!keys.add(key.getAsString())) throw new IllegalArgumentException("Repeated key in chord");
        }
        if (flag(item, "isAxis")) {
            boolean positive = flag(item, "positiveAxis");
            keys.add(switch (item.get("axisName").getAsString()) {
                case "Mouse Scroll" -> positive ? "WheelUp" : "WheelDown";
                case "Mouse X" -> positive ? "MouseXPlus" : "MouseXMinus";
                case "Mouse Y" -> positive ? "MouseYPlus" : "MouseYMinus";
                default -> throw new IllegalArgumentException("Unsupported axis");
            });
        }
        return new Chord(keys);
    }
}
