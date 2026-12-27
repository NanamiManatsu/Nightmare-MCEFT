package io.github.nanamimanatsu.mceft.motion;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static io.github.nanamimanatsu.mceft.motion.HeadLook.*;

class HeadLookTest {
    @Test void holdingTheButtonDoesNotDecayOrReapplyVerticalCorrection() {
        var look = new HeadLook();
        look.turn(20, 60, false, 0);
        for (int i = 0; i < 120; i++) {
            look.advance(1.0 / 120, true);
            assertEquals(new Angles(20, 15), look.offset());
        }
        look.turn(90, 0, false, 0);
        assertEquals(new Angles(40, 0), look.offset());
        look.turn(-40, 0, false, 0);
        assertEquals(new Angles(0, 20), look.offset());
        look.turn(-90, -90, false, 0);
        assertEquals(new Angles(-40, -50), look.offset());
        look.reset();
        assertEquals(new Angles(0, 0), look.offset());
    }

    @Test void sprintOnlySuppressesPositivePitchInTheRestrictedRange() {
        var look = new HeadLook();
        look.turn(0, 20, true, 49.99);
        assertEquals(20, look.offset().pitch());
        look.turn(0, 20, true, 50);
        assertEquals(0, look.offset().pitch());
        look.turn(0, -30, true, 90);
        assertEquals(-30, look.offset().pitch());
    }

    @Test void localReturnAndBodyUseDifferentTimeResponses() {
        for (int hz : new int[]{20,60,120}) {
            var look = new HeadLook();
            look.turn(40, -50, false, 0);
            look.advance(1.0/hz, false);
            assertEquals(40 * (1 - 15.0/hz), look.offset().yaw(), 1e-9);
            for (int i = 0; i < hz; i++) look.advance(1.0/hz, false);
            assertEquals(new Angles(0, 0), look.offset());
            for (int sign : new int[]{-1,1}) {
                assertEquals(sign * 10 * 5.0/hz, follow(0, sign * 10, true, 1.0/hz), 1e-9);
                assertEquals(sign * 27.5 * 7.5/hz, follow(0, sign * 27.5, true, 1.0/hz), 1e-9);
                assertEquals(sign * 45 * 10.0/hz, follow(0, sign * 45, true, 1.0/hz), 1e-9);
            }
        }
    }

    @Test void stationaryCompensationAndWrapChooseShortArc() {
        assertEquals(15, follow(0, 60, false, .05));
        assertEquals(-15, follow(0, -60, false, .05));
        assertEquals(179.5, follow(179, -179, true, .05));
        assertEquals(-179.5, follow(-179, 179, true, .05));
        assertEquals(179, follow(179, -179, false, .05));
        assertEquals(2, shortest(720 - 358));
        assertThrows(IllegalArgumentException.class, () -> shortest(Double.NaN));
    }

    @Test void selectedSensitivityScalesOnlyTheMouseInput() {
        var p = TrialProfiles.TEST;
        var reading = mouse(p, true, 1, -1);
        assertEquals(p.sensitivity() / .7, reading.yaw(), 1e-9);
        assertEquals(-p.sensitivity() / .7, reading.pitch(), 1e-9);
        assertEquals(reading, mouse(p, false, 1, -1));
        assertThrows(IllegalArgumentException.class, () -> mouse(p, true, Double.POSITIVE_INFINITY, 0));
    }
}
