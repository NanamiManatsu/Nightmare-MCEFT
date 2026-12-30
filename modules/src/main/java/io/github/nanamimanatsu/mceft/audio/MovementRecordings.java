package io.github.nanamimanatsu.mceft.audio;

import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.StepMixer;
import io.github.nanamimanatsu.mceft.audio.step.Surface;

import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static io.github.nanamimanatsu.mceft.audio.step.Surface.*;

/** Positive list for the local recording index. Body drops, mud and unconfirmed variants stay inactive. */
final class MovementRecordings {
    private static final Pattern HASH = Pattern.compile("[a-f0-9]{64}");
    private static final Map<String, Map<String, Float>> SOURCES = new HashMap<>();

    static {
        crawl(CONCRETE, "prone_concrete", 6, .7f);
        crawl(ASPHALT, "prone_asphalt_", 8, .8f);
        crawl(GRAVEL, "prone_gravel_", 8, .8f);
        crawl(SNOW, "snow_prone_", 6, .6f);
        crawl(GLASS, "prone_glass_", 8, 1);
        crawl(WHOLE_GLASS, "prone_whole_glass_", 6, 1);
        crawl(GRASS, "prone_grasslow_", 8, 1);
        crawl(METAL, "prone_metal", 6, 1);
        crawl(METAL_THIN, "prone_metal_thin_", 6, 1);
        crawl(WOOD, "prone_wood", 6, 1);
        crawl(WOOD_THIN, "prone_wood", 6, 1);
        crawl(SOIL, "soil_prone_", 8, .7f);
        crawl(SWAMP, "soil_prone_", 8, 1);
        crawl(PUDDLE, "prone_puddle_", 8, 1);
        crawl(PLASTIC, "prone_plastic_", 7, 1);
        crawl(GARBAGE, "prone_garbage_", 7, 1);
        crawl(TILE, "prone_tile_", 8, 1);
        crawl(SLATE, "prone_slate_", 8, 1);

        jump(CONCRETE, "jump_concrete", 3);
        jump(ASPHALT, "jump_asphalt_", 4);
        jump(GRAVEL, "jump_gravel_", 3);
        jump(SNOW, "snow_jump_", 2);
        jump(GLASS, "jump_glass_", 3);
        jump(WHOLE_GLASS, "jump_whole_glass_", 6);
        jump(GRASS, "jump_grasslow_", 6);
        jump(METAL, "jump_metal", 3);
        jump(METAL_THIN, "jump_metal_thin_", 10);
        jump(WOOD, "jump_wood_", 6);
        jump(WOOD_THIN, "jump_wood_thin_", 4);
        jump(SOIL, "soil_jump_", 4);
        jump(SWAMP, "soil_jump_", 4);
        jump(PUDDLE, "jump_puddle_", 4);
        jump(PLASTIC, "jump_plastic_", 5);
        jump(GARBAGE, "jump_garbage_", 8);
        jump(TILE, "jump_tile_", 3);
        jump(SLATE, "jump_slate_", 2);
    }

    private static void crawl(Surface surface, String stem, int count, float gain) {
        add(surface, Gait.CRAWL, stem, count, gain);
    }

    private static void jump(Surface surface, String stem, int count) {
        add(surface, Gait.JUMP, stem, count, surface == WHOLE_GLASS ? .8f : .6f);
    }

    private static void add(Surface surface, Gait gait, String stem, int count, float gain) {
        String folder = gait == Gait.CRAWL && surface == CONCRETE ? "pronesoundbank" : "sounds";
        for (int i = 1; i <= count; i++) {
            String number = stem.endsWith("_") && i < 10 ? "0" + i : Integer.toString(i);
            String name = "footsteps/audio/" + folder + "/" + stem + number + ".wav";
            SOURCES.computeIfAbsent(name, k -> new TreeMap<>()).put(StepMixer.key(surface, gait), gain);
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
                warn.accept("动作录音索引无效 " + fields[0]);
                continue;
            }
            var gains = new TreeMap<>(keys);
            gains.keySet().removeAll(provided);
            if (!gains.isEmpty() && selected.putIfAbsent(fields[0],
                    new Selection(fields[0], fields[2], gains)) != null) {
                warn.accept("重复的动作录音 " + fields[0]);
            }
        }
        return selected.values();
    }

    private MovementRecordings() {}
}
