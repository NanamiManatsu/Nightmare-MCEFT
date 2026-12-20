package io.github.nanamimanatsu.mceft.audio;

import java.util.Arrays;

/** Local-only feedback. Scene equipment sounds use the map's player bus instead. */
public final class InventoryAudio {
    public static final String GEAR = "gear/bag_open";

    public enum Cue {
        OPEN("ui/bag_open"), CONTAINER("ui/container_open"), CLOSE("ui/close"),
        DRAG("ui/drag"), PLACE("ui/place");

        public final String key;
        Cue(String key) { this.key = key; }
    }

    private final EffectMixer ui;
    private final short[] silence = new short[ListeningRoute.RATE / 50];
    private long sequence;

    public InventoryAudio(SoundBank bank) { ui = new EffectMixer(bank); }

    public static int available(SoundBank bank) {
        int count = 0;
        for (var cue : Cue.values()) if (bank.has(cue.key)) count++;
        return count;
    }

    public void play(Cue cue) { ui.offer(cue.key, sequence++, 1, true); }

    void mix(short[] pcm) { ui.mix(pcm, 1, 1); }

    /** Standalone stash uses the same UI mixer without generating a map or weather. */
    short[] nextChunk() {
        Arrays.fill(silence, (short) 0);
        mix(silence);
        return silence;
    }
}
