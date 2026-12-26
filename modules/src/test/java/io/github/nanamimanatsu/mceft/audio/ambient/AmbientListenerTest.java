package io.github.nanamimanatsu.mceft.audio.ambient;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene;
import io.github.nanamimanatsu.mceft.environment.RaidEnvironment;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static io.github.nanamimanatsu.mceft.audio.ambient.WindLayer.Season.TEMPERATE;
import static org.junit.jupiter.api.Assertions.*;

class AmbientListenerTest {
    private static final UUID RAID = new UUID(3, 72);
    private static final PrecipitationLayer.Profile YARD = new PrecipitationLayer.Profile(0, 0, 1, 1);
    private static final PrecipitationLayer.Profile ROOM = new PrecipitationLayer.Profile(0, 4, .2, .8);
    private static final RaidEnvironment ENV = RaidEnvironment.fromUnix(RAID, 0, false,
            List.of(new RaidEnvironment.Keyframe(0, .72, 0, .3)));

    @Test void decimalHoursAndDifferentDawnAndDuskDurations() {
        var time = DaylightMix.DEFAULT;
        assertEquals(0f, time.dayFraction(0));
        assertEquals(0f, time.dayFraction(5 * 3600 + 9 * 60));
        assertEquals(.5f, time.dayFraction(5 * 3600 + 22 * 60 + 30));
        assertEquals(1f, time.dayFraction(5 * 3600 + 36 * 60));
        assertEquals(1f, time.dayFraction(21 * 3600 + 9 * 60));
        assertEquals(.5f, time.dayFraction(21 * 3600 + 48 * 60));
        assertEquals(0f, time.dayFraction(22 * 3600 + 27 * 60));
        assertEquals(0f, time.dayFraction(86399));
        assertThrows(IllegalArgumentException.class, () -> time.dayFraction(86400));
        assertThrows(IllegalArgumentException.class, () -> time.dayFraction(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new DaylightMix(0, 10, 9, 5));
        assertThrows(IllegalArgumentException.class, () -> new DaylightMix(0, 10, 12, 0));
    }

    @Test void sameWeatherDifferentHeightsAndNoEntryReplayWhenJoiningLate() {
        var map = RoomScene.demo();
        var a = new AmbientListener(RAID, DaylightMix.DEFAULT);
        var b = new AmbientListener(RAID, DaylightMix.DEFAULT);
        var first = map.open();
        var second = map.open();
        var weather = ENV.at(100);
        var out = a.update(weather, TEMPERATE, first.update(-1, 1, 0, 0), YARD, 1);
        var in = b.update(weather, TEMPERATE, second.update(1, 2, 0, 0), ROOM, 2);
        assertEquals(1f, out.downpour());
        assertEquals(.5f, in.downpour());
        assertEquals(out.night(), in.night());
        assertEquals(out.wind(), in.wind());
        assertEquals(.0001f, in.day());
        var entering = a.update(ENV.at(100.5), TEMPERATE, first.update(1, 2, 0, .5), ROOM, 2);
        assertEquals(1f, entering.indoors());
        assertEquals(.75f, entering.downpour());
        var joined = a.update(ENV.at(101), TEMPERATE, first.update(4, 2, 0, .5), ROOM, 2);
        assertEquals(in, joined);
    }

    @Test void invalidUpdatesAreRejectedBeforeChangingAnyLayer() {
        assertThrows(IllegalArgumentException.class, () -> new RaidEnvironment.State(RAID, 0, 86400, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new RaidEnvironment.State(RAID, 0, 0, Double.NaN, 0, 0));
        var listener = new AmbientListener(RAID, DaylightMix.DEFAULT);
        var room = RoomScene.demo().open().update(1, 1, 0, 0);
        var initial = listener.update(ENV.at(10), TEMPERATE, room, ROOM, 1);
        var storm = new RaidEnvironment.State(RAID, 11, 60, 0, 0, 1);
        assertThrows(IllegalArgumentException.class, () -> listener.update(storm, TEMPERATE, room, ROOM, Double.NaN));
        assertThrows(NullPointerException.class, () -> listener.update(storm, TEMPERATE, room, null, 1));
        assertEquals(initial, listener.update(ENV.at(10), TEMPERATE, room, ROOM, 1));
    }

    @Test void staleTimesAndWrongRaidsCannotAffectAnActiveListener() {
        var listener = new AmbientListener(RAID, DaylightMix.DEFAULT);
        var room = RoomScene.demo().open().update(1, 1, 0, 0);
        var initial = listener.update(ENV.at(15), TEMPERATE, room, ROOM, 1);
        var wrong = new RaidEnvironment.State(new UUID(3, 73), 16, 60, 0, 0, 0);
        assertThrows(IllegalArgumentException.class, () -> listener.update(wrong, TEMPERATE, room, ROOM, 1));
        assertThrows(IllegalArgumentException.class, () -> listener.update(ENV.at(5), TEMPERATE, room, ROOM, 1));
        assertEquals(initial, listener.update(ENV.at(15), TEMPERATE, room, ROOM, 1));
    }
}
