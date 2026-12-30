package io.github.nanamimanatsu.mceft.motion;

import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.StepCadence;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static io.github.nanamimanatsu.mceft.audio.step.Gait.*;
import static io.github.nanamimanatsu.mceft.audio.step.Surface.*;
import static io.github.nanamimanatsu.mceft.motion.MotionInput.*;
import static io.github.nanamimanatsu.mceft.motion.Traversal.Health.NORMAL;
import static org.junit.jupiter.api.Assertions.*;

class CrossingSoundTest {
    private final Carry kit = new Carry(1081, 0, 10);
    private final MotionInput forward = new MotionInput(1, 0, false, List.of());
    private final MotionInput press = new MotionInput(1, 0, 0, false, List.of(),
            List.of(new Space(1, Phase.DOWN, 0)));

    private record Hit(Gait gait, Surface surface) {}

    @Test void vaultChangesSupportWithoutChangingTheObstacleOrLandingTwice() {
        assertEquals(List.of(new Hit(VAULT_START, CONCRETE), new Hit(VAULT_GRAB, METAL),
                new Hit(VAULT_SLIDE, METAL), new Hit(VAULT_END, WOOD_THICK)), run(1, .25, false, false));
    }

    @Test void sprintTypeSurvivesTheForcedStopAndAFreeStepHasNoHandContact() {
        assertEquals(List.of(new Hit(SPRINT_VAULT_START, CONCRETE), new Hit(SPRINT_VAULT_GRAB, METAL),
                new Hit(SPRINT_VAULT_SLIDE, METAL), new Hit(SPRINT_VAULT_END, WOOD_THICK)), run(1, .25, true, false));
        assertEquals(List.of(new Hit(VAULT_START, CONCRETE), new Hit(VAULT_END, WOOD_THICK)),
                run(.4, .25, false, false));
    }

    @Test void climbEndsOnTopAndAnObstructedRouteCanOnlyFall() {
        assertEquals(List.of(new Hit(CLIMB_START, CONCRETE), new Hit(CLIMB_GRAB, METAL),
                new Hit(CLIMB_SLIDE, METAL), new Hit(CLIMB_END, WOOD_THICK)), run(1.2, 1, false, false));
        assertEquals(List.of(new Hit(CLIMB_START, CONCRETE), new Hit(CLIMB_GRAB, METAL),
                new Hit(LAND, CONCRETE)), run(1.2, 1, false, true));
        assertTrue(run(1.6, 1, false, false).isEmpty());
    }

    private List<Hit> run(double height, double depth, boolean sprint, boolean interrupt) {
        var scene = new CrossingTest.Scene(height, depth);
        var actor = new MotionBody(kit, 90);
        if (sprint) {
            for (int i = 0; i < 6; i++) {
                var move = actor.advance(kit, i == 0 ? new MotionInput(1, 0, false, List.of(Action.SPRINT)) : forward, h -> true);
                actor.finish(kit, move.forward(), 0);
            }
            assertTrue(actor.sprinting());
        }
        var motor = new Traversal();
        var cadence = new StepCadence();
        var hits = new ArrayList<Hit>();
        double x = 0, y = 0;
        boolean floor = true;
        var support = CONCRETE;
        cadence.advance(0, new StepCadence.Sample(0, 0, 0, 0, true, sprint, false, false));
        for (int tick = 1; tick <= 36; tick++) {
            var step = motor.advance(tick == 1 ? press : forward, actor, kit, NORMAL, floor, 0, scene);
            actor.advance(kit, step.controls(), h -> true);
            x += step.forward();
            y += step.up();
            if (step.phase() == Traversal.Phase.FALL) y = 0;
            floor = y < 1e-6 || step.up() < 0 && step.phase() == Traversal.Phase.CLIMB && y <= height + 1e-6;
            if (floor && x > 0) support = WOOD_THICK;
            motor.contact(floor, false, false, NORMAL);
            var cue = motor.crossingCue();
            if (interrupt && cue == CLIMB_GRAB) scene.free = false;
            var sample = new StepCadence.Sample(x, y, 0, 0, floor, false, StepCadence.Posture.UPRIGHT,
                    StepCadence.Drive.HELD, 0, false, 0, 1,
                    cue == null ? null : new StepCadence.Crossing(cue, METAL));
            var gait = cadence.advance(tick * 50L, sample);
            if (gait != null) hits.add(new Hit(gait, cadence.surface(support)));
            assertNull(cadence.advance(tick * 50L, sample));
        }
        return hits;
    }
}
