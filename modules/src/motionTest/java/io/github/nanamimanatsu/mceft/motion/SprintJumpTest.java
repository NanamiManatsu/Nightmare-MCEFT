package io.github.nanamimanatsu.mceft.motion;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.github.nanamimanatsu.mceft.motion.MotionInput.*;
import static io.github.nanamimanatsu.mceft.motion.Traversal.Health.NORMAL;
import static org.junit.jupiter.api.Assertions.*;

class SprintJumpTest {
    private static final Carry KIT = new Carry(1081, 0, 10);
    private static final MotionInput FORWARD = new MotionInput(1, 0, false, List.of());
    private static final MotionInput TOGGLE = new MotionInput(1, 0, false, List.of(Action.SPRINT));
    private static final MotionInput TAP = new MotionInput(1, 0, 0, false, List.of(),
            List.of(new Space(1, Phase.DOWN, 0), new Space(1, Phase.UP, 60)));

    private static MotionBody running(double stamina) {
        var b = new MotionBody(KIT, stamina);
        for (int i = 0; i < 6; i++) {
            var move = b.advance(KIT, i == 0 ? TOGGLE : FORWARD, h -> true);
            b.finish(KIT, move.forward(), 0);
        }
        assertTrue(b.sprinting());
        return b;
    }

    @Test void releaseCancelAndInterruptionCannotRearmTheSprintOnLanding() {
        for (var cancel : List.of(STOP, IDLE, TOGGLE, new MotionInput(-1, 0, false, List.of()),
                new MotionInput(1, 0, false, List.of(Action.CROUCH)))) {
            var b = running(80);
            var t = new Traversal();
            for (int i = 0; i < 7; i++) {
                var keys = switch (i) {
                    case 0 -> TAP;
                    case 2 -> cancel;
                    case 3 -> TOGGLE; // Cannot start from midair.
                    default -> FORWARD;
                };
                var s = t.advance(keys, b, KIT, NORMAL, i == 0 || i == 6, 7.2, Crossing.EMPTY);
                var move = b.advance(KIT, s.controls(), h -> true);
                assertEquals(i < 2, move.sprint(), cancel.toString());
                assertEquals(1, move.height());
                t.contact(i >= 5, false, false, NORMAL);
                b.finish(KIT, .3, 0, i < 6);
            }
            assertEquals(1, t.state().landings());
            assertFalse(b.sprinting());
        }
    }

    @Test void noSprintOnExhaustionOrOverloadAndNoDoubleJump() {
        for (boolean overload : new boolean[]{true, false}) {
            var b = running(80);
            var t = new Traversal();
            var next = new MotionInput(1, 0, 0, false, List.of(),
                    List.of(new Space(2, Phase.DOWN, 0), new Space(2, Phase.UP, 50)));
            for (int i = 0; i < 5; i++) {
                var kit = i == 1 && overload ? new Carry(78_000, 0, 10) : KIT;
                if (i == 1 && !overload) b.pay(kit, b.stamina());
                var keys = i == 0 ? TAP : i == 2 ? next : FORWARD;
                var step = t.advance(keys, b, kit, NORMAL, i == 0 || i == 4, 7.2, Crossing.EMPTY);
                assertEquals(i == 0, b.advance(kit, step.controls(), h -> true).sprint());
                t.contact(i >= 3, false, false, NORMAL);
                b.finish(kit, .2, 0, i < 4);
            }
            assertEquals(1, t.state().jumps());
            assertFalse(b.sprinting());
        }
    }

    @Test void aWalkingJumpCannotAcquireSprintOrReplayAnAirborneAction() {
        var b = new MotionBody(KIT, 90);
        var t = new Traversal();
        for (int i = 0; i < 4; i++) {
            var step = t.advance(i == 0 ? TAP : i == 1 ? TOGGLE : FORWARD, b, KIT, NORMAL,
                    i == 0 || i == 3, 4, Crossing.EMPTY);
            assertFalse(b.advance(KIT, step.controls(), h -> true).sprint());
            t.contact(i >= 2, false, false, NORMAL);
            b.finish(KIT, .2, 0, i < 3);
        }
    }

    @Test void airInputChangesMagnitudeAlongTheLaunchAxisOnly() {
        var air = new AirMomentum();
        for (int yaw : new int[]{0, 14, 16, 90, 166, 180}) {
            air.begin(new Vec3(0, -.12, .2));
            double target = yaw <= 14 ? 4.8 : yaw >= 166 ? 2.4 : 3.6;
            for (int n = 1; n <= 15; n++) {
                var step = air.step(FORWARD, yaw);
                assertEquals(0, step.x);
                assertEquals(0, step.y);
                assertEquals(target + (4 - target) * Math.pow(.75, n), step.z * 20, 1e-8);
            }
        }
        air.begin(new Vec3(.36, 0, 0));
        assertEquals(7.56, air.step(FORWARD, -90).x * 20, 1e-8);
        for (int i = 0; i < 12; i++) assertTrue(air.step(STOP, 0).x > 0);
        air.clip(true, false);
        assertEquals(Vec3.ZERO, air.step(FORWARD, -90));
        air.begin(Vec3.ZERO);
        assertEquals(Vec3.ZERO, air.step(FORWARD, 0));
        air.begin(new Vec3(0, 0, .05));
        assertEquals(1.25, air.step(FORWARD, 0).z * 20, 1e-8);
    }

    @Test void aWallOnlyRemovesTheNormalAndACornerStopsBothAxes() {
        for (boolean x : new boolean[]{true, false}) {
            var free = new AirMomentum();
            var slide = new AirMomentum();
            free.begin(new Vec3(.15, 0, -.2));
            slide.begin(new Vec3(.15, 0, -.2));
            for (int age = 0; age < 12; age++) {
                if (age == 2 || age == 3) slide.clip(x, !x);
                if (age == 8) slide.clip(!x, x);
                var expected = free.step(FORWARD, -143);
                var actual = slide.step(FORWARD, -143);
                assertEquals(age >= (x ? 2 : 8) ? 0 : expected.x, actual.x, 1e-8);
                assertEquals(age >= (x ? 8 : 2) ? 0 : expected.z, actual.z, 1e-8);
            }
        }
    }

    @Test void immediateRepeatCannotStackThePreviousAirBoost() {
        var b = running(80);
        var air = new AirMomentum();
        var last = new Vec3(0, -.05, .36);
        for (int i = 0; i < 5; i++) {
            air.begin(last);
            for (int j = 0; j < 15; j++) last = air.step(FORWARD, 0);
            assertTrue(last.z > .252);
            last = AirMomentum.afterLanding(last, b.groundSpeed(KIT));
            assertEquals(.252, last.z, 1e-9);
        }
        assertEquals(Vec3.ZERO, AirMomentum.afterLanding(Vec3.ZERO, b.groundSpeed(KIT)));
        var clipped = new Vec3(.021, 0, .045);
        assertEquals(clipped, AirMomentum.afterLanding(clipped, b.groundSpeed(KIT)));
    }

    @Test void oneToggleCarriesAcrossTakeoffFlightLandingAndSpeedLimit() {
        var b = running(80);
        var t = new Traversal();
        double before = b.stamina();
        double y = 0;
        int ticks = 0;
        do {
            var s = t.advance(ticks == 0 ? TAP : FORWARD, b, KIT, NORMAL, ticks == 0, 7.2, Crossing.EMPTY);
            assertEquals(Traversal.Phase.JUMP, s.phase());
            assertEquals(0, s.speedFactor());
            var move = b.advance(KIT, s.controls(), h -> true);
            y += s.up();
            t.contact(y <= 0, false, false, NORMAL);
            assertTrue(move.sprint(), "lost sprint at flight tick " + ticks);
            assertTrue(b.finish(KIT, .36, 0, true).sprint());
            assertTrue(++ticks < 30);
        } while (y > 0);
        assertEquals(1, t.state().jumps());
        assertEquals(1, t.state().landings());
        assertEquals(before - KIT.jumpCost(false), b.stamina(), 1e-8);
        for (int i = 0; i < 9; i++) {
            var s = t.advance(FORWARD, b, KIT, NORMAL, true, 7.2, Crossing.EMPTY);
            var move = b.advance(KIT, s.controls(), h -> true);
            double distance = move.forward() * s.speedFactor();
            assertEquals(i < 8 ? 5.04 : 7.2, distance * 20, 1e-8);
            assertTrue(b.finish(KIT, distance, 0).sprint());
        }
        assertEquals(before - KIT.jumpCost(false) - 9 * .2, b.stamina(), 1e-8);
    }
}
