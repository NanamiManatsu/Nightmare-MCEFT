package io.github.nanamimanatsu.mceft.motion;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.DoublePredicate;

import static io.github.nanamimanatsu.mceft.motion.MotionInput.Action.*;
import static io.github.nanamimanatsu.mceft.motion.Prone.*;
import static io.github.nanamimanatsu.mceft.motion.Prone.Denied.*;
import static org.junit.jupiter.api.Assertions.*;

class ProneTest {
    final Carry carry = new Carry(0, 0, 0);
    final MotionBody body = new MotionBody(carry, 60);
    final MotionInput enter = new MotionInput(0, 0, false, List.of(PRONE));
    final MotionInput walk = new MotionInput(1, 0, false, List.of());
    final MotionInput jump = new MotionInput(0, 0, false, List.of(JUMP));
    final DoublePredicate open = h -> true;

    @Test void entryChecksInteractionHealthGroundSlopeAndBothEnds() {
        for (int bits = 0; bits < 64; bits++) {
            var h = new Health((bits & 1) != 0, (bits & 2) != 0, (bits & 4) != 0, (bits & 8) != 0,
                    (bits & 16) != 0, (bits & 32) != 0);
            var a = new Access(h, true, 30, true);
            assertEquals((bits & 59) == 0, a.entry() == NONE);
            assertEquals((bits & 28) == 0, h.crawl());
        }
        assertEquals(SLOPE, new Access(Health.CLEAR, true, -30.01, true).entry());
        assertEquals(SLOPE, new Access(Health.CLEAR, true, Double.NaN, true).entry());
        assertEquals(SUPPORT, new Access(Health.CLEAR, false, 0, true).entry());
        var blocked = new Access(Health.CLEAR, true, 0, false);
        assertFalse(body.advance(carry, enter, open, blocked).prone());
        assertEquals(SPACE, body.finish(carry, 0, 0).denied());
        assertFalse(fits((x, z) -> x > -.59, 0, 0, -90));
        assertFalse(fits((x, z) -> x < .59, 0, 0, -90));
        assertTrue(fits((x, z) -> Math.abs(x) < .61, 0, 0, -90));
    }

    @Test void enterAndCrawlUseDifferentPermissionsAndNoAutomaticSprint() {
        var restriction = new Access(new Health(false,false,true,false,false,false), true, 0, true);
        assertTrue(body.advance(carry, enter, open, restriction).prone());
        assertEquals(0, body.advance(carry, walk, open, restriction).forward());
        assertEquals(CRAWL, body.finish(carry, 0, 0).denied());
        var alreadyLying = new Access(new Health(true,true,false,false,false,false), true, 0, false);
        var move = body.advance(carry, new MotionInput(1, 0, false, List.of(SPRINT)), open, alreadyLying);
        assertTrue(move.prone() && !move.sprint() && move.forward() > 0);
        assertEquals(0, body.advance(carry, MotionInput.STOP, open).forward());
        assertTrue(body.prone());
    }

    @Test void stepUpTriesOriginalHeightThenMinimumThenPreservesProne() {
        assertTrue(body.advance(carry, enter, open).prone());
        assertTrue(body.advance(carry, jump, h -> false).prone());
        var blocked = body.finish(carry, 0, 0);
        assertTrue(blocked.obstructed());
        assertEquals(RISE, blocked.denied());
        var low = body.advance(carry, jump, h -> h == 0);
        assertFalse(low.prone());
        assertEquals(0, low.height());
        assertFalse(low.sprint());
        assertEquals(0, low.forward());
        assertEquals(0, body.finish(carry, 0, 0).targetHeight());
    }

    @Test void restoredStanceIsSeparateFromTheStandCrouchMemory() {
        body.advance(carry, new MotionInput(0, 0, false, List.of(LOWER, LOWER)), open);
        double selected = body.advance(carry, MotionInput.IDLE, open).height();
        assertTrue(selected < 1 && selected > 0);
        body.advance(carry, enter, open);
        body.advance(carry, MotionInput.STOP, open);
        assertFalse(body.advance(carry, enter, open).prone());
        for (int i = 0; i < 7; i++) body.advance(carry, MotionInput.IDLE, open);
        assertEquals(selected, body.finish(carry, 0, 0).height(), 1e-6);
        body.advance(carry, enter, open);
        body.advance(carry, new MotionInput(0, 0, false, List.of(RAISE)), open);
        assertEquals(0, body.finish(carry, 0, 0).targetHeight());
    }

    @Test void movementCostAndRecoveryAreNotTheCrouchValues() {
        body.advance(carry, enter, open);
        assertEquals(60 + 4.5 * 1.45 * .05, body.finish(carry, 0, 0).stamina(), 1e-6);
        body.advance(carry, walk, open);
        assertEquals(60 + 4.5 * 1.45 * .05 - .05, body.finish(carry, .01, 0).stamina(), 1e-6);
    }

    @Test void sweptTurnStopsEvenWhenFinalOrientationFits() {
        Space corridor = (x, z) -> Math.abs(z) <= .2;
        assertTrue(fits(corridor, 0, 0, -90));
        assertTrue(fits(corridor, 0, 0, 90));
        double angle = turn(corridor, -90, 90);
        assertTrue(angle < -90 && angle > -110);
        assertTrue(fits(corridor, 0, 0, angle));
        assertEquals(181, turn((x,z) -> true, 179, -179));
        assertEquals(-90, turn(corridor, angle, -90), 1e-6);
    }

    @Test void cannotTunnelThroughAnIntermediateObstacle() {
        Space strip = (x, z) -> x < .76 || x > .91;
        double f = fraction(strip, 2, 0, -90);
        assertEquals(.15, 2*f, .0001);
        assertEquals(1, fraction(strip, 0, 0, -90));
        assertEquals(0, fraction(strip, Double.NaN, 0, -90));
        assertEquals(0, fraction(strip, 1000, 0, -90));
    }
}
