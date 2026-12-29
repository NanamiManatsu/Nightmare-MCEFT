package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.motion.Carry;
import io.github.nanamimanatsu.mceft.motion.MotionBody;
import io.github.nanamimanatsu.mceft.motion.MotionInput;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DepotTraceTest {
    private final DepotTrace trace = new DepotTrace("trial");
    private final Carry carry = new Carry(0, 0, 10);
    private final MotionBody actor = new MotionBody(carry, 60);
    private final MotionInput tap = new MotionInput(0, 0, false, List.of(MotionInput.Action.CROUCH));

    private void tick(int time, MotionInput input, boolean clear) {
        actor.advance(carry, input, height -> clear);
        trace.observeRise(time, input, actor.finish(carry, 0, 0));
    }

    @Test void rejectionRemainsVisibleAcrossASkippedSampleOnlyForTheCurrentPress() {
        tick(185, tap, true);
        for (int t = 186; t <= 195; t++) tick(t, MotionInput.IDLE, true);
        tick(196, tap, false);
        tick(197, MotionInput.IDLE, false);
        assertTrue(trace.rejectedRise(195, 197));
        assertFalse(trace.rejectedRise(195, 195));
        assertFalse(trace.rejectedRise(196, 210));
        assertFalse(new DepotTrace("new").rejectedRise(195, 197));
    }

    @Test void otherActionsAndSuccessfulRisesDoNotQualify() {
        tick(1, tap, true);
        for (int t = 2; t <= 10; t++) tick(t, MotionInput.IDLE, true);
        tick(11, new MotionInput(0, 0, false, List.of(MotionInput.Action.RAISE)), false);
        tick(12, tap, true);
        assertTrue(actor.height() > 0);
        assertFalse(trace.rejectedRise(1, 12));
    }
}
