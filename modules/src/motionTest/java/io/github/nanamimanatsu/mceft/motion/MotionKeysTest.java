package io.github.nanamimanatsu.mceft.motion;

import org.junit.jupiter.api.Test;

import java.util.List;

import static io.github.nanamimanatsu.mceft.motion.MotionInput.Action.*;
import static io.github.nanamimanatsu.mceft.motion.MotionKeys.Key.*;
import static org.junit.jupiter.api.Assertions.*;

class MotionKeysTest {
    private final MotionKeys keys = new MotionKeys();

    @Test void onlyASingleReleaseToggles() {
        keys.press(C);
        keys.press(C);
        assertEquals(MotionInput.IDLE, keys.sample());
        keys.release(C);
        keys.release(C);
        assertEquals(List.of(CROUCH), keys.sample().actions());
        assertEquals(MotionInput.IDLE, keys.sample());
    }

    @Test void rollWhileHoldingCConsumesTheSingleEvenAtAnEndpoint() {
        keys.scroll(.5);
        keys.press(C);
        keys.scroll(-8);
        keys.release(C);
        var input = keys.sample();
        assertEquals(8, input.actions().size());
        assertTrue(input.actions().stream().allMatch(a -> a == LOWER));
        keys.scroll(.5);
        assertEquals(MotionInput.IDLE, keys.sample());
        keys.scroll(.5);
        assertEquals(List.of(FASTER), keys.sample().actions());
    }

    @Test void stillHeldKeysFromBeforeAndInsideBagAreInertIndividually() {
        keys.press(W);
        keys.press(SHIFT);
        keys.press(C);
        keys.block(true);
        keys.press(A);
        keys.scroll(-3);
        keys.block(true);
        keys.release(C);
        assertEquals(MotionInput.STOP, keys.sample());
        keys.block(false);
        keys.press(W);
        keys.press(A);
        keys.press(SHIFT);
        assertEquals(MotionInput.IDLE, keys.sample());
        keys.press(D);
        assertEquals(new MotionInput(0, 1, false, List.of()), keys.sample());
        keys.release(W);
        keys.press(W);
        assertEquals(new MotionInput(1, 1, false, List.of()), keys.sample());
    }

    @Test void fineLeanOwnsOnlyTheSideAxisAndAltReleaseDoesNotStartStrafing() {
        keys.press(W);
        keys.press(ALT);
        keys.press(A);
        keys.press(Q);
        assertEquals(new MotionInput(1, 0, -1, false, List.of()), keys.sample());
        keys.press(D);
        assertEquals(new MotionInput(1, 0, false, List.of()), keys.sample());
        keys.release(A);
        assertEquals(1, keys.sample().fineLean());
        keys.release(ALT);
        keys.press(D);
        assertEquals(new MotionInput(1, 0, false, List.of()), keys.sample());
        keys.release(D);
        keys.press(D);
        assertEquals(1, keys.sample().right());
        keys.press(ALT);
        assertEquals(1, keys.sample().fineLean());
        keys.block(true);
        keys.block(false);
        assertEquals(MotionInput.IDLE, keys.sample());
        assertThrows(IllegalArgumentException.class, () -> new MotionInput(0, 1, 1, false, List.of()));
    }

    @Test void shortAltTapSurvivesOneSampleAndTheFocusBarrierWins() {
        var link = new MotionMailbox(-90);
        keys.press(ALT);
        keys.press(A);
        keys.release(A);
        link.offer(keys.sample(), 0, 0);
        link.offer(keys.sample(), 0, 0);
        assertEquals(-1, link.take().keys().fineLean());
        assertEquals(MotionInput.IDLE, link.take().keys());
        keys.press(D);
        link.offer(keys.sample(), 0, 0);
        link.offer(keys.sample(), 0, 0);
        assertEquals(1, link.take().keys().fineLean());
        assertEquals(1, link.take().keys().fineLean());
        link.offer(keys.sample(), 0, 0);
        link.offer(MotionInput.STOP, 0, 0);
        assertEquals(MotionInput.STOP, link.take().keys());
        assertEquals(MotionInput.STOP, link.take().keys());
    }

    @Test void edgeIsConsumedOnceEvenIfClientTicksAtDifferentRate() {
        var link = new MotionMailbox(-90);
        keys.press(W);
        keys.press(Q);
        link.offer(keys.sample(), 3, 0);
        keys.press(CAPS);
        link.offer(keys.sample(), 5, -95);
        var first = link.take();
        assertEquals(List.of(LEFT, WALK), first.keys().actions());
        assertEquals(5, first.yaw());
        assertEquals(-90, first.pitch());
        assertEquals(1, link.take().keys().forward());
        assertTrue(link.take().keys().actions().isEmpty());
        for (int i = 0; i < 3; i++) link.take();
        assertTrue(link.take().keys().blocked());
        assertThrows(IllegalArgumentException.class, () -> link.offer(keys.sample(), Float.NaN, 0));
    }

    @Test void briefMenuCancelsQueuedInputAndForcesStopBeforeAnyNewPress() {
        var link = new MotionMailbox(90);
        keys.press(W);
        keys.press(SHIFT);
        link.offer(keys.sample(), 90, 0);
        keys.block(true);
        link.offer(keys.sample(), 90, 0);
        keys.block(false);
        keys.press(Q);
        keys.press(D);
        link.offer(keys.sample(), 90, 0);
        assertEquals(MotionInput.STOP, link.take().keys());
        assertEquals(new MotionInput(0, 1, false, List.of(LEFT)), link.take().keys());
        assertEquals(new MotionInput(0, 1, false, List.of()), link.take().keys());
    }
}
