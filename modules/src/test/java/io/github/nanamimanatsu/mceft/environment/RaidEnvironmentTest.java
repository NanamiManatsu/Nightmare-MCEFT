package io.github.nanamimanatsu.mceft.environment;

import io.github.nanamimanatsu.mceft.environment.RaidEnvironment.Keyframe;
import io.github.nanamimanatsu.mceft.environment.RaidEnvironment.State;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RaidEnvironmentTest {
    private static final UUID RAID = new UUID(1, 2);
    private static final Keyframe CLEAR = new Keyframe(0, 0, 0, .25);
    private static final Keyframe RAIN = new Keyframe(10, 1, 0, .75);
    private static final Keyframe SNOW = new Keyframe(40, 0, 1, 0);
    private static final List<Keyframe> WEATHER = List.of(CLEAR, RAIN, SNOW);

    @Test void unixAnchorUsesAcceleratedTimeOfDayAndTwelveHourAlternative() {
        var standard = RaidEnvironment.fromUnix(RAID, 86_400 + 3600, false, WEATHER);
        var past = RaidEnvironment.fromUnix(RAID, 86_400 + 3600, true, WEATHER);
        assertEquals(10 * 3600, standard.at(0).secondOfDay());
        assertEquals(22 * 3600, past.at(0).secondOfDay());
        assertEquals(10 * 3600 + 420, standard.at(60).secondOfDay());
        assertEquals(standard.at(60).rain(), past.at(60).rain());
        assertEquals(10_793, RaidEnvironment.fromUnix(RAID, -1, false, WEATHER).at(0).secondOfDay());
        assertEquals(RaidEnvironment.fromUnix(RAID, Math.floorMod(Long.MAX_VALUE, 86_400), false, WEATHER).at(0),
                RaidEnvironment.fromUnix(RAID, Long.MAX_VALUE, false, WEATHER).at(0));
    }

    @Test void dayWrapDoesNotResetOrAccelerateWeather() {
        var env = new RaidEnvironment(RAID, 86_393, 7, WEATHER);
        assertEquals(0, env.at(1).secondOfDay());
        assertEquals(new State(RAID, 5, 28, .5, 0, .5), env.at(5));
        assertEquals(new State(RAID, 10, 63, 1, 0, .75), env.at(10));
        assertEquals(new State(RAID, 17.5, 115.5, .75, .25, .5625), env.at(17.5));
        assertEquals(new State(RAID, 40, 273, 0, 1, 0), env.at(40));
        assertEquals(new State(RAID, 86_401, 0, 0, 1, 0), env.at(86_401));
    }

    @Test void frozenDayAndSingleFrameWorkIndependently() {
        var frozen = new RaidEnvironment(RAID, 123.5, 0, WEATHER);
        assertEquals(new State(RAID, 25, 123.5, .5, .5, .375), frozen.at(25));
        var constant = new RaidEnvironment(RAID, 30, .5, List.of(CLEAR));
        assertEquals(new State(RAID, 5, 32.5, 0, 0, .25), constant.at(5));
    }

    @Test void rejoiningAndLateListenersShareTheOriginalTimeline() {
        var frames = new ArrayList<>(WEATHER);
        var env = RaidEnvironment.fromUnix(RAID, 1234, true, frames);
        frames.clear();
        var late = RaidEnvironment.fromUnix(RAID, 1234, true, WEATHER);
        var t = env.at(12);
        env.at(500);
        assertEquals(t, env.at(12));
        assertEquals(t, late.at(12));
        var other = RaidEnvironment.fromUnix(new UUID(1, 3), 1234, true, WEATHER);
        assertNotEquals(t, other.at(12));
    }

    @Test void rejectsNonfiniteTimesBadIntensitiesAndAmbiguousBoundaries() {
        for (double bad : new double[] {-1, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> new Keyframe(bad, 0, 0, 0));
            assertThrows(IllegalArgumentException.class, () -> new RaidEnvironment(RAID, bad, 1, WEATHER));
            assertThrows(IllegalArgumentException.class, () -> new RaidEnvironment(RAID, 0, bad, WEATHER));
            assertThrows(IllegalArgumentException.class, () -> new RaidEnvironment(RAID, 0, 1, WEATHER).at(bad));
        }
        assertThrows(IllegalArgumentException.class, () -> new RaidEnvironment(RAID, 0, 7, WEATHER).at(Double.MAX_VALUE));
        assertThrows(IllegalArgumentException.class, () -> new RaidEnvironment(RAID, 86_400, 1, WEATHER));
        assertThrows(IllegalArgumentException.class, () -> new Keyframe(0, 1.1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new Keyframe(0, 0, Double.NaN, 0));
        assertThrows(IllegalArgumentException.class, () -> new Keyframe(0, 0, 0, -.1));
        assertThrows(NullPointerException.class, () -> new RaidEnvironment(null, 0, 1, WEATHER));
        assertThrows(IllegalArgumentException.class, () -> new RaidEnvironment(RAID, 0, 1, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new RaidEnvironment(RAID, 0, 1, List.of(RAIN)));
        assertThrows(IllegalArgumentException.class, () -> new RaidEnvironment(RAID, 0, 1, List.of(CLEAR, RAIN, RAIN)));
        assertThrows(IllegalArgumentException.class, () -> new RaidEnvironment(RAID, 0, 1, List.of(CLEAR, SNOW, RAIN)));
    }
}
