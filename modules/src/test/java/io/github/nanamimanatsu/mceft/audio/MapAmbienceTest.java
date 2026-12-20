package io.github.nanamimanatsu.mceft.audio;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene;
import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import io.github.nanamimanatsu.mceft.environment.RaidEnvironment;
import io.github.nanamimanatsu.mceft.environment.RaidEnvironment.Keyframe;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static io.github.nanamimanatsu.mceft.audio.ListeningRoute.RATE;
import static org.junit.jupiter.api.Assertions.*;

class MapAmbienceTest {
    private static final UUID RAID = new UUID(1, 75);
    private static final RaidEnvironment RAIN = new RaidEnvironment(RAID, 43200, 0,
            List.of(new Keyframe(0, .95, 0, .3)));

    private static final SoundBank CLIPS = SoundBank.of(Map.of(
            "weather/downpour", new float[]{.5f}, "weather/indoor_downpour", new float[]{.25f}));

    private static MapAmbience rain() {
        return new MapAmbience(RAIN, RoomScene.demo(), CLIPS);
    }

    @Test void noBankOrMissingIndoorLayerStaysSilentUntilAnOutdoorRouteOpens() {
        var empty = new MapAmbience(RAIN);
        empty.update(0, -1, 1, 0);
        assertEquals(0, energy(empty.nextChunk()));
        var outdoorOnly = SoundBank.of(Map.of("weather/downpour", new float[]{.5f}));
        var stream = new MapAmbience(RAIN, RoomScene.demo(), outdoorOnly);
        stream.update(0, 1, 1, 0, 0);
        assertEquals(0, energy(stream.nextChunk()));
        stream.update(20, 1, 1, 0, .5);
        assertTrue(energy(stream.nextChunk()) > 0);
        stream.gains(0, 1);
        assertEquals(0, energy(stream.nextChunk()));
        stream.gains(1, 0);
        assertTrue(energy(stream.nextChunk()) > 0);
    }

    @Test void sameBankFeedsWeatherLoopsAndIndependentOneShotContacts() {
        var bank = SoundBank.of(Map.of(
                "weather/downpour", new float[]{.5f}, "steps/wood/walk", new float[]{.25f, -.5f}));
        var stream = new MapAmbience(RAIN, RoomScene.demo(), bank);
        stream.update(0, -1, 1, 0);
        stream.gains(0, .5f);
        assertEquals(0, energy(stream.nextChunk()));
        stream.step(Surface.WOOD, Gait.WALK, 1, 1, true);
        var hit = stream.nextChunk();
        assertEquals(4096, hit[0]);
        assertEquals(-8192, hit[1]);
        assertEquals(0, hit[2]);
        assertEquals(0, energy(stream.nextChunk()));
        stream.gains(1, 0);
        stream.step(Surface.WOOD, Gait.WALK, 2, 1, true);
        var weather = stream.nextChunk();
        assertTrue(weather[1] > 0);
    }

    @Test void uiIsLocalAndIndependentOfWeatherPlayerGainAndWalls() {
        var bank = SoundBank.of(Map.of("ui/bag_open", new float[]{.25f}, "gear/bag_open", new float[]{.5f},
                "steps/wood/walk", new float[]{.125f}));
        assertEquals(1, InventoryAudio.available(bank));
        var own = new MapAmbience(RAIN, RoomScene.demo(), bank);
        var remote = new MapAmbience(RAIN, RoomScene.demo(), bank);
        own.update(0, 1, 1, 0, 0);
        remote.update(0, -1, 1, 0, 1);
        own.gains(0, 0);
        own.inventory().play(InventoryAudio.Cue.OPEN);
        own.openBag(1, 1, true);
        assertEquals(8192, own.nextChunk()[0]);
        assertEquals(0, energy(remote.nextChunk()));
        own.gains(0, .5f);
        own.openBag(2, 1, true);
        own.step(Surface.WOOD, Gait.WALK, 1, 1, true);
        own.inventory().play(InventoryAudio.Cue.OPEN);
        remote.openBag(1, .5, false);
        assertEquals(18432, own.nextChunk()[0]);
        var other = remote.nextChunk()[0];
        assertTrue(other > 0 && other < 8192);
        assertEquals(0, energy(own.nextChunk()));
        assertEquals(0, energy(remote.nextChunk()));
    }

    @Test void standaloneFeedbackHasNoLoopOrSubstitutionWhenAKeyIsMissing() {
        var bank = SoundBank.of(Map.of("ui/drag", new float[]{.125f}, "ui/place", new float[]{-.25f}));
        var ui = new InventoryAudio(bank);
        assertEquals(2, InventoryAudio.available(bank));
        ui.play(InventoryAudio.Cue.DRAG);
        assertEquals(4096, ui.nextChunk()[0]);
        ui.play(InventoryAudio.Cue.CLOSE);
        assertEquals(0, energy(ui.nextChunk()));
        ui.play(InventoryAudio.Cue.PLACE);
        assertEquals(-8192, ui.nextChunk()[0]);
        assertEquals(0, energy(ui.nextChunk()));
    }

    @Test void chunksMatchTheUninterruptedOutdoorTakeAcrossEveryBufferBoundary() {
        var stream = rain();
        var reference = WeatherRoute.render(RAIN, 0, 2000, true, CLIPS);
        // One second, including the full initial fade.
        for (int ms = 0; ms < 1000; ms += 20) {
            stream.update(ms, -1, 1.6, 0);
            var next = stream.nextChunk();
            int first = ms * RATE / 1000;
            assertEquals(RATE / 50, next.length);
            assertTrue(Arrays.equals(next, 0, next.length, reference, first, first + next.length), "ms " + ms);
        }
    }

    @Test void crossingRoomsChangesOnlyTheVisitorAndLeavingRestoresTheOutdoorMix() {
        var yard = rain();
        var walker = rain();
        long indoors = 0, outdoors = 0;
        for (int ms = 0; ms < 4000; ms += 20) {
            boolean visiting = ms >= 500 && ms < 2500;
            walker.update(ms, visiting ? 2 : -1, 1.6, 0);
            yard.update(ms, -1, 1.6, 0);
            var walk = walker.nextChunk();
            var outside = yard.nextChunk();
            if (ms < 500 || ms > 3520) assertArrayEquals(outside, walk);
            if (ms >= 1600 && ms < 2500) {
                indoors += energy(walk);
                outdoors += energy(outside);
            }
        }
        assertTrue(indoors > 0 && outdoors > indoors);
    }

    @Test void aCustomRoomAtWorldHeightUsesTheSameRelativeRainProfile() {
        var room = new RoomScene.Room("hall", true, List.of(new RoomScene.Box(38, 70, 60, 43, 74, 63)));
        var map = new MapAmbience(RAIN, new RoomScene(List.of(room), List.of()), CLIPS);
        var demo = rain();
        for (int ms = 0; ms < 1000; ms += 20) {
            map.update(ms, 39, 71, 61);
            demo.update(ms, 1, 1, 0);
            assertArrayEquals(demo.nextChunk(), map.nextChunk());
        }
    }

    @Test void upstairsHeightUsesItsOwnFloorAndTheSameRoomProfile() {
        var low = rain();
        var high = rain();
        var upperFloor = rain();
        long lowEnergy = 0, highEnergy = 0;
        for (int ms = 0; ms < 500; ms += 20) {
            low.update(ms, 1, 1, 0);
            high.update(ms, 1, 3, 0);
            upperFloor.update(ms, 1, 5, 0);
            var first = low.nextChunk();
            assertArrayEquals(first, upperFloor.nextChunk());
            lowEnergy += energy(first);
            highEnergy += energy(high.nextChunk());
        }
        assertTrue(highEnergy > lowEnergy && lowEnergy > 0);
    }

    @Test void reversingMidFadeMovesFromTheAudibleMixAndSettlesOnTheSameClosedRoute() {
        var closed = rain();
        var moving = rain();
        var outside = rain();
        var reference = rain();
        double error = 0;
        for (int ms = 0; ms < 1100; ms += 20) {
            double target = ms >= 200 && ms < 400 ? .8 : .02;
            // Hold the server clock still. Only rendered samples should advance the route fade.
            closed.update(1000, 1, 1, 0, .02);
            moving.update(1000, 1, 1, 0, target);
            outside.update(1000, -1, 1, 0);
            reference.update(1000, 1, 1, 0);
            var constant = closed.nextChunk();
            var actual = moving.nextChunk();
            var yard = outside.nextChunk();
            var room = reference.nextChunk();
            if (ms < 200 || ms >= 900) assertArrayEquals(constant, actual);
            if (ms == 380) assertFalse(Arrays.equals(constant, actual));
            for (int i = 0; i < actual.length; i++) {
                double t = ms + (i + 1) * 1000.0 / RATE;
                // At 400 ms the first ramp has covered 40% of the distance to the open target.
                double open = t < 400 ? Math.max(0, (t - 200) / 500) : .4 * Math.max(0, (900 - t) / 500);
                double weight = .02 + (.8 - .02) * open;
                double expected = room[i] * (1 - weight) + yard[i] * weight;
                error = Math.max(error, Math.abs(expected - actual[i]));
            }
        }
        assertTrue(error <= 1.01, "PCM rounding error " + error);
    }

    @Test void openRouteRetainsTheLocalHeightDifferenceAndDoesNotAffectOtherListeners() {
        var low = rain();
        var high = rain();
        var sealed = rain();
        var outside = rain();
        long lowEnergy = 0, highEnergy = 0, sealedEnergy = 0, outsideEnergy = 0;
        for (int ms = 0; ms < 1000; ms += 20) {
            low.update(ms, 1, 1, 0, .5);
            high.update(ms, 1, 3, 0, .5);
            sealed.update(ms, 1, 1, 0);
            outside.update(ms, -1, 1, 0);
            lowEnergy += energy(low.nextChunk());
            highEnergy += energy(high.nextChunk());
            sealedEnergy += energy(sealed.nextChunk());
            outsideEnergy += energy(outside.nextChunk());
        }
        assertTrue(0 < sealedEnergy && sealedEnergy < lowEnergy);
        assertTrue(lowEnergy < highEnergy && highEnergy < outsideEnergy);
    }

    @Test void invalidOrStaleExposureCannotReplaceTheCurrentEyePositionOrRoute() {
        var live = rain();
        var stable = rain();
        live.update(1000, 1, 1, 0, .7);
        stable.update(1000, 1, 1, 0, .7);
        live.update(999, -1, 1, 0, 0);
        for (double invalid : new double[]{Double.NaN, Double.POSITIVE_INFINITY, -.01, 1.01}) {
            assertThrows(IllegalArgumentException.class, () -> live.update(1001, -1, 1, 0, invalid));
        }
        assertArrayEquals(stable.nextChunk(), live.nextChunk());
    }

    @Test void firstUpdateUsesCurrentTimeAndLateOrInvalidPositionsCannotRewindIt() {
        var timeline = new RaidEnvironment(RAID, 43200, 0, List.of(
                new Keyframe(0, 0, 0, .3), new Keyframe(30, .95, 0, .3)));
        var live = new MapAmbience(timeline, RoomScene.demo(), CLIPS);
        assertEquals(0, energy(live.nextChunk()));
        live.update(30_000, -1, 1.6, 0);
        live.update(1000, 2, 1.6, 0);
        assertThrows(IllegalArgumentException.class, () -> live.update(30_001, Double.NaN, 1.6, 0));
        assertThrows(IllegalArgumentException.class, () -> live.update(-1, 0, 1.6, 0));
        var current = rain();
        current.update(30_000, -1, 1.6, 0);
        assertArrayEquals(current.nextChunk(), live.nextChunk());
    }

    private static long energy(short[] samples) {
        long sum = 0;
        for (short sample : samples) sum += (long) sample * sample;
        return sum;
    }
}
