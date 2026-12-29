package io.github.nanamimanatsu.mceft.audio;

import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.StepMixer;
import io.github.nanamimanatsu.mceft.audio.step.Surface;

import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static io.github.nanamimanatsu.mceft.audio.step.Surface.*;

/** Positive list for the local recording index. Body drops, mud and unconfirmed variants stay inactive. */
final class CrawlRecordings {
    private static final Pattern HASH = Pattern.compile("[a-f0-9]{64}");
    private static final Map<String, Map<String, Float>> SOURCES = new HashMap<>();

    static {
        add(CONCRETE, "prone_concrete", 6, .7f);
        add(ASPHALT, "prone_asphalt_0", 8, .8f);
        add(GRAVEL, "prone_gravel_0", 8, .8f);
        add(SNOW, "snow_prone_0", 6, .6f);
        add(GLASS, "prone_glass_0", 8, 1);
        add(WHOLE_GLASS, "prone_whole_glass_0", 6, 1);
        add(GRASS, "prone_grasslow_0", 8, 1);
        add(METAL, "prone_metal", 6, 1);
        add(METAL_THIN, "prone_metal_thin_0", 6, 1);
        add(WOOD, "prone_wood", 6, 1);
        add(WOOD_THIN, "prone_wood", 6, 1);
        add(SOIL, "soil_prone_0", 8, .7f);
        add(SWAMP, "soil_prone_0", 8, 1);
        add(PUDDLE, "prone_puddle_0", 8, 1);
        add(PLASTIC, "prone_plastic_0", 7, 1);
        add(GARBAGE, "prone_garbage_0", 7, 1);
        add(TILE, "prone_tile_0", 8, 1);
        add(SLATE, "prone_slate_0", 8, 1);
    }

    private static void add(Surface surface, String stem, int count, float gain) {
        String folder = surface == CONCRETE ? "pronesoundbank" : "sounds";
        for (int i = 1; i <= count; i++) {
            String name = "footsteps/audio/" + folder + "/" + stem + i + ".wav";
            SOURCES.computeIfAbsent(name, k -> new TreeMap<>()).put(StepMixer.key(surface, Gait.CRAWL), gain);
        }
    }

    record Selection(String name, String hash, Map<String, Float> gains) {}

    static Collection<Selection> select(String index, Set<String> provided, Consumer<String> warn) {
        // Sort by the original clip name. Reordering rows or renaming a content hash must not change selection.
        var selected = new TreeMap<String, Selection>();
        for (var it = index.lines().iterator(); it.hasNext();) {
            String line = it.next();
            if (!line.startsWith("footsteps/audio/")) continue;
            String[] fields = line.split("\t", 3);
            var keys = SOURCES.get(fields[0]);
            if (keys == null) continue;
            if (fields.length != 3 || !HASH.matcher(fields[2]).matches()
                    || !fields[1].equals("reserve/" + fields[2] + ".wav")) {
                warn.accept("爬行录音索引无效 " + fields[0]);
                continue;
            }
            var gains = new TreeMap<>(keys);
            gains.keySet().removeAll(provided);
            if (!gains.isEmpty() && selected.putIfAbsent(fields[0],
                    new Selection(fields[0], fields[2], gains)) != null) {
                warn.accept("重复的爬行录音 " + fields[0]);
            }
        }
        return selected.values();
    }

    private CrawlRecordings() {}
}
