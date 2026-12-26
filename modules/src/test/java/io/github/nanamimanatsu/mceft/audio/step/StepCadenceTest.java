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
        assertNull(at(300, 1.5, .3, false));
        assertNull(at(350, 1.5, 0, true));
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
