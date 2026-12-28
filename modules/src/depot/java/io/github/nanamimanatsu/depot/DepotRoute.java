package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Box;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Zone;
import io.github.nanamimanatsu.mceft.motion.Carry;

import java.util.List;

import static io.github.nanamimanatsu.mceft.environment.MapLayout.Kind.*;

/** Coordinates follow modules/map-editor.md. The terrain is built only inside the disposable world. */
public enum DepotRoute {
    FLAT("平地", 0, 0),
    GRADE("标记土坡", 0, 0),
    RAW("未标记土坡", 0, 0),
    STAIRS("半格坡与矮墙", 0, 0),
    CRAWL("卧姿通道", 0, 0),
    AIR("越障", 0, 0),
    SIDE("侧向与滑步", 0, 0),
    EMPTY("空手", 0, 0),
    ITEM("手持木棍", 0, 0),
    PACK("背包", 0, 0),
    LIGHT_12("28 kg · 力量 12", 28, 12),
    LIGHT_13("28 kg · 力量 13", 28, 13),
    HEAVY_14("49 kg · 力量 14", 49, 14),
    HEAVY_15("49 kg · 力量 15", 49, 15),
    WEST("反向西门", 0, 0);

    public static final int Y = 64;
    final String label;
    final int targetKg;
    private final int strength;

    DepotRoute(String label, int kg, int strength) {
        this.label = label;
        this.targetKg = kg;
        this.strength = strength;
    }

    boolean pack() { return this == PACK || targetKg != 0; }
    boolean hall() { return this == EMPTY || this == ITEM || this == PACK; }
    boolean slope() { return this == GRADE || this == RAW || this == STAIRS; }
    double start() { return this == WEST ? 13.5 : .5; }
    int holdMs() { return this == WEST ? 4000 : 10000; }

    Carry carry(int grams) {
        // A separate calibration weight never changes the item or its charge.
        return new Carry(grams + (targetKg == 0 ? 0 : targetKg * 1000 - 930), strength, 10);
    }

    public static MapLayout layout() {
        var west = new Box(-1, Y, -1, 2, Y + 3, 2);
        var east = new Box(12, Y, -1, 15, Y + 3, 2);
        return new MapLayout(1, "minecraft:overworld", List.of(
                new Zone(SPAWN, "west", west, null, null, false, 0),
                new Zone(EXIT, "west", west, null, null, false, 4000),
                new Zone(SPAWN, "east", east, null, null, false, 0),
                new Zone(EXIT, "east", east, null, null, false, 10000),
                new Zone(OUTDOOR, "court", new Box(-5, Y, -8, 24, Y + 9, 10), null, null, false, 0),
                new Zone(INDOOR, "hall", new Box(3, Y, -2, 11, Y + 4, 2), null, null, false, 0),
                new Zone(DOOR, "front", new Box(3, Y, -1, 4, Y + 3, 1), "court", "hall", true, 0),
                new Zone(WINDOW, "light", new Box(7, Y + 1, -2, 9, Y + 3, -1), "hall", "court", false, 0),
                new Zone(OPENING, "side", new Box(10, Y, -1, 11, Y + 3, 1), "hall", "court", true, 0)));
    }
}
