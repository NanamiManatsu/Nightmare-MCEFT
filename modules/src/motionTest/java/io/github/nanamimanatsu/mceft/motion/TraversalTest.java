package io.github.nanamimanatsu.mceft.motion;

import org.junit.jupiter.api.Test;

import java.util.List;

import static io.github.nanamimanatsu.mceft.motion.MotionInput.*;
import static io.github.nanamimanatsu.mceft.motion.Traversal.Health.NORMAL;
import static io.github.nanamimanatsu.mceft.motion.Traversal.Phase.*;
import static io.github.nanamimanatsu.mceft.motion.Traversal.Reject.*;
import static org.junit.jupiter.api.Assertions.*;

class TraversalTest {
    private static final Carry LIGHT = new Carry(930, 0, 0);
    private static final CrossingTest.Scene RAIL = new CrossingTest.Scene(1, .25);
    private static final Space PRESS = new Space(1, Phase.DOWN, 0);
    private static final MotionInput WALK = key();
    private final Traversal t = new Traversal();
    private final MotionBody b = new MotionBody(LIGHT, 70);

    private static Space release(long ms) { return new Space(1, Phase.UP, ms); }
    private static MotionInput key(Space... space) {
        return new MotionInput(1, 0, 0, false, List.of(), List.of(space));
    }

    private Traversal.Step step(MotionInput keys, boolean floor, double speed, Crossing.Space space) {
        return t.advance(keys, b, LIGHT, NORMAL, floor, speed, space);
    }

    @Test void tangentAndSteppedDelayBoundaries() {
        assertEquals(6, Jump.windup(0));
        assertEquals(6, Jump.windup(.2999));
        assertEquals(0, Jump.windup(.30));
        assertEquals(0, Jump.windup(1));
        assertEquals(2.7, Jump.velocity(0, LIGHT));
        assertEquals(3.35 + .718758 * 1.9 / 8, Jump.velocity(.95, LIGHT), 1e-8);
        assertEquals(4, Jump.velocity(1.9, LIGHT));
        assertEquals(4, Jump.velocity(4, LIGHT));
        assertEquals(3.75 - .44531873 * 2 / 8, Jump.velocity(5, LIGHT), 1e-8);
        assertEquals(3.5, Jump.velocity(7, LIGHT));
        assertEquals(4 * 1.2, Jump.velocity(2, new Carry(0, 51, 0)));
        assertEquals(4 * .83, Jump.velocity(2, new Carry(51_500, 0, 0)), 1e-8);
        assertThrows(IllegalArgumentException.class, () -> Jump.velocity(Double.NaN, LIGHT));
    }

    @Test void postureGateComparesContinuousPoseInsteadOfIcon() {
        assertFalse(Jump.mayLaunch(.498));
        assertFalse(Jump.mayLaunch(.600));
        assertTrue(Jump.mayLaunch(.664));
    }

    @Test void noForwardOrBusyHandsLeavesNoCommittedPath() {
        assertEquals(FREE, step(new MotionInput(0, 1, 0, false, List.of(), List.of(PRESS)),
                true, 2, RAIL).phase());
        var busy = new Traversal.Health(false, false, false, false, 0, 0);
        assertEquals(FREE, t.advance(WALK, b, LIGHT, busy, true, 2, RAIL).phase());
        assertEquals(FREE, t.advance(key(release(610)), b, LIGHT, busy, true, 2, RAIL).phase());
        assertEquals(0, t.state().vaults());
        assertEquals(80, t.state().hands());
        assertEquals(70, b.stamina());
    }

    @Test void heldActionSurvivesOnlyForItsOriginatingInput() {
        assertEquals(VAULT, step(key(PRESS), true, 2, RAIL).phase());
        for (int i = 0; i < 30; i++) {
            t.contact(i > 12, false, false, NORMAL);
            step(WALK, true, 2, RAIL);
        }
        assertEquals(FREE, step(key(release(500)), true, 2, RAIL).phase());
        assertEquals(1, t.state().vaults());
        assertEquals(0, t.state().prepared());
        assertEquals(0, t.state().jumps());
    }

    @Test void secondsAndBodyEnergyAreIndependentStrictGates() {
        for (int ms : new int[]{590, 600, 610}) for (double level : new double[]{14.99, 15, 15.01}) {
            for (boolean floor : List.of(false, true)) {
                var actor = new MotionBody(LIGHT, level);
                var air = new Traversal();
                var res = air.advance(key(PRESS, release(ms)), actor, LIGHT, NORMAL, floor, 2, Crossing.EMPTY);
                boolean success = ms <= 600 && level > 15 && floor;
                assertEquals(success ? JUMP : FREE, res.phase());
                assertEquals(level - (success ? 14 : 0), actor.stamina(), 1e-8);
                if (ms > 600) assertEquals(LONG_PRESS, air.state().reject());
            }
        }
    }

    @Test void payingForSkillsAndInjuriesDoesNotRelaxPermission() {
        for (int level : new int[]{0, 25, 50, 51}) {
            var carry = new Carry(0, 0, level);
            double base = level == 0 ? 14 : level == 25 ? 11.9 : 9.8;
            assertEquals(base, carry.jumpCost(false), 1e-8);
            assertEquals(2 * base, carry.jumpCost(true), 1e-8);
            var low = new MotionBody(carry, 15);
            assertEquals(FREE, new Traversal().advance(key(PRESS, release(5)), low,
                    carry, NORMAL, true, 2, Crossing.EMPTY).phase());
        }
        assertEquals(21, new Carry(51_500, 0, 0).jumpCost(false), 1e-8);
        for (var condition : List.of(new Traversal.Health(true, false, false, false, 0, 2),
                new Traversal.Health(false, true, false, false, 0, 2),
                new Traversal.Health(false, false, true, false, 0, 2))) {
            assertEquals(FREE, new Traversal().advance(key(PRESS, release(80)), b,
                    LIGHT, condition, true, 1, Crossing.EMPTY).phase());
        }
        assertEquals(70, b.stamina());
    }

    @Test void lowAndProneReleaseAdjustPostureWithoutLaunching() {
        var crouch = new MotionInput(0, 0, false, List.of(Action.CROUCH));
        b.advance(LIGHT, crouch, a -> true);
        for (int i = 0; i < 4; i++) b.advance(LIGHT, IDLE, a -> true);
        var out = step(key(PRESS, release(40)), true, 1, Crossing.EMPTY);
        assertEquals(FREE, out.phase());
        assertEquals(List.of(Action.JUMP), out.controls().actions());
        assertTrue(b.advance(LIGHT, out.controls(), a -> true).height() > .2);
        b.advance(LIGHT, new MotionInput(0, 0, false, List.of(Action.PRONE)), a -> true);
        var rise = new Traversal().advance(key(PRESS, release(600)), b, LIGHT, NORMAL, true, 1, RAIL);
        assertEquals(FREE, rise.phase());
        assertTrue(b.advance(LIGHT, rise.controls(), h -> false).prone());
        assertEquals(Prone.Denied.RISE, b.finish(LIGHT, 0, 0).denied());
    }

    @Test void releaseDoesNotMakeASecondDecisionIfTheObstacleAppearsLate() {
        assertEquals(FREE, step(key(PRESS), true, 2, Crossing.EMPTY).phase());
        assertEquals(JUMP, step(key(release(590)), true, 2, Crossing.EMPTY).phase());
        t.contact(false, false, false, NORMAL);
        t.contact(true, false, false, NORMAL);
        assertEquals(FREE, step(key(PRESS, release(590)), true, 2, RAIL).phase());
        assertEquals(1, t.state().jumps());
        assertEquals(0, t.state().vaults());
        assertEquals(56, b.stamina());
    }

    @Test void heldReleaseAndSameTickCrossingHaveOneWinner() {
        for (int ms : new int[]{590, 600, 610}) for (boolean startEarly : List.of(false, true)) {
            var air = new Traversal();
            var actor = new MotionBody(LIGHT, 60);
            if (startEarly) air.advance(key(PRESS), actor, LIGHT, NORMAL, true, 2, Crossing.EMPTY);
            var out = air.advance(key(PRESS, release(ms)), actor, LIGHT, NORMAL, true, 2, RAIL);
            assertEquals(VAULT, out.phase());
            assertEquals(75, air.state().hands());
            for (int i = 0; i < 30; i++) {
                air.contact(i > 12, false, false, NORMAL);
                air.advance(key(PRESS, release(ms)), actor, LIGHT, NORMAL, true, 2, RAIL);
            }
            assertEquals(0, air.state().jumps());
            assertEquals(1, air.state().vaults());
            assertEquals(0, air.state().landings());
        }
    }

    @Test void armsRecoverOnTheirOwnClockAndCapIndependentlyOfTheLegs() {
        assertEquals(80, t.state().handsCapacity());
        assertEquals(VAULT, step(key(PRESS), true, 2, RAIL).phase());
        double legs = b.stamina();
        assertEquals(75, t.state().hands());
        t.contact(false, false, false, NORMAL);
        for (int i = 1; i <= 64; i++) {
            step(STOP, true, 0, Crossing.EMPTY);
            t.contact(true, false, false, NORMAL);
            double restored = Math.max(0, i - 2) * 2.1 / 20;
            assertEquals(Math.min(75 + restored, 80), t.state().hands(), 1e-8);
            assertEquals(legs, b.stamina());
        }
        assertEquals(FREE, t.state().phase());
        assertEquals(t.state().handsCapacity(), t.state().hands());
    }

    @Test void aShortPressAtAFullBlockIsOneJumpAndNeverBillsTheHands() {
        var block = new CrossingTest.Scene(1, 1);
        for (int ticks = 0; ticks <= 4; ticks++) {
            var actor = new MotionBody(LIGHT, 70);
            var controller = new Traversal();
            for (int i = 0; i < ticks; i++) {
                var keys = i == 0 ? key(PRESS) : WALK;
                assertEquals(FREE, controller.advance(keys, actor, LIGHT, NORMAL, true, 4, block).phase());
            }
            var keys = ticks == 0 ? key(PRESS, release(0)) : key(release(50L * ticks));
            assertEquals(JUMP, controller.advance(keys, actor, LIGHT, NORMAL, true, 4, block).phase());
            assertEquals(56, actor.stamina());
            assertEquals(80, controller.state().hands());
            assertEquals(1, controller.state().jumps());
            assertEquals(0, controller.state().climbs());
        }
    }

    @Test void heldSpaceStillClimbsAndLosingFocusClearsThePendingTap() {
        var block = new CrossingTest.Scene(1, 1);
        for (int i = 0; i < 4; i++)
            assertEquals(FREE, step(i == 0 ? key(PRESS) : WALK, true, 0, block).phase());
        assertEquals(CLIMB, step(WALK, true, 0, block).phase());
        assertEquals(72, t.state().hands());
        assertEquals(70, b.stamina());
        assertEquals(0, t.state().jumps());
        assertEquals(1, t.state().climbs());
        var interrupted = new Traversal();
        for (var key : List.of(key(PRESS), STOP, key(release(100)), WALK, WALK, WALK, WALK))
            assertEquals(FREE, interrupted.advance(key, b, LIGHT, NORMAL, true, 4, block).phase());
        assertEquals(80, interrupted.state().hands());
        assertEquals(0, interrupted.state().prepared());
    }

    @Test void aLongWireTapOrAnUnjumpableLedgeStillUsesClimbRules() {
        var block = new CrossingTest.Scene(1, 1);
        assertEquals(CLIMB, step(key(PRESS, release(201)), true, 1, block).phase());
        var noJump = new Traversal.Health(false, false, true, false, 0, 2);
        assertEquals(CLIMB, new Traversal().advance(key(PRESS), b, LIGHT, noJump, true, 1, block).phase());
        var high = new CrossingTest.Scene(1.25, 1);
        assertEquals(CLIMB, new Traversal().advance(key(PRESS), b, LIGHT, NORMAL, true, 1, high).phase());
    }

    @Test void aLateObstacleCannotReopenTheTapWindowWithAShortReportedDuration() {
        for (int i = 0; i < 5; i++)
            assertEquals(FREE, step(i == 0 ? key(PRESS) : WALK, true, 2, Crossing.EMPTY).phase());
        var block = new CrossingTest.Scene(1, 1);
        assertEquals(CLIMB, step(key(release(100)), true, 2, block).phase());
        assertEquals(0, t.state().jumps());
    }

    @Test void beforeConfirmationTheSpaceIsCheckedEveryTick() {
        var platform = new CrossingTest.Scene(1, 1);
        // Hold through the tap window. An unavailable top must still be checked afterwards.
        for (int i = 0; i < 4; i++)
            assertEquals(FREE, step(i == 0 ? key(PRESS) : WALK, true, 2, platform).phase());
        platform.top = false;
        assertEquals(FREE, step(WALK, true, 2, platform).phase());
        assertEquals(80, t.state().hands());
        platform.top = true;
        assertEquals(CLIMB, step(WALK, true, 2, platform).phase());
        assertEquals(72, t.state().hands());
        assertEquals(CLIMB, step(STOP, false, 0, Crossing.EMPTY).phase());
        platform.top = false;
        assertEquals(FALL, step(STOP, false, 0, Crossing.EMPTY).phase());
        assertEquals(OBSTRUCTED, t.state().reject());
        assertEquals(1, t.state().interrupted());
        assertEquals(72, t.state().hands());
        t.contact(true, false, false, NORMAL);
        assertEquals(FREE, step(key(release(90)), true, 0, platform).phase());
    }

    @Test void obstructionAfterCommitKeepsLegChargeAndDoesNotTeleport() {
        var heavy = new Carry(65_500, 0, 0);
        var platform = new CrossingTest.Scene(1, 1);
        assertEquals(CLIMB, t.advance(key(PRESS), b, heavy, NORMAL, true, 1, platform).phase());
        assertEquals(60, b.stamina());
        platform.free = false;
        var fall = step(WALK, false, 0, Crossing.EMPTY);
        assertEquals(FALL, fall.phase());
        assertEquals(0, fall.forward());
        assertEquals(0, fall.up());
        assertEquals(60, b.stamina());
        t.contact(true, false, false, NORMAL);
        assertEquals(FREE, t.state().phase());
    }

    @Test void windupCancelsOnFocusLossWithoutCharging() {
        assertEquals(WINDUP, step(key(PRESS, release(60)), true, 0, Crossing.EMPTY).phase());
        assertEquals(FREE, step(STOP, true, 0, Crossing.EMPTY).phase());
        assertEquals(CANCELLED, t.state().reject());
        assertEquals(FREE, step(key(PRESS, release(60)), true, 0, Crossing.EMPTY).phase());
        assertEquals(70, b.stamina());
    }

    @Test void windupAtRestTakesSixTicksAndGravitySurvivesTheScreen() {
        var start = step(key(PRESS, release(500)), true, 0, Crossing.EMPTY);
        assertEquals(WINDUP, start.phase());
        for (int i = 0; i < 5; i++) assertEquals(WINDUP, step(IDLE, true, 0, Crossing.EMPTY).phase());
        var jump = step(IDLE, true, 0, Crossing.EMPTY);
        assertEquals(JUMP, jump.phase());
        assertTrue(jump.up() > 0);
        t.contact(false, true, false, NORMAL);
        assertTrue(step(STOP, false, 1, Crossing.EMPTY).up() < 0);
        t.contact(true, false, false, NORMAL);
        assertEquals(1, t.state().landings());
        for (int i = 0; i < 8; i++) {
            assertEquals(.7, step(i == 0 ? STOP : WALK, true, 2, Crossing.EMPTY).speedFactor());
            t.contact(true, false, false, NORMAL);
        }
        assertEquals(1, step(WALK, true, 2, Crossing.EMPTY).speedFactor());
        assertEquals(1, t.state().landings());
        assertEquals(56, b.stamina());
    }

    @Test void aCeilingAfterLiftCutsOnlyTheUpwardSpeedEvenWithTheInventoryOpen() {
        assertTrue(step(key(PRESS, release(80)), true, 2, Crossing.EMPTY).up() > 0);
        t.contact(false, false, false, NORMAL);
        assertTrue(step(IDLE, false, 2, Crossing.EMPTY).up() > 0);
        t.contact(false, true, false, NORMAL);
        assertEquals(JUMP, t.state().phase());
        assertEquals(Gravity.displacement(0), step(STOP, false, 2, Crossing.EMPTY).up(), 1e-10);
        t.contact(false, false, false, NORMAL);
        assertEquals(Gravity.displacement(Gravity.next(0)), step(STOP, false, 2, Crossing.EMPTY).up(), 1e-10);
        t.contact(true, false, false, NORMAL);
        assertEquals(FREE, t.state().phase());
        assertEquals(1, t.state().landings());
        assertEquals(1, t.state().jumps());
    }

    @Test void headContactWithoutSeparationIsNotALanding() {
        step(key(PRESS, release(10)), true, 1, Crossing.EMPTY);
        t.contact(true, true, false, NORMAL);
        assertEquals(FREE, t.state().phase());
        assertEquals(OBSTRUCTED, t.state().reject());
        assertEquals(0, t.state().landings());
    }

    @Test void damageIsPerLegAndOnlyAtTheFirstJumpLanding() {
        for (int legs = 1; legs <= 2; legs++) {
            var actor = new MotionBody(LIGHT, 60);
            var air = new Traversal();
            var health = new Traversal.Health(false, false, false, false, legs, 2);
            air.advance(key(PRESS, release(200)), actor, LIGHT, health, true, 2, Crossing.EMPTY);
            assertEquals(32, actor.stamina());
            air.contact(false, false, false, health);
            assertEquals(0, air.state().injuredDamage());
            air.contact(true, false, false, health);
            air.contact(true, false, false, health);
            assertEquals(3 * legs, air.state().injuredDamage());
            assertEquals(1, air.state().landings());
        }
    }

    @Test void interruptedOrLostReleasesNeverCreateDelayedAttempts() {
        var box = new MotionMailbox(0);
        box.offer(key(PRESS), 0, 0);
        box.offer(key(release(600)), 0, 0);
        assertEquals(List.of(PRESS, release(600)), box.take().keys().space());
        assertTrue(box.take().keys().space().isEmpty());
        box.offer(key(PRESS), 0, 0);
        step(box.take().keys(), true, 1, Crossing.EMPTY);
        for (int i = 0; i < 6; i++) step(box.take().keys(), true, 1, Crossing.EMPTY);
        assertEquals(FREE, step(key(release(200)), true, 1, RAIL).phase());
        box.offer(key(PRESS), 0, 0);
        box.offer(STOP, 0, 0);
        box.offer(key(release(30)), 0, 0);
        assertTrue(box.take().keys().blocked());
        assertEquals(FREE, step(box.take().keys(), true, 1, RAIL).phase());
        assertEquals(0, t.state().jumps());
    }
}
