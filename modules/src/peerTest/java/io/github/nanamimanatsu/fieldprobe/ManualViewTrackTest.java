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

    @Test void steadyWalkAcrossDifferentRenderClocksAndReceiptPhases() {
        for (int fps : new int[]{35, 60, 90, 120, 144}) {
            for (int jitter : new int[]{3, 8}) {
                double error = 0;
                int frozen = 0, fast = 0, frames = 0;
                for (int phase = 0; phase < 50; phase++) {
                    track.clear();
                    int next = 0;
                    double previous = 0;
                    for (int frame = 0; frame < fps * 9; frame++) {
                        long now = Math.round(frame * 1_000_000_000.0 / fps);
                        while ((phase + 50L * next + (next % 2 == 0 ? jitter : -jitter)) * MS <= now) {
                            track.accept(50L * next, now, new Vec3(.2 * next, 0, 0));
                            next++;
                        }
                        var feet = track.sample(now);
                        if (feet == null) continue;
                        if (frame >= fps) {
                            double ratio = (feet.x - previous) * fps / 4;
                            if (ratio < .05) frozen++;
                            if (ratio > 1.8) fast++;
                            error += Math.abs(1 - ratio);
                            frames++;
                        }
                        previous = feet.x;
                    }
                }
                assertEquals(fps * 8 * 50, frames);
                assertEquals(0, frozen);
                assertEquals(0, fast);
                assertTrue(error / frames < .05, "mean relative step error at " + fps + " fps");
            }
        }
    }

    @Test void closelySpacedFramesAfterAStallDoNotFreezeThenLeap() {
        for (int i = 0; i < 10; i++)
            track.accept(50L * i, 500 * MS, new Vec3(.2 * i, 0, 0));
        // Frames from a walking interval, rounded to milliseconds relative to the burst.
        int[] received = {72, 107, 172, 207, 273, 308, 374, 409};
        for (int i = 0; i < received.length; i++)
            track.accept(500L + 50L * i, (500 + received[i]) * MS, new Vec3(.2 * (10 + i), 0, 0));
        double before = track.sample(959 * MS).x;
        double between = track.sample(966 * MS).x;
        track.accept(900, 974 * MS, new Vec3(3.6, 0, 0));
        double after = track.sample(974 * MS).x;
        assertEquals(.028, between - before, .009);
        assertEquals(.032, after - between, .009);
    }

    @Test void aBatchAfterAClientStallDoesNotLeaveAQueueOfOldFrames() {
        track.accept(0, 0, Vec3.ZERO);
        for (int i = 1; i <= 10; i++)
            track.accept(50L * i, 500 * MS, new Vec3(.2 * i, 0, 0));
        assertTrue(track.sample(500 * MS).x >= 1.799);
        assertEquals(2, track.sample(550 * MS).x, 1e-8);
        track.accept(550, 550 * MS, new Vec3(2.2, 0, 0));
        assertEquals(2.1, track.sample(575 * MS).x, 1e-8);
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
