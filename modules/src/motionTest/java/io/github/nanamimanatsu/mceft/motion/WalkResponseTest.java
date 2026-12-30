package io.github.nanamimanatsu.mceft.motion;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class WalkResponseTest {
    private static final Carry LIGHT = new Carry(1081, 0, 10);
    private static final Carry HEAVY = new Carry(36500, 0, 10);

    private static MotionBody.Move step(MotionBody body, Carry load, int f, int r) {
        var input = new MotionInput(f, r, false, List.of());
        var move = body.advance(load, input, h -> true);
        body.finish(load, Math.hypot(move.forward(), move.right()), move.lean());
        return move;
    }

    private static double length(MotionBody.Move v) { return Math.hypot(v.forward(), v.right()); }

    @Test void everyLoadUsesTheRemainderAfterItsOwnReversalGate() {
        for (var c : List.of(LIGHT, new Carry(20000, 0, 10), HEAVY, new Carry(38000, 60, 10),
                new Carry(49000, 0, 10), new Carry(73000, 0, 10))) {
            var body = new MotionBody(c, 60);
            step(body, c, 1, 0);
            double wait = 35 + 90 * c.inertia();
            for (int ms = 50; ms <= wait; ms += 50)
                assertEquals(0, step(body, c, -1, 0).forward());
            double free = (50 - wait % 50) / 1000;
            double tau = .0025 + .1645 * c.inertia();
            double part = free - tau * (1 - Math.exp(-free / tau));
            assertEquals(-c.walkLimit() * 6.4 * part, step(body, c, -1, 0).forward(), 1e-9);
        }
    }

    @Test void stationaryStartCoastAndOrthogonalTurnHaveDifferentEnvelopes() {
        for (var c : List.of(LIGHT, HEAVY)) {
            var body = new MotionBody(c, 60);
            double first = step(body, c, 1, 0).forward();
            double full = c.walkLimit() * .32;
            assertTrue(first > 0 && first < full);
            if (c == LIGHT) assertTrue(first > .18);
            else assertTrue(first < .08);
            for (int i = 0; i < 30; i++) step(body, c, 1, 0);
            var bend = step(body, c, 0, 1);
            assertTrue(bend.right() > 0 && bend.forward() > 0);
            assertTrue(length(bend) <= full + 1e-9);
            step(body, c, 0, 1);
            step(body, c, 0, 1);
            var along = step(body, c, 0, 1);
            assertEquals(0, along.forward(), 1e-10);
            assertEquals(full, along.right(), 1e-9);
            double coast = 0, prior = full;
            for (int i = 0; i < 30; i++) {
                double side = step(body, c, 0, 0).right();
                assertTrue(side >= 0 && side <= prior);
                coast += side;
                prior = side;
            }
            assertEquals(0, prior);
            if (c == LIGHT) assertTrue(coast > 0 && coast < .026);
            else assertTrue(coast > .2);
        }
    }

    @Test void diagonalAndSideStartAreDistinctAndNeverBoostSpeed() {
        var body = new MotionBody(LIGHT, 60);
        double forward = length(step(body, LIGHT, 1, 0));
        double side = length(step(new MotionBody(LIGHT, 60), LIGHT, 0, 1));
        double diagonal = length(step(new MotionBody(LIGHT, 60), LIGHT, 1, 1));
        assertTrue(forward > diagonal && diagonal > side);
        for (int i = 0; i < 120; i++) {
            int f = i % 3 - 1, r = (i / 7) % 3 - 1;
            assertTrue(length(step(body, LIGHT, f, r)) <= .2 + 1e-10);
        }
    }

    @Test void withdrawOrInterruptAnOpposedInputWithoutAStaleReverse() {
        var c = new Carry(73000, 0, 10);
        var body = new MotionBody(c, 60);
        step(body, c, 1, 0);
        assertEquals(0, step(body, c, -1, 0).forward());
        assertTrue(step(body, c, 1, 0).forward() > 0);
        assertEquals(0, step(body, c, -1, 0).forward());
        assertTrue(step(body, c, 0, 1).right() > 0);
        assertEquals(0, step(body, c, 0, -1).right());
        assertEquals(0, length(body.advance(c, MotionInput.STOP, h -> true)));
        body.finish(c, 0, 0);
        for (int i = 0; i < 5; i++) assertEquals(0, length(step(body, c, 0, 0)));
        assertTrue(step(body, c, 0, -1).right() < 0);
    }
}
