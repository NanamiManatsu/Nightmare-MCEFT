package io.github.nanamimanatsu.mceft.audio;

import io.github.nanamimanatsu.mceft.audio.ListeningRoute.Mode;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Map;

import static io.github.nanamimanatsu.mceft.audio.ListeningRoute.RATE;
import static org.junit.jupiter.api.Assertions.*;

class ListeningRouteTest {
    private static final SoundBank CLIPS = SoundBank.of(Map.of(
            "weather/downpour", new float[]{.5f}, "weather/indoor_downpour", new float[]{.25f},
            "steps/concrete/walk", new float[]{.25f, -.125f}, "breath/low", new float[]{-.125f, .0625f}));

    @Test void noAutomaticPreviewOrSubstitutionWhenRequestedRecordingsAreMissing() {
        var unrelated = SoundBank.of(Map.of("steps/wood/walk", new float[]{.5f}));
        for (var mode : Mode.values()) {
            assertEquals(0, ListeningRoute.render(mode).length);
            assertEquals(0, ListeningRoute.render(mode, unrelated).length);
        }
        var weather = SoundBank.of(Map.of("weather/day", new float[]{.2f}));
        assertEquals(0, ListeningRoute.render(Mode.NORMAL, weather).length);
    }

    @Test void stepAndBreathUseTheirOwnSamplesOncePerContactWithoutInventingMissingLayers() {
        var steps = SoundBank.of(Map.of("steps/concrete/walk", new float[]{.25f, -.125f}));
        var breath = SoundBank.of(Map.of("breath/low", new float[]{-.125f, .0625f}));
        var stepsOnly = ListeningRoute.render(Mode.NORMAL, steps);
        var breathOnly = ListeningRoute.render(Mode.NORMAL, breath);
        int first = RATE / 4;
        assertEquals(8 * RATE, stepsOnly.length);
        assertEquals(8 * RATE, breathOnly.length);
        assertEquals(8192, stepsOnly[first]);
        assertEquals(-4096, stepsOnly[first + 1]);
        assertEquals(0, stepsOnly[first + 2]);
        assertEquals(8192, stepsOnly[first + RATE / 2]);
        assertEquals(0, stepsOnly[4 * RATE]);
        assertEquals(0, breathOnly[first]);
        assertEquals(0, breathOnly[4 * RATE - 1]);
        assertEquals(-4096, breathOnly[4 * RATE]);
        assertEquals(2048, breathOnly[4 * RATE + 1]);
        assertEquals(0, breathOnly[4 * RATE + 2]);
        assertEquals(-4096, breathOnly[11 * RATE / 2]);
        assertEquals(0, breathOnly[7 * RATE]);
        assertEquals(0, ListeningRoute.render(Mode.WEATHER, steps).length);
    }

    @Test void weatherComparisonOnlyDiffersDuringRoomVisitAndFade() {
        short[] walk = ListeningRoute.render(Mode.WEATHER, CLIPS);
        short[] outdoors = ListeningRoute.render(Mode.OUTDOOR, CLIPS);
        assertArrayEquals(walk, ListeningRoute.render(Mode.WEATHER, CLIPS));
        assertEquals(16 * RATE, walk.length);
        assertEquals(walk.length, outdoors.length);
        assertEquals(0, walk[0]);
        assertEquals(0, walk[walk.length - 1]);
        assertTrue(Arrays.equals(walk, 0, 4 * RATE, outdoors, 0, 4 * RATE));
        assertTrue(Arrays.equals(walk, 13 * RATE, walk.length, outdoors, 13 * RATE, outdoors.length));
        long cabin = 0, yard = 0;
        for (int i = 7 * RATE; i < 10 * RATE; i++) {
            cabin += (long) walk[i] * walk[i];
            yard += (long) outdoors[i] * outdoors[i];
        }
        assertTrue(cabin > 0 && cabin < yard);
    }

    @Test void breathingCanStartBeforeZeroWithoutWaitingForFatigue() {
        assertFalse(Breathing.audible(15, 15, false, true));
        assertFalse(Breathing.audible(15.01f, 100, false, true));
        assertTrue(Breathing.audible(14.99f, 100, false, true));
        assertFalse(Breathing.audible(0, 100, false, false));
        assertTrue(Breathing.audible(100, 14.99f, false, false));
        assertFalse(Breathing.audible(0, 0, true, true));
    }

    @Test void routeIsRepeatableBoundedAndReturnsToNormalAfterRemovingHeadphones() {
        short[] normal = ListeningRoute.render(Mode.NORMAL, CLIPS);
        assertArrayEquals(normal, ListeningRoute.render(Mode.NORMAL, CLIPS));
        short[] clear = ListeningRoute.render(Mode.CLEAR, CLIPS);
        short[] warm = ListeningRoute.render(Mode.WARM, CLIPS);
        short[] switching = ListeningRoute.render(Mode.SWITCH, CLIPS);
        for (short[] take : new short[][] { normal, clear, warm, switching }) {
            assertEquals(8 * RATE, take.length);
            assertEquals(0, take[0]);
            assertEquals(0, take[take.length - 1]);
            int peak = 0;
            for (short sample : take) peak = Math.max(peak, Math.abs((int) sample));
            assertTrue(peak > 1000 && peak < Short.MAX_VALUE, "peak " + peak);
        }
        assertTrue(Arrays.equals(normal, 0, 2 * RATE, switching, 0, 2 * RATE));
        assertFalse(Arrays.equals(clear, RATE, 4 * RATE, warm, RATE, 4 * RATE));
        assertFalse(Arrays.equals(normal, 3 * RATE, 6 * RATE, switching, 3 * RATE, 6 * RATE));
        assertTrue(Arrays.equals(normal, 7 * RATE, 8 * RATE, switching, 7 * RATE, 8 * RATE));
    }
}
