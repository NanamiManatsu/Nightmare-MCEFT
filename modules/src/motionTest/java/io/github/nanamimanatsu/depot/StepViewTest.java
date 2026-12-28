package io.github.nanamimanatsu.depot;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class StepViewTest {
    @Test void groundChangeIsSpreadAcrossTicksAndRenderFramesInBothDirections() {
        var view = new StepView();
        view.sample(64, true);
        double last = 64;
        for (double y : new double[]{65,66,67,66,65,64}) {
            for (int tick = 0; tick < 14; tick++) {
                view.sample(y, true);
                double start = tick == 0 ? last : y;
                double next = y + view.correction(1);
                assertEquals(last, start + view.correction(0), 1e-8);
                assertEquals((last + next) / 2, (start + y) / 2 + view.correction(.5), 1e-8);
                assertTrue(Math.abs(next - last) <= StepView.RATE);
                last = next;
            }
            assertEquals(y, last);
        }
    }

    @Test void actualJumpLandingOrRelocationCannotBeMistakenForStairs() {
        var view = new StepView();
        view.sample(64, true);
        view.sample(65, true);
        assertTrue(view.correction(1) < 0);
        view.sample(65.15, false);
        assertEquals(0, view.correction(.5));
        view.sample(66, true);
        assertEquals(0, view.correction(.5));
        view.sample(64, true);
        assertEquals(0, view.correction(.5));
    }

    @Test void noUnboundedLagOnRapidReversalOrRepeatedSteps() {
        var view = new StepView();
        for (int y : new int[]{64,65,66,67,66,65,64}) {
            view.sample(y, true);
            assertTrue(Math.abs(view.correction(1)) < 1);
        }
        for (int i = 0; i < 8; i++) view.sample(64, true);
        assertEquals(0, view.correction(1));
    }
}
