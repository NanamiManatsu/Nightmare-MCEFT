package io.github.nanamimanatsu.mceft.motion;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GravityTest {
    @Test void freeFallAndReferenceClockFollowTheOriginalParabola() {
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

    @Test void fullBlocksAreReachableWithoutExtendingTheOriginalAirtime() {
        for (double speed : new double[]{0, 1.9, 4, 7.2}) {
            var light = new Carry(1_081, 0, 10);
            var jump = new Jump.Flight(speed, light);
            double y = 0, peak = 0;
            int ticks = 0;
            do {
                y += jump.advance();
                peak = Math.max(peak, y);
                ticks++;
            } while (y > 0 && ticks < 30);
            assertEquals(speed == 0 ? 1.09109 : speed > 4 ? 1.179904 : 1.228889, peak, 1e-6);
            assertEquals(speed == 0 ? 10 : speed > 4 ? 12 : 14, ticks);
            double a = jump.advance(), b = jump.advance();
            assertEquals(Gravity.CHANGE, a - b, 1e-10, "normal acceleration below the launch point");
        }
    }

    @Test void heightRespondsToLoadAndStrengthWithoutReachingAFence() {
        var light = new Carry(26_000, 0, 0);
        var laden = new Carry(51_500, 0, 0);
        var strong = new Carry(26_000, 50, 10);
        for (int i = 0; i <= 100; i++) {
            double speed = i / 10.0;
            double base = Jump.height(speed, light);
            assertTrue(base >= 1.10 && base <= 1.230001);
            assertEquals(.83 * base, Jump.height(speed, laden), 1e-10);
            assertEquals(1.2 * base, Jump.height(speed, strong), 1e-10);
            assertTrue(Jump.height(speed, strong) < 1.5);
        }
    }

    @Test void tapEligibilityMatchesTheHighestActualStepAcrossLoadThresholds() {
        for (int strength : new int[]{0, 25, 50}) {
            for (int grams = 26_000; grams < 77_000; grams += 125) {
                var carry = new Carry(grams, strength, 0);
                for (double speed : new double[]{0, .3, 1.9, 5, 7.2}) {
                    var jump = new Jump.Flight(speed, carry);
                    double y = 0, peak = 0;
                    do {
                        y += jump.advance();
                        peak = Math.max(peak, y);
                    } while (y > 0);
                    assertEquals(peak > 1 + 1e-5, Jump.clearsBlock(speed, carry));
                }
            }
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
