package io.github.nanamimanatsu.mceft.motion;

import org.junit.jupiter.api.Test;

import java.util.List;

import static io.github.nanamimanatsu.mceft.motion.MotionInput.Action.*;
import static org.junit.jupiter.api.Assertions.*;

class MotionKeysTest {
    private final MotionKeys keys = new MotionKeys(TrialProfiles.TEST, signal -> {});

    @Test void earlyDirectionReadsKeepEdgesAndFocusBarriers() {
        var k = new MotionKeys(ControlProfile.defaults(), s -> {});
        k.press("W", 1);
        k.press("Space", 5);
        k.release("Space", 43);
        assertEquals(new MotionInput(1, 0, false, List.of()), k.direction());
        k.release("W", 44);
        k.press("S", 45);
        assertEquals(new MotionInput(-1, 0, false, List.of()), k.direction());
        var full = k.sample(50);
        assertEquals(2, full.space().size());
        assertEquals(k.direction(), full.held());
        assertEquals(k.direction(), k.sample(51));
        k.focus(MotionKeys.Focus.BAG);
        assertEquals(MotionInput.STOP, k.direction());
        k.focus(MotionKeys.Focus.OTHER);
        assertEquals(MotionInput.STOP, k.direction());
        k.focus(MotionKeys.Focus.FIELD);
        assertEquals(MotionInput.IDLE, k.direction());
        k.release("S", 60);
        k.press("A", 61);
        assertEquals(-1, k.direction().right());
        k.release("A", 63);
        assertEquals(MotionInput.IDLE, k.direction());
    }

    @Test void utilitySlotFiresOnReleaseOutsideMenus() {
        var defaults = new MotionKeys(ControlProfile.defaults(), s -> {});
        long clock = 1;
        for (int slot : new int[]{4, 5, 6, 7, 8, 9, 0}) {
            var name = "Alpha" + slot;
            defaults.press(name, clock++);
            assertEquals(-1, defaults.takeShortcut());
            defaults.release(name, clock++);
            assertEquals(slot, defaults.takeShortcut());
            assertEquals(-1, defaults.takeShortcut());
        }
        defaults.press("Alpha4", clock++);
        defaults.focus(MotionKeys.Focus.BAG);
        defaults.release("Alpha4", clock++);
        defaults.press("Alpha4", clock++);
        defaults.release("Alpha4", clock++);
        defaults.focus(MotionKeys.Focus.FIELD);
        assertEquals(-1, defaults.takeShortcut());
    }

    @Test void menuAssignmentAndFieldUseCannotShareAKeyEdge() {
        var defaults = new MotionKeys(ControlProfile.defaults(), s -> {});
        assertEquals(List.of("G","U","1","2","3","4","5","6","7","8","9","0"), defaults.slotLabels());
        defaults.press("Alpha5", 1);
        defaults.focus(MotionKeys.Focus.BAG);
        defaults.release("Alpha5", 2);
        assertEquals(-1,defaults.takeBinding());
        assertEquals(-1,defaults.takeShortcut());
        defaults.press("Alpha0", 3);
        defaults.release("Alpha0", 4);
        assertEquals(0,defaults.takeBinding());
        assertEquals(-1,defaults.takeBinding());
        assertEquals(-1,defaults.takeShortcut());
        defaults.press("Alpha7", 5);
        defaults.focus(MotionKeys.Focus.FIELD);
        defaults.release("Alpha7", 6);
        assertEquals(-1,defaults.takeShortcut());
        defaults.press("Alpha8", 7);
        defaults.release("Alpha8", 8);
        assertEquals(8,defaults.takeShortcut());
        assertEquals(-1,defaults.takeBinding());
    }

    @Test void onlyASingleReleaseToggles() {
        keys.press("C", 0);
        keys.press("C", 0);
        assertEquals(MotionInput.IDLE, keys.sample(0));
        keys.release("C", 0);
        keys.release("C", 0);
        assertEquals(List.of(CROUCH), keys.sample(0).actions());
        assertEquals(MotionInput.IDLE, keys.sample(0));
    }

    @Test void rollWhileHoldingCConsumesTheSingleEvenAtAnEndpoint() {
        keys.scroll(.5, 0);
        keys.press("C", 0);
        keys.scroll(-8, 0);
        keys.release("C", 0);
        var input = keys.sample(0);
        assertEquals(8, input.actions().size());
        assertTrue(input.actions().stream().allMatch(a -> a == LOWER));
        keys.scroll(.5, 0);
        assertEquals(MotionInput.IDLE, keys.sample(0));
        keys.scroll(.5, 0);
        assertEquals(List.of(FASTER), keys.sample(0).actions());
    }

    @Test void stillHeldKeysFromBeforeAndInsideBagAreInertIndividually() {
        keys.press("W", 0);
        keys.press("LeftShift", 0);
        keys.press("C", 0);
        keys.block(true);
        keys.press("A", 0);
        keys.scroll(-3, 0);
        keys.block(true);
        keys.release("C", 0);
        assertEquals(MotionInput.STOP, keys.sample(0));
        keys.block(false);
        keys.press("W", 0);
        keys.press("A", 0);
        keys.press("LeftShift", 0);
        assertEquals(MotionInput.IDLE, keys.sample(0));
        keys.press("D", 0);
        assertEquals(new MotionInput(0, 1, false, List.of()), keys.sample(0));
        keys.release("W", 0);
        keys.press("W", 0);
        assertEquals(new MotionInput(1, 1, false, List.of()), keys.sample(0));
    }

    @Test void fineLeanOwnsOnlyTheSideAxisAndAltReleaseDoesNotStartStrafing() {
        keys.press("W", 0);
        keys.press("LeftAlt", 0);
        keys.press("A", 0);
        keys.press("Q", 0);
        assertEquals(new MotionInput(1, 0, -1, false, List.of(STEP_LEFT)), keys.sample(0));
        keys.press("D", 0);
        assertEquals(new MotionInput(1, 0, false, List.of()), keys.sample(0));
        keys.release("A", 0);
        assertEquals(1, keys.sample(0).fineLean());
        keys.release("LeftAlt", 0);
        keys.press("D", 0);
        assertEquals(new MotionInput(1, 0, false, List.of(RETURN_LEFT)), keys.sample(0));
        keys.release("D", 0);
        keys.press("D", 0);
        assertEquals(1, keys.sample(0).right());
        keys.press("LeftAlt", 0);
        assertEquals(1, keys.sample(0).fineLean());
        keys.block(true);
        keys.block(false);
        assertEquals(MotionInput.IDLE, keys.sample(0));
        assertThrows(IllegalArgumentException.class, () -> new MotionInput(0, 1, 1, false, List.of()));
    }

    @Test void shortAltTapSurvivesOneSampleAndTheFocusBarrierWins() {
        var link = new MotionMailbox(-90);
        keys.press("LeftAlt", 0);
        keys.press("A", 0);
        keys.release("A", 0);
        link.offer(keys.sample(0), 0, 0);
        link.offer(keys.sample(0), 0, 0);
        assertEquals(-1, link.take().keys().fineLean());
        assertEquals(MotionInput.IDLE, link.take().keys());
        keys.press("D", 0);
        link.offer(keys.sample(0), 0, 0);
        link.offer(keys.sample(0), 0, 0);
        assertEquals(1, link.take().keys().fineLean());
        assertEquals(1, link.take().keys().fineLean());
        link.offer(keys.sample(0), 0, 0);
        link.offer(MotionInput.STOP, 0, 0);
        assertEquals(MotionInput.STOP, link.take().keys());
        assertEquals(MotionInput.STOP, link.take().keys());
    }

    @Test void edgeIsConsumedOnceEvenIfClientTicksAtDifferentRate() {
        var link = new MotionMailbox(-90);
        keys.press("W", 0);
        keys.press("Q", 0);
        link.offer(keys.sample(0), 3, 0);
        keys.press("CapsLock", 0);
        link.offer(keys.sample(0), 5, -95);
        var first = link.take();
        assertEquals(List.of(LEFT, WALK), first.keys().actions());
        assertEquals(5, first.yaw());
        assertEquals(-90, first.pitch());
        assertEquals(1, link.take().keys().forward());
        assertTrue(link.take().keys().actions().isEmpty());
        for (int i = 0; i < 3; i++) link.take();
        assertTrue(link.take().keys().blocked());
        assertThrows(IllegalArgumentException.class, () -> link.offer(keys.sample(0), Float.NaN, 0));
    }

    @Test void briefMenuCancelsQueuedInputAndForcesStopBeforeAnyNewPress() {
        var link = new MotionMailbox(90);
        keys.press("W", 0);
        keys.press("LeftShift", 0);
        link.offer(keys.sample(0), 90, 0);
        keys.block(true);
        link.offer(keys.sample(0), 90, 0);
        keys.block(false);
        keys.press("Q", 0);
        keys.press("D", 0);
        link.offer(keys.sample(0), 90, 0);
        assertEquals(MotionInput.STOP, link.take().keys());
        assertEquals(new MotionInput(0, 1, false, List.of(LEFT)), link.take().keys());
        assertEquals(new MotionInput(0, 1, false, List.of()), link.take().keys());
    }
}
