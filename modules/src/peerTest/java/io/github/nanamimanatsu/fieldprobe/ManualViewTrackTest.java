package io.github.nanamimanatsu.fieldprobe;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ManualViewTrackTest {
    private static final long MS = 1_000_000;
    private final ManualViewTrack track = new ManualViewTrack();

    @Test void everyPacketMattersEvenWhenTwoArriveBetweenClientTicks() {
        track.accept(0, 0, Vec3.ZERO);
        track.accept(50, 51 * MS, new Vec3(.2, 0, 0));
        track.accept(100, 99 * MS, new Vec3(.2, 0, .2));
        var corner = track.sample(99 * MS);
        assertEquals(.196, corner.x, .002);
        assertEquals(0, corner.z);
        var side = track.sample(125 * MS);
        assertEquals(.2, side.x, 1e-9);
        assertEquals(.1, side.z, .002);
    }

    @Test void renderAt120HzAcrossAlternatingEmptyAndDoubleTicks() {
        // +/- 3ms straddles the client tick. Previously it showed 0 or .4 per tick instead of .2.
        track.accept(0, 0, Vec3.ZERO);
        int next = 1;
        double last = 0;
        for (int frame = 1; frame <= 120; frame++) {
            long now = 50 * MS + frame * 1_000_000_000L / 120;
            long receipt = (50L * next + (next % 2 == 1 ? 3 : -3)) * MS;
            if (now >= receipt) {
                track.accept(50L * next, receipt, new Vec3(.2 * next, 0, 0));
                next++;
            }
            double position = track.sample(now).x;
            assertEquals(4.0 / 120, position - last, .003);
            last = position;
        }
    }

    @Test void stopAndReversalNeverExtrapolateOrSpringBack() {
        double[] confirmed = {0, .095, .285, .485, .59, .60, .60, .60, .505, .315, .115, .115};
        double previous = 0;
        for (int i = 0; i < confirmed.length; i++) {
            long received = (50L * i + (i % 2 == 0 ? 1 : 6)) * MS;
            track.accept(i * 50L, received, new Vec3(confirmed[i], 0, 0));
            for (int j = 0; j < 45; j += 5) {
                var position = track.sample(received + j * MS).x;
                assertTrue(position <= .60);
                if (i < 8) assertTrue(position >= previous);
                else assertTrue(position <= previous);
                previous = position;
            }
        }
        assertEquals(.115, track.sample(3_000 * MS).x, 1e-8);
    }

    @Test void jumpFollowedByLossAndTeleportNeverBridgesAnUnknownSegment() {
        assertNull(track.sample(0));
        track.accept(0, 0, Vec3.ZERO);
        track.accept(50, 50 * MS, new Vec3(0, .32, 0));
        assertEquals(.16, track.sample(75 * MS).y, 1e-8);
        track.accept(50, 78 * MS, Vec3.ZERO);
        track.accept(0, 80 * MS, Vec3.ZERO);
        assertEquals(.32, track.sample(302 * MS).y, 1e-8);
        track.accept(100, 310 * MS, new Vec3(0, .5, 0));
        assertEquals(.5, track.sample(310 * MS).y);
        track.accept(200, 330 * MS, Vec3.ZERO);
        assertEquals(Vec3.ZERO, track.sample(330 * MS));
        var home = new Vec3(22, 80, 2);
        track.accept(250, 380 * MS, home);
        assertEquals(home, track.sample(380 * MS));
        track.clear();
        assertNull(track.sample(380 * MS));
    }
}
