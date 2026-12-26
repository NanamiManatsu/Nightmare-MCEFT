package io.github.nanamimanatsu.mceft.audio;

import io.github.nanamimanatsu.mceft.audio.room.OutdoorPaths;
import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Box;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Zone;
import io.github.nanamimanatsu.mceft.environment.RaidEnvironment;
import io.github.nanamimanatsu.mceft.environment.RouteLayout;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.github.nanamimanatsu.mceft.environment.MapLayout.Kind.*;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A fixed listener and steady storm isolate the path changes from movement and weather. */
class PortalListeningTest {
    private static final Box WEST = new Box(-4, 0, -1, -1, 3, 2);
    private static final Box EAST = new Box(9, 0, -1, 12, 3, 2);
    private static final MapLayout HOUSE = new MapLayout(1, "minecraft:overworld", List.of(
            new Zone(SPAWN, "west", WEST, null, null, false, 0),
            new Zone(SPAWN, "east", EAST, null, null, false, 0),
            new Zone(EXIT, "west", WEST, null, null, false, 4000),
            new Zone(EXIT, "east", EAST, null, null, false, 10000),
            new Zone(OUTDOOR, "court", new Box(-8, 0, -8, 21, 9, 10), null, null, false, 0),
            new Zone(INDOOR, "hall", new Box(0, 0, -2, 8, 4, 2), null, null, false, 0),
            new Zone(DOOR, "front", new Box(0, 0, -1, 1, 3, 1), "court", "hall", false, 0),
            new Zone(WINDOW, "light", new Box(4, 1, -3, 6, 3, -2), "hall", "court", false, 0)));

    @Test void fixedRainTracksDoorAndWindowThenReturnsToBaseline() {
        var paths = new OutdoorPaths(HOUSE);
        var weather = new RaidEnvironment(new UUID(0, 79), 43200, 0,
                List.of(new RaidEnvironment.Keyframe(0, .95, 0, .3)));
        var scene = RouteLayout.compile(HOUSE).scene();
        var clips = SoundBank.of(Map.of(
                "weather/downpour", new float[]{.5f}, "weather/indoor_downpour", new float[]{.25f}));
        var live = new MapAmbience(weather, scene, clips);
        var closed = new MapAmbience(weather, scene, clips);
        double baseline = paths.exposure("hall", 2.46, 1.62, .5, Map.of());
        int[] windows = {0, 0, 0, 50, 100, 0};
        long[] energy = new long[windows.length];
        for (int section = 0; section < windows.length; section++) {
            var state = Map.of("front", section == 1 ? 100 : 0, "light", windows[section]);
            double weight = paths.exposure("hall", 2.46, 1.62, .5, state);
            for (int ms = 0; ms < 2000; ms += 20) {
                int now = section * 2000 + ms;
                live.update(now, 2.46, 1.62, .5, weight);
                closed.update(now, 2.46, 1.62, .5, baseline);
                var output = live.nextChunk();
                var reference = closed.nextChunk();
                if (ms < 500) continue;
                if (weight == baseline) assertArrayEquals(reference, output);
                for (short sample : output) energy[section] += (long) sample * sample;
            }
        }
        assertTrue(energy[1] > energy[0] && energy[1] > energy[2]);
        assertTrue(energy[2] < energy[3] && energy[3] < energy[4] && energy[4] > energy[5]);
    }
}
