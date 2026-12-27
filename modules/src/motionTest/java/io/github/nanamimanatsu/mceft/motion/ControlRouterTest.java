package io.github.nanamimanatsu.mceft.motion;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static io.github.nanamimanatsu.mceft.motion.ControlProfile.*;
import static io.github.nanamimanatsu.mceft.motion.ControlRouter.Phase.*;
import static io.github.nanamimanatsu.mceft.motion.MotionInput.Action.*;
import static io.github.nanamimanatsu.mceft.motion.MotionKeys.Focus.*;
import static org.junit.jupiter.api.Assertions.*;

class ControlRouterTest {
    private final List<ControlRouter.Signal> log = new ArrayList<>();
    private final MotionKeys keys = new MotionKeys(TrialProfiles.TEST, log::add);

    private void tap(String k, long start, long finish) {
        keys.press(k, start);
        keys.release(k, finish);
    }

    private List<String> fires() {
        return log.stream().filter(e -> e.phase() == FIRE).map(ControlRouter.Signal::name).toList();
    }

    @Test void personalAndDefaultChordsCannotLeakAcrossScenes() {
        keys.press("LeftControl", 0);
        tap("Mouse1", 2, 3);
        assertEquals(List.of("ChangeAimScope"), fires());
        assertFalse(keys.takeDiscard());
        keys.focus(BAG);
        tap("Mouse1", 4, 5);
        assertFalse(keys.takeDiscard(), "modifier down across a screen boundary");
        keys.release("LeftControl", 6);
        tap("Mouse1", 7, 8);
        tap("Delete", 9, 10);
        assertFalse(keys.takeDiscard());
        keys.press("LeftControl", 11);
        keys.press("Mouse1", 12);
        keys.press("Mouse1", 13);
        assertTrue(keys.takeDiscard());
        assertFalse(keys.takeDiscard());
        assertEquals(List.of("ChangeAimScope", "ThrowItem"), fires());
        keys.select(defaults());
        keys.release("Mouse1", 14);
        keys.release("LeftControl", 15);
        keys.press("LeftControl", 16);
        tap("Mouse1", 17, 18);
        assertFalse(keys.takeDiscard());
        tap("Delete", 19, 20);
        assertTrue(keys.takeDiscard());
        keys.focus(OTHER);
        tap("Delete", 21, 22);
        assertFalse(keys.takeDiscard());
        assertEquals(MotionInput.STOP, keys.sample(22));
        keys.select(TrialProfiles.TEST);
    }

    @Test void personalToggleAndDefaultHoldAreResolvedFromTheProfile() {
        tap("Q", 1, 20);
        assertEquals(List.of(LEFT), keys.sample(21).actions());
        keys.select(defaults());
        keys.press("Q", 30);
        assertEquals(List.of(HOLD_LEFT), keys.sample(31).actions());
        assertTrue(keys.sample(32).actions().isEmpty());
        keys.press("E", 33);
        keys.release("Q", 34);
        assertEquals(List.of(HOLD_RIGHT, RELEASE_LEFT), keys.sample(35).actions());
        keys.release("E", 36);
        assertEquals(List.of(RELEASE_RIGHT), keys.sample(37).actions());
        keys.select(TrialProfiles.TEST);
        tap("E", 38, 39);
        assertEquals(List.of(RIGHT), keys.sample(40).actions());
    }

    @Test void profileChangeDropsQueuedCommandsAndQuarantinesEachHeldInput() {
        keys.press("W", 0);
        keys.press("C", 5);
        keys.press("Q", 7);
        keys.select(defaults());
        keys.press("W", 8);
        keys.release("C", 9);
        keys.release("Q", 10);
        assertEquals(MotionInput.IDLE, keys.sample(12));
        keys.select(TrialProfiles.TEST);
        keys.release("W", 13);
        keys.press("W", 14);
        assertEquals(1, keys.sample(14).forward());
    }

    @Test void slotAndTriggerCanBeRemappedWithoutAGlfwSwitch() {
        var p = TrialProfiles.TEST;
        var buttons = new LinkedHashMap<>(p.buttons());
        buttons.put("Duck", new Binding(Trigger.Press, List.of(Chord.of("J"), Chord.of("Mouse6"))));
        buttons.put("Inventory", new Binding(Trigger.Press, List.of(Chord.of("I"))));
        var axes = new LinkedHashMap<>(p.axes());
        axes.put("MoveY", new Axis(List.of(new Pair(Chord.of("UpArrow"), Chord.of("DownArrow"))), true));
        keys.select(new ControlProfile(buttons, axes, 300, .5, .4, false, false));
        tap("C", 1, 2);
        tap("Tab", 3, 4);
        assertFalse(keys.takeInventory());
        assertEquals(MotionInput.IDLE, keys.sample(5));
        tap("I", 6, 7);
        assertTrue(keys.takeInventory());
        tap("J", 8, 9);
        keys.press("Mouse6", 10);
        keys.press("DownArrow", 11);
        assertEquals(new MotionInput(1, 0, false, List.of(CROUCH, CROUCH)), keys.sample(11));
        keys.release("Mouse6", 12);
        assertTrue(keys.sample(13).actions().isEmpty());
    }

    @Test void noUniversalDoubleTapDelayForCOrSpace() {
        tap("C", 0, 40);
        tap("Space", 45, 60);
        var sample = keys.sample(60);
        assertEquals(List.of(CROUCH), sample.actions());
        assertEquals(2, sample.space().size());
        var down = sample.space().getFirst();
        assertEquals(MotionInput.Phase.DOWN, down.phase());
        assertEquals(new MotionInput.Space(down.id(), MotionInput.Phase.UP, 15), sample.space().getLast());
        assertTrue(keys.sample(61).space().isEmpty());
        assertEquals(List.of("Duck", "Jump"), fires());
        assertEquals(List.of(FIRE, START, FIRE, END), log.stream().map(ControlRouter.Signal::phase).toList());
        assertEquals(40, log.getFirst().elapsed());
        assertEquals(15, log.get(2).elapsed());
        assertEquals(log.get(1).id(), log.get(3).id());
        assertEquals(log.get(2).id(), log.get(3).id());
        assertNotEquals(log.get(0).id(), log.get(1).id());
    }

    @Test void ordinaryAndQuickReloadConsumeOnlyTheirOwnPress() {
        tap("R", 0, 80);
        keys.sample(299);
        assertTrue(fires().isEmpty());
        keys.sample(300);
        assertEquals(List.of("ReloadWeapon"), fires());
        assertEquals(300, log.getFirst().time());
        tap("R", 600, 680);
        tap("R", 780, 840);
        keys.sample(1200);
        assertEquals(List.of("ReloadWeapon", "QuickReloadWeapon"), fires());
        tap("R", 1400, 1770);
        assertEquals(1770, log.getLast().time());
        tap("R", 1800, 1880);
        keys.focus(BAG);
        keys.focus(FIELD);
        keys.sample(2200);
        assertEquals(3, fires().size());
    }

    @Test void losingFocusInvalidatesShortcutsAndTheirPendingRelease() {
        keys.press("Space", 0);
        keys.press("C", 11);
        keys.focus(OTHER);
        keys.focus(FIELD);
        keys.release("Space", 20);
        keys.release("C", 21);
        assertEquals(MotionInput.IDLE, keys.sample(22));
        assertTrue(fires().isEmpty());
        assertEquals(1, log.size());
        assertEquals(START, log.getFirst().phase());
    }

    @Test void modifierOrderResolvesOneWheelOwnerAndSuppressesBothSingles() {
        keys.press("C", 1);
        keys.press("R", 1);
        keys.scroll(1, 2);
        keys.release("R", 3);
        keys.release("C", 4);
        keys.sample(350);
        assertEquals(List.of("NextMagazine"), fires());
        keys.press("R", 400);
        keys.press("C", 400);
        keys.scroll(-1, 401);
        keys.release("R", 402);
        keys.release("C", 403);
        assertEquals(List.of(LOWER), keys.sample(800).actions());
        assertEquals(List.of("NextMagazine", "PreviousWalkPose"), fires());
        keys.press("LeftAlt", 801);
        keys.scroll(1, 802);
        keys.release("LeftAlt", 803);
        assertEquals(MotionInput.IDLE, keys.sample(804));
        assertEquals("ScopeZoomIn", fires().getLast());
    }

    @Test void aFractionalNotchConsumesDuckButDoesNotSpillIntoPace() {
        keys.press("C", 0);
        keys.scroll(.25, 1);
        keys.release("C", 2);
        keys.scroll(.75, 3);
        assertEquals(MotionInput.IDLE, keys.sample(4));
        assertTrue(fires().isEmpty());
    }

    @Test void stepChordOwnsEitherOrderInTheSameInputBatch() {
        for (var seq : List.of(List.of("LeftAlt", "Q"), List.of("Q", "LeftAlt"))) {
            keys.press(seq.get(0), 0);
            keys.press(seq.get(1), 0);
            keys.release(seq.get(0), 1);
            keys.release(seq.get(1), 2);
            assertEquals(MotionInput.IDLE, keys.sample(2));
            assertEquals(1, log.stream().filter(x -> x.name().equals("StepLeft") && x.phase() == START).count());
            log.clear();
        }
    }

    @Test void ambiguityIsDetectedWithinEachScene() {
        var p = TrialProfiles.TEST;
        assertThrows(IllegalArgumentException.class, () ->
                new ControlRouter(p, action -> action.equals("ThrowItem") || action.equals("ChangeAimScope"), log::add));
    }
}
