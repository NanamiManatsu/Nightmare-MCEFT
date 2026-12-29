package io.github.nanamimanatsu.mceft.motion;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GravityTest {
    @Test void dropAndJumpFollowTheSameParabolaIncludingTheApex() {
        for (double start : new double[]{0, 2.7, 4, -1.2}) {
            double v = Gravity.launch(start), y = 0;
            for (int tick = 1; tick <= 20; tick++) {
                y += Gravity.displacement(v);
                v = Gravity.next(v);
                double t = tick * .06;
                assertEquals(start * t - .5 * 9.81 * t * t, y, 1e-10);
                assertEquals(start - 9.81 * t, v / .06, 1e-10);
            }
        }
    }

    @Test void reduceAirTimeWithoutChangingJumpHeight() {
        for (double start : new double[]{2.7, 3.5, 4.0}) {
            double v = Gravity.launch(start), y = 0, peak = 0;
            int ticks = 0;
            do {
                y += Gravity.displacement(v);
                v = Gravity.next(v);
                peak = Math.max(peak, y);
                ticks++;
            } while (y > 0 && ticks < 30);
            assertEquals(start * start / (2 * 9.81), peak, .0045);
            assertEquals(start == 2.7 ? 10 : start == 3.5 ? 12 : 14, ticks);
        }
    }

    @Test void aOneBlockDropReachesSupportOnTheEighthTick() {
        double y = 1, v = 0;
        for (int i = 0; i < 8; i++) {
            assertTrue(y > 0);
            y += Gravity.displacement(v);
            v = Gravity.next(v);
        }
        assertTrue(y < 0);
    }
}
