package io.github.nanamimanatsu.mceft.motion;

import org.junit.jupiter.api.Test;

import java.util.List;

import static io.github.nanamimanatsu.mceft.motion.Lateral.Phase.*;
import static io.github.nanamimanatsu.mceft.motion.Lateral.Reason.*;
import static io.github.nanamimanatsu.mceft.motion.MotionInput.Action.*;
import static io.github.nanamimanatsu.mceft.motion.MotionInput.IDLE;
import static io.github.nanamimanatsu.mceft.motion.MotionInput.STOP;
import static org.junit.jupiter.api.Assertions.*;

class LateralTest {
    private static final Carry CARRY = new Carry(0, 0, 0);
    private static final Lateral.Space OPEN = (d, p) -> NONE;
    private final Lateral side = new Lateral();
    private final MotionBody body = new MotionBody(CARRY, 70);

    private static MotionInput keys(int forward, MotionInput.Action... actions) {
        return new MotionInput(forward, 0, false, List.of(actions));
    }

    private Lateral.Move tick(MotionInput in) {
        var out = side.advance(in, body, true, 0, false, OPEN);
        body.advance(CARRY, out.owns() ? IDLE : in, h -> true);
        side.contact(out, out.side(), false, true);
        return out;
    }

    private void waitTicks(int n) { for (int i = 0; i < n; i++) tick(IDLE); }

    @Test void bothProfilesDeliverOneContinuousActionWithEitherOrderAndEitherRelease() {
        for (var profile : List.of(ControlProfile.defaults(), TrialProfiles.TEST))
            for (String primary : List.of("Q", "E"))
                for (String first : List.of("LeftAlt", primary))
                    for (String release : List.of("LeftAlt", primary)) {
                        var k = new MotionKeys(profile, e -> {});
                        k.press(first, 1);
                        k.press(first.equals(primary) ? "LeftAlt" : primary, 2);
                        assertEquals(List.of(primary.equals("Q") ? STEP_LEFT : STEP_RIGHT), k.sample(3).actions());
                        assertEquals(IDLE, k.sample(4));
                        k.release(release, 5);
                        assertEquals(List.of(primary.equals("Q") ? RETURN_LEFT : RETURN_RIGHT), k.sample(6).actions());
                        k.release(release.equals(primary) ? "LeftAlt" : primary, 7);
                        assertEquals(IDLE, k.sample(8));
                    }
    }

    @Test void stepsReturnToSamePointOnBothSides() {
        for (int sign : List.of(-1, 1)) {
            tick(keys(0, sign < 0 ? STEP_LEFT : STEP_RIGHT));
            waitTicks(5);
            assertEquals(sign * .30, side.state().offset(), 1e-9);
            assertEquals(0, side.state().roll());
            tick(keys(0, sign < 0 ? RETURN_LEFT : RETURN_RIGHT));
            waitTicks(3);
            assertFalse(side.active());
            assertEquals(0, side.state().offset());
        }
        assertEquals(2, side.state().steps());
    }

    @Test void movingFromFullStepUsesSevenServerIntervalsAndNoResidual() {
        tick(keys(0, STEP_RIGHT));
        waitTicks(5);
        double returned = 0;
        for (int i = 0; i < 7; i++) {
            var out = tick(keys(1));
            assertTrue(out.owns());
            returned += out.side();
        }
        assertEquals(-.30, returned, 1e-8);
        assertFalse(tick(keys(1)).owns());
    }

    @Test void oppositeRollWaitsForNeutralAndReleasesToTheOriginalPosition() {
        tick(keys(0, PRONE));
        tick(keys(0, LEFT));
        waitTicks(5);
        assertEquals(-1, body.lean());
        assertEquals(0, tick(keys(0, STEP_RIGHT)).side());
        assertEquals(CENTER, side.state().phase());
        for (int i = 0; i < 16; i++) {
            double leanBefore = body.lean();
            if (tick(IDLE).side() != 0) assertEquals(0, leanBefore);
        }
        assertEquals(ROLL, side.state().phase());
        assertEquals(.5, side.state().offset(), 1e-8);
        assertEquals(1, side.state().rolls());
        tick(keys(0, RETURN_RIGHT));
        waitTicks(7);
        assertEquals(FREE, side.state().phase());
        assertEquals(0, side.state().offset());
        assertEquals(0, body.lean());
    }

    @Test void cancellingTheOppositeRequestDuringCenterCannotQueueARoll() {
        tick(keys(0, PRONE));
        tick(keys(0, LEFT));
        waitTicks(5);
        assertEquals(-1, body.lean());
        assertEquals(0, tick(keys(0, STEP_RIGHT)).side());
        assertEquals(CENTER, side.state().phase());
        tick(keys(0, RETURN_RIGHT));
        waitTicks(15);
        assertEquals(0, side.state().rolls());
        assertEquals(0, body.lean());
        assertEquals(FREE, side.state().phase());
    }

    @Test void sameSideRollIsImmediateAndSpaceOnlyRequestsReturn() {
        tick(keys(0, PRONE));
        tick(keys(0, RIGHT));
        waitTicks(4);
        assertTrue(tick(keys(0, STEP_RIGHT)).side() > 0);
        assertEquals(ROLL, side.state().phase());
        waitTicks(7);
        assertEquals(1, side.state().roll(), 1e-9);
        var press = new MotionInput.Space(7, MotionInput.Phase.DOWN, 0);
        var release = new MotionInput.Space(7, MotionInput.Phase.UP, 70);
        assertTrue(tick(new MotionInput(0, 0, 0, false, List.of(), List.of(press, release))).owns());
        waitTicks(7);
        assertEquals(0, side.state().offset());
        assertTrue(body.prone());
        assertEquals(0, body.lean());
    }

    @Test void releaseOrFocusLossUnwindsAndDoesNotRepeat() {
        tick(keys(0, PRONE));
        tick(keys(0, STEP_LEFT));
        waitTicks(6);
        assertEquals(-.50, side.state().offset(), 1e-9);
        for (int i = 0; i < 8; i++) tick(STOP);
        assertFalse(side.active());
        assertEquals(INTERRUPTED, side.state().reason());
        waitTicks(6);
        assertEquals(1, side.state().rolls());
        assertEquals(0, side.state().offset());
    }

    @Test void unsupportedBusyAndMovingAttemptsDoNotStart() {
        var q = keys(0, STEP_LEFT);
        for (var denied : List.of(NO_ROOM, NO_SUPPORT)) {
            assertFalse(side.advance(q, body, true, 0, false, (d, p) -> denied).owns());
            assertEquals(denied, side.state().reason());
        }
        assertFalse(side.advance(q, body, false, 0, false, OPEN).owns());
        assertEquals(AIR, side.state().reason());
        assertFalse(side.advance(q, body, true, .2, false, OPEN).owns());
        assertEquals(MOVING, side.state().reason());
        assertFalse(side.advance(q, body, true, 0, true, OPEN).owns());
        assertEquals(BUSY, side.state().reason());
        tick(keys(0, PRONE));
        assertFalse(tick(keys(1, STEP_RIGHT)).owns());
        assertEquals(0, side.state().steps() + side.state().rolls());
    }

    @Test void partialCollisionReturnsOnlyActualTravelAndBlockedReturnDoesNotSnap() {
        var out = side.advance(keys(0, STEP_LEFT), body, true, 0, false, OPEN);
        side.contact(out, -.03, true, true);
        assertEquals(-.03, side.state().offset());
        assertEquals(RETURN, side.state().phase());
        var blocked = side.advance(IDLE, body, true, 0, false, (d, p) -> NO_ROOM);
        assertEquals(0, blocked.side());
        assertFalse(side.active());
        assertEquals(NO_ROOM, side.state().reason());
        assertFalse(tick(IDLE).owns());
    }

    @Test void crawlingResetsProneLean() {
        tick(keys(0, PRONE));
        tick(keys(0, RIGHT));
        waitTicks(5);
        assertEquals(1, body.lean());
        tick(keys(1));
        assertEquals(0, body.lean());
        waitTicks(5);
        assertEquals(0, body.lean());
    }

    private void sprint() {
        body.advance(CARRY, keys(1, SPRINT), h -> true);
        assertTrue(body.sprinting());
    }

    @Test void preparationAndNonDescendingActionsNeverSlide() {
        tick(keys(0, CROUCH));
        waitTicks(7);
        tick(keys(1, SPRINT));
        assertTrue(body.preparingSprint());
        assertFalse(side.advance(keys(1, LOWER), body, true, .08, false, OPEN).owns());
        for (var action : List.of(FASTER, SLOWER, RAISE, STEP_LEFT, LEFT))
            assertFalse(side.advance(keys(1, action), body, true, .28, false, OPEN).owns());
        assertEquals(0, side.state().slides());
    }

    @Test void slideCarriesIndependentMomentumThroughCrouchAndStops() {
        sprint();
        double sum = 0;
        for (int i = 0; i < 8; i++) {
            var move = side.advance(i == 0 ? keys(1, LOWER) : IDLE, body, true, .36, false, OPEN);
            body.advance(CARRY, IDLE, h -> false);
            sum += move.forward();
            assertTrue(move.owns());
            side.contact(move, 0, false, true);
        }
        assertEquals(1.62, sum, 1e-9);
        assertEquals(1, side.state().slides());
        assertEquals(0, body.height());
        assertFalse(body.sprinting());
        assertFalse(tick(IDLE).owns());
    }

    @Test void frontWallLedgeAndBagStopASlideOnlyOnce() {
        for (var cause : List.of(HIT, AIR, INTERRUPTED)) {
            var actor = new MotionBody(CARRY, 60);
            actor.advance(CARRY, keys(1, SPRINT), h -> true);
            var lane = new Lateral();
            var out = lane.advance(keys(1, CROUCH), actor, true, .36, false, OPEN);
            lane.contact(out, 0, cause == HIT, cause != AIR);
            if (cause == INTERRUPTED)
                assertEquals(0, lane.advance(STOP, actor, true, .2, false, OPEN).forward());
            assertFalse(lane.active());
            assertEquals(cause, lane.state().reason());
            assertEquals(1, lane.state().slides());
            assertFalse(lane.advance(IDLE, actor, true, 0, false, OPEN).owns());
        }
    }
}
