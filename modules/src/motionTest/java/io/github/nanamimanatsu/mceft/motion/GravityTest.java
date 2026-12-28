package io.github.nanamimanatsu.mceft.motion;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GravityTest {
    @Test void dropAndJumpFollowTheSameParabolaIncludingTheApex() {
        for (double start : new double[]{0, 2.7, 4, -1.2}) {
            double v = start / 20, y = 0;
            for (int tick = 1; tick <= 20; tick++) {
                y += Gravity.displacement(v);
                v = Gravity.next(v);
                double t = tick / 20.;
                assertEquals(start * t - .5 * 9.81 * t * t, y, 1e-10);
                assertEquals(start - 9.81 * t, v * 20, 1e-10);
            }
        }
    }

    @Test void aOneBlockDropReachesSupportOnTheTenthTick() {
        double y = 1, v = 0;
        for (int i = 0; i < 10; i++) {
            assertTrue(y > 0);
            y += Gravity.displacement(v);
            v = Gravity.next(v);
        }
        assertTrue(y < 0);
    }
}
