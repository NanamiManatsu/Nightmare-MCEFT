package io.github.nanamimanatsu.mceft.audio.step;

import io.github.nanamimanatsu.mceft.audio.step.StepCadence.Sample;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static io.github.nanamimanatsu.mceft.audio.step.Gait.*;
import static org.junit.jupiter.api.Assertions.*;

class StepCadenceTest {
    @Test void earlyGroundReportWaitsForSupportAtTheEndOfTheDrop() {
        var cadence = new StepCadence();
        double[] y = {210, 210.42, 211.16, 211.25, 210.8, 210.49, 210.1213, 210, 210};
        for (int i = 0; i < y.length; i++) {
            var point = new StepCadence.Sample(1, y[i], 1, 0, y[i] == 210, false, false, false);
            assertEquals(i == 7 ? Gait.LAND : null, cadence.advance(i * 50L, point));
        }
    }

    private final StepCadence cadence = new StepCadence();

    private Gait body(int tick, double x, boolean sprint, StepCadence.Posture posture, double pace) {
        return cadence.advance(tick * 50L, new Sample(x, 0, 0, 0, true, sprint, posture,
                StepCadence.Drive.HELD, 0, false, pace, posture == StepCadence.Posture.UPRIGHT ? 1 : 0));
    }

    @Test void committedProneTransitionsDoNotRepeatOrAddLandingOrStop() {
        var up = StepCadence.Posture.UPRIGHT;
        var low = StepCadence.Posture.PRONE;
        assertNull(body(0, 0, false, up, 0));
        assertEquals(GEAR_SHIFT, body(1, 0, false, low, 0));
        assertEquals(StepMix.POSTURE, cadence.mix());
        assertNull(body(2, 0, false, low, 0));
        assertEquals(GEAR_SHIFT, body(3, 0, false, up, 0));
        assertNull(body(4, .3, true, up, 1));
        assertEquals(PRONE_DROP, body(5, .3, false, low, 0));
        assertEquals(StepMix.POSTURE, cadence.mix());
        for (int n = 6; n < 16; n++) assertNull(body(n, .3, false, low, 0));
        assertNull(body(16, .3, false, StepCadence.Posture.EXCLUDED, 0));
        assertNull(body(17, .3, false, up, 0));
        assertNull(body(25, .3, false, low, 0));
        assertNull(body(26, 6, false, up, 0));
        assertNull(body(27, 6, false, up, 0));
    }

    @Test void theSameWalkContactChangesLayersWithPaceWithoutChangingStride() {
        for (int i = 0; i <= 14; i++) {
            var gait = body(i, i * .2, false, StepCadence.Posture.UPRIGHT, i <= 7 ? .1 : .625);
            if (i == 7 || i == 14) {
                assertEquals(WALK, gait);
                assertEquals(i == 7 ? new StepMix(50, 0, 10) : new StepMix(94, 6, 47), cadence.mix());
            } else assertNull(gait);
        }
    }

    @Test void speedRegionsAndMaterialExceptionsStayDistinct() {
        assertEquals(new StepMix(100, 0, 30), StepMix.stride(WALK, .4, 1));
        assertEquals(new StepMix(100, 0, 45), StepMix.stride(WALK, .6, 1));
        assertEquals(new StepMix(50, 50, 50), StepMix.stride(WALK, .805, 1));
        assertEquals(new StepMix(100, 0, 50), StepMix.stride(WALK, .805, 1).on(
                Surface.SWAMP, WALK));
        assertEquals(new StepMix(52, 0, 10), StepMix.stride(CROUCH, .1, 0));
        assertEquals(new StepMix(100, 0, 30), StepMix.stride(CRAWL, .5, 0));
        assertEquals(new StepMix(100, 0, 50), StepMix.stride(RUN, 1, 1));
        assertEquals(new StepMix(100, 0, 10), StepMix.stride(CROUCH, .1, 0).on(Surface.SWAMP, CROUCH));
        assertEquals(0, StepMix.turn(90, 1).gear());
        assertEquals(45, StepMix.turn(500, 1).on(Surface.WOOD, TURN).gear());
        assertEquals(60, StepMix.turn(500, 1).on(Surface.SNOW, TURN).gear());
        assertEquals(100, StepMix.turn(500, 1).gear());
        assertTrue(StepMix.turn(180, 0).primary() < StepMix.turn(180, 1).primary());
    }

    private Gait crawl(int tick, double x, boolean ground) {
        return cadence.advance(50L * tick, new Sample(x, 0, 0, tick * 110f, ground, true,
                StepCadence.Posture.PRONE));
    }

    @Test void crawlDependsOnTravelAndNeverOnIdleTicksSprintOrTurning() {
        for (int i = 0; i <= 40; i++) {
            var gait = crawl(i, .05 * i, true);
            assertEquals(i == 20 || i == 40 ? CRAWL : null, gait);
        }
        for (int i = 41; i <= 65; i++) assertNull(crawl(i, 2, true));
    }

    @Test void postureChangesClearDistanceOnBothSidesAndDoNotInheritSprintStops() {
        for (int i = 0; i < 5; i++)
            assertNull(cadence.advance(i * 50L, new Sample(.3 * i, 0, 0, 0, true, true, false, false)));
        for (int i = 5; i <= 10; i++) assertNull(crawl(i, 1.2, true));
        assertNull(crawl(11, 2, true));
        assertNull(at(600, 2.1, 0, true));
        assertNull(at(650, 3.1, 0, true));
        assertEquals(WALK, at(700, 3.5, 0, true));
    }

    @Test void airborneTravelRollsAndExcludedSamplesBreakThePull() {
        assertNull(crawl(0, 0, true));
        assertNull(crawl(1, .9, true));
        assertNull(crawl(2, 1.2, false));
        assertNull(crawl(3, 1.6, true));
        assertNull(crawl(4, 2.3, true));
        assertNull(cadence.advance(250, new Sample(2.8, 0, 0, 0, true, false, StepCadence.Posture.EXCLUDED)));
        assertNull(crawl(6, 3.3, true));
        assertNull(crawl(7, 4, true));
        assertEquals(CRAWL, crawl(8, 4.4, true));
    }

    private Gait at(long ms, double x, double y, boolean ground) {
        return cadence.advance(ms, new Sample(x, y, 0, 0, ground, false, false, false));
    }

    @Test void durationAloneCannotGenerateStepsAndRepeatedTicksCannotAdvanceTravel() {
        for (int i = 0; i < 100; i++) assertNull(at(i * 50L, .0001 * i, 0, true));
        assertNull(at(5000, .6, 0, true));
        assertNull(at(5000, 1.5, 0, true));
        assertNull(at(5050, 1.1, 0, true));
        assertEquals(WALK, at(5100, 1.5, 0, true));
        for (int i = 0; i < 100; i++) assertNull(at(5150 + i * 50L, 1.5, 0, true));
    }

    @Test void onlyActualStridesUseTheRunningOrCrouchingProfile() {
        var hits = new ArrayList<Gait>();
        for (int i = 0; i <= 25; i++) {
            var gait = cadence.advance(i * 50L, new Sample(Math.min(12, i) * .28, 0, 0, 0, true, true, false, false));
            if (gait != null) hits.add(gait);
        }
        assertEquals(List.of(RUN, RUN, STOP), hits);
        for (int i = 1; i <= 10; i++) {
            var gait = cadence.advance(1250 + i * 50L, new Sample(3.36 + i * .1, 0, 0, 0, true, false, true, false));
            if (gait != null) hits.add(gait);
        }
        assertEquals(List.of(RUN, RUN, STOP, CROUCH), hits);
    }

    private List<Gait> afterSprint(double... distances) {
        for (int i = 0; i <= 10; i++) {
            cadence.advance(50L * i, new Sample(i * .28, 0, 0, 0, true, true, false, false));
        }
        double x = 2.8;
        var hits = new ArrayList<Gait>();
        for (int i = 0; i < distances.length; i++) {
            x += distances[i];
            var gait = at(550 + 50L * i, x, 0, true);
            if (gait != null) hits.add(gait);
        }
        return hits;
    }

    @Test void frictionAfterReleasingSprintProducesOneStopAndNoWalkingStep() {
        assertEquals(List.of(STOP), afterSprint(.15, .08, .045, .023, .013, 0, 0, 0, 0, 0, 0));
    }

    @Test void firstReleasedTickCanStillBeFasterThanTheRunningThreshold() {
        double x = 0;
        for (int i = 0; i < 15; i++) {
            x += Math.min(i * .095, .36);
            cadence.advance(50L * i, new Sample(x, 0, 0, 0, true, true, false, false));
        }
        var hits = new ArrayList<Gait>();
        long ms = 750;
        for (double dx : new double[]{.265, .17, .075, 0, 0, 0, 0, 0, 0}) {
            x += dx;
            var gait = at(ms, x, 0, true);
            if (gait != null) hits.add(gait);
            ms += 50;
        }
        assertEquals(List.of(STOP), hits);
    }

    @Test void heldInputCancelsARealBrakeEvenWhenVelocityKeepsFalling() {
        double x = 0;
        for (int i = 0; i <= 5; i++)
            cadence.advance(50L * i, new Sample(x = .33 * i, 0, 0, 0, true, true, false, false));
        assertNull(cadence.advance(300, new Sample(x += .30, 0, 0, 0, true, false,
                StepCadence.Posture.UPRIGHT, StepCadence.Drive.RELEASED)));
        assertNull(cadence.advance(350, new Sample(x += .20, 0, 0, 0, true, false,
                StepCadence.Posture.UPRIGHT, StepCadence.Drive.HELD)));
        for (int i = 8; i <= 18; i++) assertNull(at(50L * i, x, 0, true));
    }

    @Test void switchingToAWalkBeforeStoppingCancelsTheSprintStop() {
        assertEquals(List.of(WALK), afterSprint(.21, .21, .12, .06, .03, 0, 0, 0));
    }

    @Test void resumingSlowMovementDuringTheGlideCancelsTheSprintStop() {
        assertEquals(List.of(WALK), afterSprint(.15, .08, .13, .13, .07, 0, 0, 0));
    }

    @Test void jumpLandsOnceAndSmallLedgesDoNotTriggerImpacts() {
        assertNull(at(0, 0, 0, true));
        assertNull(at(50, .2, .6, false));
        assertNull(at(100, .4, 1.1, false));
        assertNull(at(150, 1, .4, false));
        assertEquals(LAND, at(200, 1.5, 0, true));
        assertNull(at(250, 1.5, 0, true));
        assertNull(at(300, 1.5, .29, false));
        assertNull(at(350, 1.5, 0, true));
    }

    @Test void ordinaryDropHasASeparateThirtyCentimetreThreshold() {
        assertNull(at(0, 0, 64.3, true));
        assertNull(at(50, 0, 64.1, false));
        assertEquals(LAND, at(100, 0, 64, true));
        assertNull(at(150, 0, 64, true));
    }

    @Test void passiveLandingUsesTheHeightCurveAndAnIndependentCooldown() {
        assertEquals(new StepMix(0, 60, 0), StepMix.landing(.35, false));
        assertEquals(new StepMix(60, 0, 0), StepMix.landing(.35, true));
        assertEquals(new StepMix(60, 0, 0), StepMix.landing(.35, false).on(Surface.SNOW, LAND));
        assertEquals(StepMix.SINGLE, StepMix.landing(1, false));
        assertEquals(StepMix.SINGLE, StepMix.landing(2, true));
        var fade = StepMix.landing(.7, false);
        assertTrue(fade.primary() > 0 && fade.secondary() > 0 && fade.primary() + fade.secondary() < 100);
        assertNull(at(0, 0, 64.35, true));
        assertNull(at(50, 0, 64.1, false));
        assertEquals(LAND, at(100, 0, 64, true));
        assertEquals(new StepMix(0, 60, 0), cadence.mix());
        assertNull(at(150, 0, 63.8, false));
        assertNull(at(200, 0, 63, true));
        assertNull(at(450, 0, 63, true));
        assertNull(at(550, 0, 62.8, false));
        assertEquals(LAND, at(600, 0, 62, true));
    }

    @Test void jumpingOntoAFullBlockDoesNotUseOnlyTheLastFewCentimetres() {
        assertNull(at(0, 0, 64, true));
        assertEquals(JUMP, cadence.advance(50, new Sample(0, 65.1, 0, 0, false, false,
                StepCadence.Posture.UPRIGHT, StepCadence.Drive.HELD, 0, true)));
        assertNull(at(100, 0, 65.05, false));
        assertEquals(LAND, at(150, 0, 65, true));
        assertEquals(StepMix.SINGLE, cadence.mix());
    }

    @Test void takeoffAfterAStrideAndLowJumpLandingAreDistinctContacts() {
        assertNull(at(0, 0, 0, true));
        assertNull(at(50, 1, 0, true));
        assertEquals(WALK, at(100, 1.4, 0, true));
        var air = new Sample(1.5, .08, 0, 0, false, true, StepCadence.Posture.UPRIGHT,
                StepCadence.Drive.HELD, 0, true);
        assertEquals(JUMP, cadence.advance(150, air));
        assertNull(cadence.advance(150, air));
        assertNull(cadence.advance(200, air));
        assertEquals(LAND, at(250, 1.6, 0, true));
        assertNull(at(300, 1.6, 0, true));
    }

    private Gait face(long ms, float body, float aim) {
        return cadence.advance(ms, new Sample(1, 64, 1, body, true, false, StepCadence.Posture.UPRIGHT,
                StepCadence.Drive.RELEASED, aim, false));
    }

    @Test void stationaryTurnUsesAimBeforeTheBodyFollowsAndDoesNotRepeatAtRest() {
        assertNull(face(100, 160, 160));
        assertNull(face(150, 160, -155));  // exactly 45 across the seam
        assertEquals(TURN, face(200, 165, -150));
        assertNull(face(250, -155, -110));
        for (int ms = 300; ms <= 800; ms += 50) assertNull(face(ms, -155, -110));
        assertEquals(TURN, face(850, 150, 105));
        assertNull(face(900, 150, 105));
    }

    @Test void turningInASlowCrouchNeedsBodyMotionAndFreeLookDoesNotCount() {
        for (int i = 0; i <= 24; i++) {
            float aim = i < 16 ? i * 3 : 48;
            var p = new Sample(1, 64, 1, Math.max(0, aim - 45), true, false,
                    StepCadence.Posture.CROUCHED, StepCadence.Drive.RELEASED, aim, false);
            assertEquals(i == 16 ? TURN : null, cadence.advance(i * 50L, p));
        }
        // A blocked direction or an unchanged aim never emits another pivot.
        assertNull(face(1300, 3, 160));
        assertNull(face(1400, 3, 48));
        assertEquals(TURN, face(1450, 115, 160));
        assertNull(face(1500, 5, -40)); // a second pivot during the 500 ms cooldown
        assertNull(face(1750, 5, -40));
        assertEquals(TURN, face(1950, 115, 160));
    }

    @Test void noFootfallsOnExcludedMovementTeleportOrLongGap() {
        assertNull(at(0, 0, 0, true));
        assertNull(at(50, 1, 0, true));
        assertNull(at(100, 200, 61, true));
        assertNull(at(150, 201, 61, true));
        assertNull(at(600, 202, 61, true));
        for (int i = 1; i < 40; i++) {
            assertNull(cadence.advance(600 + 50L * i, new Sample(202 + .3 * i, 61, 0, 0, true, true, false, true)));
        }
        assertNull(at(2600, 214, 61, true));
        assertThrows(IllegalArgumentException.class, () -> at(2700, Double.NaN, 61, true));
    }

    @Test void yawWrapAndTinyLookCorrectionsDoNotPlayRepeatedTurns() {
        assertNull(cadence.advance(200, new Sample(0, 0, 0, 179, true, false, false, false)));
        assertNull(cadence.advance(250, new Sample(0, 0, 0, -179, true, false, false, false)));
        assertEquals(TURN, cadence.advance(300, new Sample(0, 0, 0, -59, true, false, false, false)));
        assertNull(cadence.advance(350, new Sample(0, 0, 0, -179, true, false, false, false)));
        assertNull(cadence.advance(400, new Sample(0, 0, 0, -179, true, false, false, false)));
    }
}
