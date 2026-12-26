package io.github.nanamimanatsu.mceft.audio;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene;
import io.github.nanamimanatsu.mceft.environment.RaidEnvironment;
import io.github.nanamimanatsu.mceft.environment.RaidEnvironment.Keyframe;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.github.nanamimanatsu.mceft.audio.ListeningRoute.RATE;
import static org.junit.jupiter.api.Assertions.*;

class WeatherRouteTest {
    private static final UUID RAID = new UUID(1, 73);
    private static final Keyframe CALM = new Keyframe(0, 0, 0, .13);
    private static final RaidEnvironment DAY = new RaidEnvironment(RAID, 12 * 3600, 0, List.of(CALM));

    private static final SoundBank CLIPS = SoundBank.of(Map.ofEntries(
            Map.entry("weather/day", new float[]{.2f}), Map.entry("weather/night", new float[]{-.2f}),
            Map.entry("weather/breeze", new float[]{.05f}), Map.entry("weather/wind", new float[]{.1f}),
            Map.entry("weather/gust", new float[]{.15f}), Map.entry("weather/light_rain", new float[]{.08f}),
            Map.entry("weather/rain", new float[]{.12f}), Map.entry("weather/downpour", new float[]{.16f}),
            Map.entry("weather/indoor_light_rain", new float[]{.02f}), Map.entry("weather/indoor_rain", new float[]{.04f}),
            Map.entry("weather/indoor_downpour", new float[]{.06f}), Map.entry("weather/light_snow", new float[]{-.05f}),
            Map.entry("weather/snow", new float[]{-.10f}), Map.entry("weather/heavy_snow", new float[]{-.15f})));

    private static short sample(SoundBank clips, double rain, double snow, boolean indoors, double exposure) {
        var timeline = new RaidEnvironment(RAID, 43200, 0, List.of(new Keyframe(0, rain, snow, 0)));
        var stream = new MapAmbience(timeline, RoomScene.demo(), clips);
        stream.update(0, indoors ? 1 : -1, 2, 0, exposure);
        for (int i = 0; i < 4; i++) stream.nextChunk();
        return stream.nextChunk()[0]; // Past the initial 80 ms fade, halfway up the room.
    }

    @Test void rainAndSnowUseOnlyTheirOwnIntensityAndLocationBands() {
        assertEquals(14, WeatherRoute.layerCount(CLIPS));
        var indoor = List.of("indoor_light_rain", "indoor_rain", "indoor_downpour");
        var snow = List.of("light_snow", "snow", "heavy_snow");
        double[] intensities = {.1, .4, .95};
        for (int i = 0; i < 3; i++) {
            var clips = SoundBank.of(Map.of("weather/" + indoor.get(i), new float[]{.5f},
                    "weather/" + snow.get(i), new float[]{-.5f}));
            assertEquals(2, WeatherRoute.layerCount(clips));
            for (int j = 0; j < 3; j++) {
                double level = intensities[j];
                double gain = i == j ? (.2 + i * .1) * .5 * Short.MAX_VALUE : 0;
                assertEquals(gain / 2, sample(clips, level, 0, true, 0), 1);
                assertEquals(0, sample(clips, level, 0, false, 0));
                assertEquals(-gain, sample(clips, 0, level, false, 0), 1);
                assertEquals(0, sample(clips, 0, level, true, 0));
                assertEquals(-gain / 2, sample(clips, 0, level, true, .5), 1);
            }
        }
    }

    @Test void mixedWeatherUsesSeparateBandsAndChangingTypeCrossfadesWithoutAJump() {
        var clips = SoundBank.of(Map.of("weather/light_rain", new float[]{.5f},
                "weather/heavy_snow", new float[]{-.5f}));
        assertEquals(-.05 * Short.MAX_VALUE, sample(clips, .1, .95, false, 0), 1);
        var timeline = new RaidEnvironment(RAID, 43200, 0, List.of(
                new Keyframe(0, .1, 0, 0), new Keyframe(.001, 0, .95, 0)));
        var samples = WeatherRoute.render(timeline, 0, 1_500, true, clips);
        assertEquals(.07 * Short.MAX_VALUE, samples[RATE / 10], 1);
        assertEquals(-.05 * Short.MAX_VALUE, samples[RATE / 2], 1);
        assertEquals(-.20 * Short.MAX_VALUE, samples[RATE], 1);
    }

    @Test void absentClipsProduceNoPreviewAndUnrelatedLayersAreNeverSubstituted() {
        assertEquals(0, WeatherRoute.render(false).length);
        assertEquals(0, WeatherRoute.render(DAY, 0, 100, true, SoundBank.empty()).length);
        var rainOnly = SoundBank.of(Map.of("weather/rain", new float[]{.25f}));
        for (double intensity : new double[]{0, .1, .4, .95}) {
            var timeline = new RaidEnvironment(RAID, 43200, 0, List.of(new Keyframe(0, intensity, 0, .13)));
            var samples = WeatherRoute.render(timeline, 0, 200, true, rainOnly);
            assertEquals(intensity == .4, samples[RATE / 10] > 0);
        }
    }

    @Test void originalSampleIndicesAndLoopSeamsFollowTheRaidClockAcrossLateJoin() {
        // Two isolated values at the midpoint of the 50 ms splice in a 200 ms buffer.
        float[] data = new float[RATE / 5];
        int period = data.length - RATE / 20;
        int middle = RATE / 40;
        data[middle] = .25f;
        data[period + middle] = .75f;
        var bank = SoundBank.of(Map.of("weather/day", data));
        var full = WeatherRoute.render(DAY, 0, 1000, true, bank);
        var late = WeatherRoute.render(DAY, 101, 500, true, bank);
        assertEquals(Math.round(.20f * .5f * Short.MAX_VALUE), full[period + middle]);
        assertEquals(full[period + middle], full[2 * period + middle]);
        int offset = 101 * RATE / 1000;
        assertTrue(Arrays.equals(full, offset + RATE / 10, offset + 4 * RATE / 10,
                late, RATE / 10, 4 * RATE / 10));
        assertEquals(.25f, data[middle]);
        assertEquals(.75f, data[period + middle]);
    }

    @Test void lateJoinUsesCurrentWeatherAndFollowsSubsequentChanges() {
        var forecast = new RaidEnvironment(RAID, 12 * 3600, 0, List.of(CALM,
                new Keyframe(5, 0, 0, .13), new Keyframe(5.25, 1, 0, .13),
                new Keyframe(5.75, 1, 0, .13), new Keyframe(6, 0, 0, .13)));
        var downpour = new RaidEnvironment(RAID, 12 * 3600, 0, List.of(new Keyframe(0, 1, 0, .13)));
        short[] joined = WeatherRoute.render(forecast, 5250, 2000, true, CLIPS);
        short[] wet = WeatherRoute.render(downpour, 0, 2000, true, CLIPS);
        short[] dry = WeatherRoute.render(forecast, 0, 2000, true, CLIPS);
        assertFalse(Arrays.equals(joined, dry));
        assertTrue(Arrays.equals(joined, 0, RATE / 2, wet, 0, RATE / 2));
        int tail = RATE * 18 / 10;
        assertTrue(Arrays.equals(joined, tail, joined.length, dry, tail, dry.length));
    }

    @Test void dayClockAdvancesFromRaidStartWhileTheWalkAlwaysStartsOutside() {
        var running = new RaidEnvironment(RAID, 0, 7, List.of(CALM));
        short[] night = WeatherRoute.render(running, 0, 1000, true, CLIPS);
        short[] day = WeatherRoute.render(running, 6_000_000, 1000, false, CLIPS);
        assertArrayEquals(WeatherRoute.render(DAY, 0, 1000, true, CLIPS), day);
        assertFalse(Arrays.equals(day, night));
    }

    @Test void roomVisitIsRelativeToTheWindowAndCannotChangeTheOfflineTake() {
        short[] local = WeatherRoute.render(false, CLIPS);
        short[] walk = WeatherRoute.render(DAY, 45_000, Long.MAX_VALUE, false, CLIPS);
        short[] outside = WeatherRoute.render(DAY, 45_000, 16_000, true, CLIPS);
        assertEquals(16 * RATE, walk.length);
        assertTrue(Arrays.equals(walk, 0, 4 * RATE, outside, 0, 4 * RATE));
        assertFalse(Arrays.equals(walk, 5 * RATE, 12 * RATE, outside, 5 * RATE, 12 * RATE));
        assertTrue(Arrays.equals(walk, 13 * RATE, walk.length, outside, 13 * RATE, outside.length));
        assertArrayEquals(local, WeatherRoute.render(false, CLIPS));
    }

    @Test void fullExposureMatchesTheOutdoorTakeEvenWhenOpenedPartwayThroughRainAndWindChanges() {
        var forecast = new RaidEnvironment(RAID, 43200, 0, List.of(CALM,
                new Keyframe(.413, 1, 0, .7), new Keyframe(.947, 0, 0, .3)));
        var reference = WeatherRoute.render(forecast, 0, 2000, true, CLIPS);
        var inside = new MapAmbience(forecast, RoomScene.demo(), CLIPS);
        var yard = new MapAmbience(forecast, RoomScene.demo(), CLIPS);
        for (int ms = 0; ms < 1600; ms += 20) {
            inside.update(ms, 1, 1, 0, ms < 160 ? 0 : 1);
            yard.update(ms, -1, 1, 0, .8);
            var actual = inside.nextChunk();
            var outside = yard.nextChunk();
            int first = ms * RATE / 1000;
            assertTrue(Arrays.equals(outside, 0, outside.length, reference, first, first + outside.length));
            if (ms < 160) assertFalse(Arrays.equals(outside, actual));
            if (ms >= 660) assertArrayEquals(outside, actual);
        }
    }

    @Test void deadlineCutsEvenAPartialBlockAndFadesTheFinalSample() {
        short[] last = WeatherRoute.render(DAY, 98_997, 1003, false, CLIPS);
        assertEquals(RATE * 1003 / 1000, last.length);
        assertEquals(0, last[0]);
        assertEquals(0, last[last.length - 1]);
        assertEquals(RATE / 1000, WeatherRoute.render(DAY, 99_999, 1, false, CLIPS).length);
        assertEquals(0, WeatherRoute.render(DAY, 100_000, 0, true, CLIPS).length);
        assertThrows(IllegalArgumentException.class, () -> WeatherRoute.render(DAY, -1, 1, true, CLIPS));
        assertThrows(IllegalArgumentException.class, () -> WeatherRoute.render(DAY, 0, -1, false, CLIPS));
    }
}
