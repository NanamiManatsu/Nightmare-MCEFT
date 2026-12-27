package io.github.nanamimanatsu.mceft.storage;

import java.util.Random;

/** Isolated server fixture. Only real-world mail and cooldown time are advanced, never the scene clock. */
public final class CampaignClock {
    private CampaignClock() {}
    public static final long START = 1_810_000_000L;

    public static void bind(AdmissionStore store, long seconds) {
        store.insurance().instrument(() -> seconds, new Random(132), ignored -> {});
        store.scavs().instrument(() -> seconds, ignored -> {});
    }
}
