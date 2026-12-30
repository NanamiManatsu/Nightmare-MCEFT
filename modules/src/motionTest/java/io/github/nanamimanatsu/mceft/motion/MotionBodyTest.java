package io.github.nanamimanatsu.mceft.motion;

import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;

import static io.github.nanamimanatsu.mceft.motion.MotionInput.Action.*;
import static org.junit.jupiter.api.Assertions.*;

class MotionBodyTest {
    private Carry carry = new Carry(0, 0, 0);
    private MotionBody body = new MotionBody(carry, 60);
    @Test void reconnectKeepsCrouchAndMatchesOrdinaryStationaryRecovery() {
        var twin = new MotionBody(carry, 60);
        for (int i = 0; i < 12; i++) {
            var input = new MotionInput(1, 0, false, i == 0 ? List.of(CROUCH) : List.of());
            tick(input);
            var move = twin.advance(carry, input, h -> true);
            twin.finish(carry, Math.hypot(move.forward(), move.right()), move.lean());
        }
        assertEquals(0, body.height(), 1e-8);
        act(0, LEFT);
        var lean = twin.advance(carry, new MotionInput(0, 0, false, List.of(LEFT)), h -> true);
        twin.finish(carry, Math.hypot(lean.forward(), lean.right()), lean.lean());
        body.rest(carry, 28);
        for (int i = 0; i < 28; i++) {
            twin.advance(carry, MotionInput.STOP, h -> true);
            twin.finish(carry, 0, 0);
        }
        assertEquals(twin.stamina(), body.stamina(), 1e-8);
        assertEquals(0, body.lean());
        assertTrue(act(0).stopped());
        assertEquals(0, body.height(), 1e-8);
    }

    @Test void immediateRestDoesNotRefillSprintOrKeepItsInput() {
        for (int i = 0; i < 12; i++) {
            if (i == 0) act(1, SPRINT); else act(1);
        }
        assertTrue(body.sprinting());
        var before = body.stamina();
        body.rest(carry, 0);
        assertEquals(before, body.stamina());
        var idle = act(0);
        assertTrue(idle.stopped());
        assertFalse(idle.sprint());
        assertEquals(before, idle.stamina());
        assertThrows(IllegalArgumentException.class, () -> body.rest(carry, -1));
    }

    private double clearance = 1;
    private MotionBody.Move movement;

    private MotionBody.State tick(MotionInput keys) {
        movement = body.advance(carry, keys, h -> h <= clearance);
        return body.finish(carry, Math.hypot(movement.forward(), movement.right()), movement.lean());
    }

    private MotionBody.State act(int f, MotionInput.Action... edges) {
        return tick(new MotionInput(f, 0, false, List.of(edges)));
    }

    private MotionBody.State settle(MotionInput.Action action, int count) {
        tick(new MotionInput(0, 0, false, Collections.nCopies(count, action)));
        for (int i = 0; i < 7; i++) act(0);
        return act(0);
    }

    @Test void postureHasContinuousEndpointsAndSevenNearestIcons() {
        for (int i = 1; i <= 6; i++) assertEquals(6 - i, act(0, LOWER).icon());
        assertEquals(.004, act(0).height(), 1e-6);
        assertEquals(0, act(0, LOWER).height());
        for (int i = 1; i <= 6; i++) assertEquals(i, act(0, RAISE).icon());
        assertEquals(.996, act(0).height(), 1e-6);
        assertEquals(1, act(0, RAISE).height());
    }

    @Test void blockedStandAndSprintNeverResumeOnTheirOwn() {
        assertEquals(0, settle(CROUCH, 1).height());
        clearance = .3;
        assertTrue(act(0, CROUCH).obstructed());
        var denied = act(1, SPRINT);
        assertTrue(denied.obstructed());
        assertFalse(denied.sprint());
        clearance = 1;
        for (int i = 0; i < 20; i++) assertEquals(0, act(1).height());
        assertEquals(1, settle(CROUCH, 1).height());
    }

    @Test void manualHeightIsRememberedAndOnlyActualRiseCostsStamina() {
        settle(CROUCH, 1);
        assertEquals(.664, settle(RAISE, 4).height(), 1e-6);
        assertEquals(0, settle(CROUCH, 1).height());
        assertEquals(.664, settle(CROUCH, 1).height(), 1e-6);
        double before = act(0).stamina();
        clearance = .7;
        assertEquals(before, act(0, RAISE).stamina(), 1e-6);
        clearance = 1;
        assertEquals(before - 1.1, act(0, RAISE).stamina(), 1e-6);
    }

    @Test void slowWalkAndSprintHaveIndependentMemory() {
        assertEquals(.525, act(1, SLOWER, SLOWER).walkSpeed(), 1e-6);
        assertEquals(.1, act(1, WALK).walkSpeed());
        assertEquals(.525, act(1, WALK).walkSpeed(), 1e-6);
        act(1, LEFT);
        var sprinting = act(1, SPRINT, SLOWER, RIGHT);
        assertTrue(sprinting.sprint());
        assertEquals(0, sprinting.lean());
        assertEquals(.525, sprinting.walkSpeed(), 1e-6);
        assertEquals(.625, act(1, SPRINT).walkSpeed());
        assertFalse(act(1, SPRINT).sprint());
        for (int i = 0; i < 5; i++) act(1);
        assertTrue(act(1, SPRINT).sprint());
    }

    @Test void sprintGateIsStrictAndZeroEndsAnExistingRun() {
        for (double energy : new double[]{14.99, 15, 15.01}) {
            body = new MotionBody(carry, energy);
            assertEquals(energy > 15, act(1, SPRINT).sprint());
        }
        assertTrue(act(1).sprint());
        for (int i = 0; i < 73; i++) act(1);
        var tired = act(1);
        assertFalse(tired.sprint());
        assertEquals(0, tired.stamina());
        carry = new Carry(77000, 0, 0);
        body = new MotionBody(carry, 60);
        assertFalse(act(1, SPRINT).sprint());
    }

    @Test void interruptionClearsReversalAndSprintButAllowsFreshInput() {
        act(1, SPRINT);
        act(-1);
        assertEquals(0, movement.forward());
        var state = tick(MotionInput.STOP);
        assertTrue(state.stopped());
        assertFalse(state.sprint());
        assertEquals(0, act(0).lean());
        tick(new MotionInput(0, 1, false, List.of()));
        assertTrue(movement.right() > 0);
        assertEquals(0, movement.forward());
    }

    @Test void heavierReversalWaitsLongerAndReleasingCancelsIt() {
        carry = new Carry(73000, 0, 0);
        act(1);
        for (int i = 0; i < 2; i++) {
            act(-1);
            assertEquals(0, movement.forward());
        }
        // 125 ms leaves only 25 ms of travel in the third tick.
        act(-1);
        assertEquals(-.001108348207477, movement.forward(), 1e-10);
        act(-1);
        assertTrue(movement.forward() < -.001108348207477);
        act(1);
        act(0);
        assertEquals(0, movement.forward());
        act(1);
        tick(new MotionInput(0, 1, false, List.of()));
        assertTrue(movement.right() > 0);
    }

    @Test void skillChangesDoNotFillTheBarOrRepricePriorTime() {
        carry = new Carry(49000, 14, 10);
        for (int i = 0; i < 19; i++) act(1);
        var low = act(1);
        assertEquals(60 - carry.walkingCost(1), low.stamina(), 1e-6);
        carry = new Carry(49000, 15, 10);
        assertEquals(low.stamina(), act(1).stamina());
        for (int i = 0; i < 20; i++) act(1);
        assertTrue(act(1).stamina() > 60);
        carry = new Carry(0, 0, 51);
        body = new MotionBody(carry, 180);
        carry = new Carry(0, 0, 50);
        assertEquals(172.5, act(0).stamina());
    }

    @Test void unloadingRestoresTheChosenPaceEvenFromAZeroCap() {
        var normal = carry;
        assertEquals(.575, act(1, SLOWER).walkSpeed(), 1e-6);
        carry = new Carry(85000, 0, 0);
        assertEquals(0, act(0).walkSpeed());
        carry = normal;
        assertEquals(.575, act(1).walkSpeed(), 1e-6);
        assertTrue(movement.forward() > 0);
        act(1, WALK);
        carry = new Carry(55000, 0, 0);
        assertEquals(carry.walkLimit(), act(1, WALK).walkSpeed());
        carry = normal;
        assertEquals(.575, act(1).walkSpeed(), 1e-6);
        act(1, FASTER);
        carry = new Carry(0, 15, 0);
        assertEquals(carry.walkLimit(), act(1).walkSpeed());
    }

    private MotionBody.State fine(int dir, int ticks) {
        var input = new MotionInput(0, 0, dir, false, List.of());
        for (int i = 1; i < ticks; i++) tick(input);
        return tick(input);
    }

    @Test void fineLeanHoldsReversesAndTogglesAtAnyAngle() {
        assertEquals(-.02, fine(-1, 1).lean());
        assertEquals(-.02, act(0).lean());
        assertEquals(0, fine(1, 1).lean());
        assertEquals(.12, fine(1, 2).lean());
        assertEquals(0, act(0, RIGHT).lean());
        assertEquals(-1, fine(-1, 60).lean());
        assertEquals(1, fine(1, 100).lean());
        assertEquals(-1, act(0, LEFT).targetLean());
        assertEquals(0, tick(MotionInput.STOP).lean());
        fine(-1, 8);
        assertEquals(0, act(1, SPRINT).lean());
        assertEquals(0, tick(new MotionInput(1, 0, -1, false, List.of())).targetLean());
        assertEquals(0, act(0).lean());
    }

    @Test void heldFineLeanIsFasterButShortPressAndReversalRemainPrecise() {
        for (int grams : new int[]{0, 49_000}) {
            carry = new Carry(grams, 0, 0);
            tick(MotionInput.STOP);
            assertEquals(-.98, fine(-1, 17).lean());
            assertEquals(-1, fine(-1, 1).lean());
            assertEquals(-.98, fine(1, 1).lean());
            assertEquals(.94, fine(1, 32).lean());
            assertEquals(1, fine(1, 1).lean());
            assertEquals(1, act(0).lean());
            assertEquals(.98, fine(-1, 1).lean());
            assertEquals(0, tick(MotionInput.STOP).lean());
            assertEquals(-.02, fine(-1, 1).lean());
        }
    }

    @Test void obstructedFineLeanCannotAccumulateAnInvisibleFullTilt() {
        var request = new MotionInput(0, 0, 1, false, List.of());
        for (int i = 0; i < 70; i++) {
            body.advance(carry, request, h -> true);
            assertEquals(0, body.finish(carry, 0, 0).lean());
        }
        assertEquals(.2, act(0).targetLean());
        assertEquals(0, act(0, RIGHT).lean());
    }

    @Test void reverseFromTheActualWallInsteadOfWaitingForHiddenNotches() {
        for (int sign : new int[]{-1, 1}) {
            tick(MotionInput.STOP);
            var held = new MotionInput(0, 0, sign, false, List.of());
            for (int i = 0; i < 25; i++) {
                body.advance(carry, held, h -> true);
                body.finish(carry, 0, sign * .10);
            }
            assertEquals(sign * .1, body.lean(), 1e-8);
            assertEquals(sign * .08, fine(-sign, 1).lean(), 1e-8);
            assertEquals(-sign * .04, fine(-sign, 2).lean(), 1e-8);
        }
    }

    @Test void leanReversesAndIsClampedToTheActualWall() {
        act(0, LEFT);
        assertEquals(-.5, act(0).lean());
        act(0, RIGHT);
        assertEquals(0, act(0).lean());
        var proposed = body.advance(carry, MotionInput.IDLE, h -> true);
        assertTrue(proposed.lean() > 0);
        assertEquals(.1, body.finish(carry, 0, .1).lean());
        assertEquals(0, act(0, RIGHT).lean());
    }
}
