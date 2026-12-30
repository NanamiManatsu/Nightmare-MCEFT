package io.github.nanamimanatsu.mceft.audio;

import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.StepMixer;
import io.github.nanamimanatsu.mceft.audio.step.Surface;

import java.util.*;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static io.github.nanamimanatsu.mceft.audio.step.Gait.*;
import static io.github.nanamimanatsu.mceft.audio.step.Surface.*;

/** Only named variants from the local index. Ambiguous material bindings stay inactive. */
final class MovementRecordings {
    private static final Pattern HASH = Pattern.compile("[a-f0-9]{64}");
    private static final Map<String, Map<String, Float>> SOURCES = new HashMap<>();
    private static final Map<String, String> SHARED = new HashMap<>();
    private static final Set<String> CROSSINGS = new HashSet<>();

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

        brisk(CONCRETE, "run_concrete", 6);
        brisk(ASPHALT, "run_asphalt_", 8);
        brisk(GRAVEL, "run_gravel_", 8);
        brisk(SNOW, "snow_run_", 8);
        brisk(GLASS, "run_glass_", 5);
        brisk(WHOLE_GLASS, "run_whole_glass_", 12);
        brisk(GRASS, "run2_grasslow_", 8);
        brisk(METAL, "run_metal", 6);
        brisk(METAL_THIN, "run_metal_thin_", 19);
        brisk(WOOD, "run_wood_", 10);
        brisk(WOOD_THIN, "run_wood_thin_", 12);
        brisk(SOIL, "soil_run_", 8);
        brisk(PUDDLE, "run_puddle_", 9);
        brisk(PLASTIC, "run_plastic_", 16);
        brisk(GARBAGE, "run_garbage_", 15);
        brisk(TILE, "run_tile_", 12);
        brisk(SLATE, "run_slate_", 10);

        drop(CONCRETE, "bodydrop_concrete", 2);
        drop(ASPHALT, "bodydrop_asphalt_", 3);
        drop(GRAVEL, "bodydrop_gravel_", 2);
        drop(SNOW, "snow_bodydrop_", 3);
        drop(GLASS, "bodydrop_glass_", 1);
        drop(GLASS, "body_drop_glass_", 2);
        drop(WHOLE_GLASS, "body_drop_whole_glass_", 5);
        drop(GRASS, "bodydrop_grasslow_", 3);
        drop(METAL, "body_drop_metal_", 5);
        drop(METAL_THIN, "body_drop_metal_thin_", 5);
        drop(WOOD, "body_drop_wood_", 4);
        drop(WOOD, "bodydrop_wood_", 1);
        drop(WOOD_THIN, "body_drop_wood_thin_", 4);
        drop(SOIL, "soil_bodydrop_", 1);
        drop(SWAMP, "soil_bodydrop_", 1);
        drop(PUDDLE, "bodydrop_puddle_", 2);
        drop(PLASTIC, "body_drop_plastic_", 5);
        drop(GARBAGE, "body_drop_garbage_", 6);
        drop(TILE, "body_drop_tile_", 4);
        drop(TILE, "bodydrop_tile_", 2);
        drop(SLATE, "bodydrop_slate_", 2);
        // Shared banks are explicit. Thick wood has a separate low-stance set, and
        // the sheet-metal debris uses different crawl recordings from thin metal.
        crawl(WOOD_THICK, "prone_wood", 6, 1);
        jump(WOOD_THICK, "jump_wood_", 6);
        drop(WOOD_THICK, "bodydrop_wood_", 1);
        brisk(WOOD_THICK, "run_wood_", 10);
        add(WOOD_THICK, Gait.WALK, "walk_wood_", 6, .68f);
        add(WOOD_THICK, Gait.RUN, "sprint_wood_", 6, .68f);
        add(WOOD_THICK, Gait.STOP, "stop_wood_", 6, .68f);
        add(WOOD_THICK, Gait.LAND, "landing_wood_", 6, 1);
        add(WOOD_THICK, Gait.TURN, "turn_wood_", 5, .45f);
        range(StepMixer.key(WOOD_THICK, Gait.CROUCH), "sounds", "walk_wood_", 12, 17, .68f);

        crawl(GARBAGE_METAL, "prone_metal_thin", 6, 1);
        jump(GARBAGE_METAL, "jump_proflist_", 5);
        drop(GARBAGE_METAL, "bodydrop_proflist_", 2);
        brisk(GARBAGE_METAL, "run_proflist_", 10);
        add(GARBAGE_METAL, Gait.WALK, "walk_proflist_", 6, .68f);
        add(GARBAGE_METAL, Gait.CROUCH, "walk_proflist_", 6, .68f);
        add(GARBAGE_METAL, Gait.RUN, "sprint_proflist_", 6, .68f);
        add(GARBAGE_METAL, Gait.STOP, "stop_proflist_", 2, .68f);
        add(GARBAGE_METAL, Gait.LAND, "landing_proflist_", 5, 1);
        add(GARBAGE_METAL, Gait.TURN, "turn_proflist_", 5, .45f);

        add(SWAMP, Gait.CROUCH, "swamp_walk_", 6, .68f);
        add(CONCRETE, Gait.STOP, "stop_asphalt_", 6, .68f);
        add(CONCRETE, Gait.RUN, "sprint_asphalt_", 6, .68f);
        // Asphalt omits variation 03 in its sprint bank. Concrete includes it.
        add(ASPHALT, Gait.RUN, "sprint_asphalt_", 2, .68f);
        range(StepMixer.key(ASPHALT, Gait.RUN), "sounds", "sprint_asphalt_", 4, 6, .68f);
        range(StepMixer.key(ASPHALT, Gait.RUN), "sounds", "sprint_asphalt_", 8, 8, .68f);
        // The landing event explicitly refers to these clips for low passive drops.
        soft(CONCRETE, "concrete");
        soft(METAL, "metal_thick");
        soft(WOOD, "wood_thick");
        soft(SOIL, "soil");
        soft(GRASS, "grasslow");
        soft(ASPHALT, "asphalt");
        soft(GLASS, "broke_glass");
        soft(GRAVEL, "gravel");
        soft(METAL_THIN, "metal_thin");
        soft(PUDDLE, "puddle");
        soft(SLATE, "slate");
        soft(TILE, "tile");
        soft(WOOD_THICK, "wood_thick");
        soft(SWAMP, "swamp");
        soft(GARBAGE_METAL, "metal_thin");
        soft(PLASTIC, "plastic");
        soft(WOOD_THIN, "wood_thin");
        add(StepMixer.GEAR, "sounds", "gear_stereo", 34, 1);
        add(StepMixer.SHIFT, "sounds", "gear_fast_stereo", 11, 1);
        crossings();
    }

    private static void crossings() {
        equipment(VAULT_GRAB, "vault", 10, .4f);
        equipment(SPRINT_VAULT_GRAB, "sprintvault", 15, .5f);
        equipment(CLIMB_GRAB, "climb", 15, .3f);

        // Surface sets explicitly reuse these banks. Missing slots have no implicit material fallback.
        for (Surface s : EnumSet.complementOf(EnumSet.of(GLASS, GARBAGE, WHOLE_GLASS, SNOW, GENERIC))) {
            if (s != ASPHALT) {
                share(s, VAULT_START, StepMixer.key(s, JUMP));
                share(s, SPRINT_VAULT_START, StepMixer.key(s, JUMP));
                if (s != WOOD) share(s, CLIMB_START, StepMixer.key(s, JUMP));
            }
            share(s, VAULT_END, StepMixer.softKey(s));
            share(s, SPRINT_VAULT_END, StepMixer.key(s, LAND));
            if (s != WOOD) share(s, CLIMB_END, StepMixer.key(s, WALK));
        }
        for (Surface s : List.of(CONCRETE, METAL, METAL_THIN, PLASTIC, WOOD, WOOD_THICK, WOOD_THIN)) {
            String material = s == WOOD_THICK ? "wood" : s.key();
            String vault = "vault_" + material;
            String sprint = "sprintvault_" + material;
            float grab = s == METAL || s == METAL_THIN || s == WOOD_THIN ? .5f : .8f;
            hand(s, VAULT_GRAB, "grap_" + (s == CONCRETE ? sprint : vault), grab);
            hand(s, VAULT_SLIDE, "slide_" + vault, .8f);
            // Thick wood's sprint set really uses the ordinary grab and slide.
            hand(s, SPRINT_VAULT_GRAB, "grap_" + (s == WOOD_THICK ? vault : sprint), .8f);
            // The two concrete slide events share all five takes.
            hand(s, SPRINT_VAULT_SLIDE, "slide_" + (s == WOOD_THICK || s == CONCRETE ? vault : sprint), .8f);
            if (s == WOOD) continue;
            hand(s, CLIMB_GRAB, "grap_climb_" + (s == WOOD_THICK ? "wood_thin" : material),
                    s == METAL ? .3f : .5f);
            if (s != METAL) hand(s, CLIMB_SLIDE, "slide_climb_" + material, .8f);
        }
    }

    private static void share(Surface surface, Gait gait, String source) {
        String key = StepMixer.key(surface, gait);
        CROSSINGS.add(key);
        SHARED.put(key, source);
    }

    private static void equipment(Gait grab, String name, int count, float gain) {
        CROSSINGS.add(grab.crossingGear());
        add(grab.crossingGear(), "sounds", "gear_" + name + "_stereo", count, gain);
    }

    private static void hand(Surface surface, Gait gait, String stem, float gain) {
        String key = StepMixer.key(surface, gait);
        CROSSINGS.add(key);
        // There is no second concrete climb grab in the event table.
        if (surface == CONCRETE && gait == CLIMB_GRAB) {
            add(key, "sounds", stem, 1, gain);
            range(key, "sounds", stem, 3, 5, gain);
        } else add(key, "sounds", stem, 5, gain);
    }

    static Set<String> crossingKeys() { return Collections.unmodifiableSet(CROSSINGS); }

    static void linkCrossings(Map<String, List<float[]>> groups) {
        SHARED.forEach((key, source) -> {
            var clips = groups.get(source);
            if (clips != null) groups.putIfAbsent(key, clips);
        });
    }

    private static void crawl(Surface surface, String stem, int count, float gain) {
        add(surface, Gait.CRAWL, stem, count, gain);
    }

    private static void jump(Surface surface, String stem, int count) {
        add(surface, Gait.JUMP, stem, count, surface == WHOLE_GLASS ? .8f : .6f);
    }

    private static void brisk(Surface surface, String stem, int count) {
        // Keep up to six variations per speed like the active walking groups.
        add(StepMixer.briskKey(surface), "sounds", stem, Math.min(count, 6), surface == SNOW ? .6f : .68f);
    }

    private static void drop(Surface surface, String stem, int count) {
        add(surface, Gait.PRONE_DROP, stem, count, 1);
    }

    private static void soft(Surface surface, String stem) {
        String name = "vault_land_" + stem + (surface == PLASTIC ? "_" : "_20_");
        add(StepMixer.softKey(surface), "sounds", name, 3, 1);
    }

    private static void add(Surface surface, Gait gait, String stem, int count, float gain) {
        String folder = gait == Gait.CRAWL && surface == CONCRETE ? "pronesoundbank" : "sounds";
        add(StepMixer.key(surface, gait), folder, stem, count, gain);
    }

    private static void add(String key, String folder, String stem, int count, float gain) {
        range(key, folder, stem, 1, count, gain);
    }

    private static void range(String key, String folder, String stem, int first, int last, float gain) {
        for (int i = first; i <= last; i++) {
            String number = stem.endsWith("_") && i < 10 ? "0" + i : Integer.toString(i);
            String name = "footsteps/audio/" + folder + "/" + stem + number + ".wav";
            SOURCES.computeIfAbsent(name, k -> new TreeMap<>()).put(key, gain);
        }
    }

    // Only the unchanged historical manifest assigns the brisk set to concrete sprint.
    // Hand-authored packs and explicit replacements always keep their bindings.
    static boolean historicalTable(String digest) {
        return digest.equals("f3aa28820a56e19251be97eef5c40f803f35633fef5a342d7979f3bb9ffbe15a");
    }

    record Selection(String name, String hash, String active, Map<String, Float> gains) {}

    static Collection<Selection> select(String index, Consumer<String> warn) {
        // Sort by the original clip name. Reordering rows or renaming a content hash must not change selection.
        var selected = new TreeMap<String, Selection>();
        for (var it = index.lines().iterator(); it.hasNext();) {
            String line = it.next();
            if (!line.startsWith("footsteps/audio/")) continue;
            String[] fields = line.split("\t", 3);
            var keys = SOURCES.get(fields[0]);
            if (keys == null) continue;
            // Some approved recordings are already in the active bank for another action.
            String sample = "samples/" + fields[0].substring(fields[0].lastIndexOf('/') + 1);
            boolean active = fields.length == 3 && fields[1].equals("active/" + sample);
            if (fields.length != 3 || !HASH.matcher(fields[2]).matches()
                    || !active && !fields[1].equals("reserve/" + fields[2] + ".wav")) {
                warn.accept("动作录音索引无效 " + fields[0]);
                continue;
            }
            if (selected.putIfAbsent(fields[0],
                    new Selection(fields[0], fields[2], active ? sample : null, keys)) != null) {
                warn.accept("重复的动作录音 " + fields[0]);
            }
        }
        return selected.values();
    }

    private MovementRecordings() {}
}
