package io.github.nanamimanatsu.mceft.audio.step;

import java.util.Locale;

/** Stable keys for surface markers and block tags. Unrecognised solid floors have their own voice. */
public enum Surface {
    CONCRETE, METAL, WOOD, SOIL, GRASS, ASPHALT, GLASS, GRAVEL, METAL_THIN, PUDDLE,
    SLATE, TILE, WOOD_THICK, SWAMP, GARBAGE, GARBAGE_METAL, PLASTIC, WHOLE_GLASS, WOOD_THIN, SNOW,
    GENERIC;

    private final String key = name().toLowerCase(Locale.ROOT);

    public String key() { return key; }

    public boolean softLanding() {
        return this != GARBAGE && this != WHOLE_GLASS && this != SNOW && this != GENERIC;
    }

    public static Surface parse(String key) {
        for (var item : values()) if (item.key.equals(key)) return item;
        throw new IllegalArgumentException("未知脚步地表 " + key);
    }
}
