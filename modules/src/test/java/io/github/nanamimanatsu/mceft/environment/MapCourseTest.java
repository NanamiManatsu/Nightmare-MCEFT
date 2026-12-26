package io.github.nanamimanatsu.mceft.environment;

import io.github.nanamimanatsu.mceft.environment.MapCourse.Gate;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Progress;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static io.github.nanamimanatsu.mceft.environment.MapCourse.Gate.*;
import static io.github.nanamimanatsu.mceft.environment.MapCourse.Phase.*;
import static org.junit.jupiter.api.Assertions.*;

class MapCourseTest {
    private static final UUID RAID = new UUID(75, 0);
    private static final UUID A = new UUID(75, 1), B = new UUID(75, 2);
    private final MapCourse course = new MapCourse(RAID, 30_000);

    private Progress visit(UUID player, Gate gate, long elapsedMs) {
        return course.visit(player, gate.centerX() + .5, 0, .5, elapsedMs);
    }

    @Test void gateVolumesAreHalfOpenOnAllThreeAxes() {
        assertEquals(-3, WEST.centerX());
        assertEquals(10, EAST.centerX());
        for (var gate : Gate.values()) {
            int min = gate.centerX() - 1, max = gate.centerX() + 2;
            var map = new MapCourse(RAID, 10_000);
            var seeking = new Progress(SEEK_SPAWN, null, 0);
            assertNull(seeking.exit());
            assertEquals(seeking, map.visit(A, Math.nextDown((double) min), 0, 0, 0));
            assertEquals(seeking, map.visit(A, max, 0, 0, 1));
            assertEquals(seeking, map.visit(A, min, Math.nextDown(-2.0), 0, 2));
            assertEquals(seeking, map.visit(A, min, 3, 0, 3));
            assertEquals(seeking, map.visit(A, min, 0, Math.nextDown(-1.0), 4));
            assertEquals(seeking, map.visit(A, min, 0, 2, 5));
            assertEquals(gate, map.visit(A, min, -2, -1, 6).spawn());
            assertEquals(gate, map.visit(B, Math.nextDown((double) max), Math.nextDown(3.0), Math.nextDown(2.0), 6).spawn());
        }
    }

    @Test void firstGateLocksTheExitAndLeavingCancelsTheHold() {
        assertEquals(SEEK_SPAWN, course.visit(A, 0, 1, 0, 0).phase());
        var assigned = visit(A, EAST, 1);
        assertEquals(WEST, assigned.exit());
        assertEquals(assigned, visit(A, EAST, 9000));
        assertEquals(new Progress(COUNTDOWN, EAST, 8000), visit(A, WEST, 9500));
        assertEquals(1, visit(A, WEST, 17_499).remainingMs());
        assertEquals(assigned, course.visit(A, -1, 0, 0, 17_500));
        assertEquals(8000, visit(A, WEST, 17_501).remainingMs());
        assertEquals(new Progress(EXTRACTED, EAST, 0), visit(A, WEST, 25_501));
    }

    @Test void sharedSpawnHasSeparateHoldsAndDisconnectOnlyResetsOne() {
        assertEquals(EAST, visit(A, WEST, 0).exit());
        assertEquals(EAST, visit(B, WEST, 0).exit());
        visit(A, EAST, 1000);
        visit(B, EAST, 1100);
        assertEquals(500, visit(A, EAST, 8500).remainingMs());
        course.disconnect(A);
        assertEquals(new Progress(COUNTDOWN, WEST, 8000), visit(A, EAST, 9100));
        var complete = visit(B, EAST, 9100);
        assertEquals(EXTRACTED, complete.phase());
        course.disconnect(B);
        assertEquals(complete, visit(B, WEST, 40_000));
        assertEquals(EXTRACTED, visit(A, EAST, 17_100).phase());
    }

    @Test void duplicateAndOlderSamplesCannotShortenOrCancelAHold() {
        visit(A, WEST, 0);
        visit(A, EAST, 1000);
        var partial = visit(A, EAST, 3000);
        assertEquals(6000, partial.remainingMs());
        assertEquals(partial, visit(A, WEST, 3000));
        assertEquals(partial, visit(A, WEST, 2500));
        assertEquals(1, visit(A, EAST, 8999).remainingMs());
        assertEquals(EXTRACTED, visit(A, EAST, 9000).phase());
    }

    @Test void exactDeadlineSucceedsEvenWithALateFinalSample() {
        for (long last : new long[]{30_000, 30_050, Long.MAX_VALUE}) {
            var map = new MapCourse(RAID, 30_000);
            map.visit(A, -3, 0, 0, 0);
            map.visit(A, 10, 0, 0, 22_000);
            assertEquals(EXTRACTED, map.visit(A, 10, 0, 0, last).phase());
            map.visit(B, -3, 0, 0, 0);
            map.visit(B, 10, 0, 0, 22_001);
            assertEquals(new Progress(EXPIRED, WEST, 0), map.visit(B, 10, 0, 0, last));
            assertEquals(EXPIRED, map.visit(B, 10, 0, 0, Long.MAX_VALUE).phase());
        }
    }

    @Test void noGroupOrOutsideAtDeadlineCannotExtract() {
        assertEquals(new Progress(EXPIRED, null, 0), visit(A, WEST, 30_000));
        visit(B, EAST, 0);
        visit(B, WEST, 20_000);
        assertEquals(EXPIRED, course.visit(B, 0, 0, 0, 30_000).phase());
    }

    @Test void anotherRoundHasIndependentStateForTheSamePlayer() {
        var other = new MapCourse(new UUID(75, 3), 30_000);
        assertEquals(RAID, course.raid());
        assertNotEquals(course.raid(), other.raid());
        visit(A, WEST, 0);
        visit(A, EAST, 500);
        assertEquals(WEST, other.visit(A, 10, 0, 0, 500).exit());
        other.disconnect(A);
        assertEquals(EXTRACTED, visit(A, EAST, 8500).phase());
        assertEquals(TRAVELLING, other.visit(A, 10, 0, 0, 8500).phase());
    }

    @Test void malformedSamplesDoNotChangeTheLastValidTimeOrPosition() {
        assertThrows(IllegalArgumentException.class, () -> new MapCourse(RAID, 0));
        assertThrows(NullPointerException.class, () -> new MapCourse(null, 1));
        assertThrows(IllegalArgumentException.class, () -> visit(A, WEST, -1));
        visit(A, WEST, 0);
        visit(A, EAST, 100);
        assertThrows(IllegalArgumentException.class, () -> course.visit(A, Double.NaN, 0, 0, 9200));
        assertThrows(IllegalArgumentException.class, () -> course.visit(A, 10, Double.POSITIVE_INFINITY, 0, 9200));
        assertThrows(IllegalArgumentException.class, () -> course.visit(A, 10, 0, Double.NEGATIVE_INFINITY, 9200));
        assertEquals(EXTRACTED, visit(A, EAST, 8100).phase());
    }
}
