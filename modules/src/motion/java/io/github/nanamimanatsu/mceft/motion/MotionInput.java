package io.github.nanamimanatsu.mceft.motion;

import java.util.List;

/** Held directions survive between ticks. Edges only belong to one sample. */
public record MotionInput(int forward, int right, int fineLean, boolean blocked, List<Action> actions,
                          List<Space> space) {
    public enum Phase { DOWN, UP, CANCEL }
    public record Space(long id, Phase phase, long millis) {
        public Space {
            if (id <= 0 || phase == null || millis < 0) throw new IllegalArgumentException("Invalid space edge");
        }
    }

    public MotionInput(int forward, int right, int fineLean, boolean blocked, List<Action> actions) {
        this(forward, right, fineLean, blocked, actions, List.of());
    }

    public MotionInput(int forward, int right, boolean blocked, List<Action> actions) {
        this(forward, right, 0, blocked, actions);
    }

    public enum Action { FASTER, SLOWER, WALK, SPRINT, CROUCH, RAISE, LOWER, LEFT, RIGHT, HOLD_LEFT, HOLD_RIGHT, RELEASE_LEFT, RELEASE_RIGHT,
        STEP_LEFT, STEP_RIGHT, RETURN_LEFT, RETURN_RIGHT, PRONE, JUMP }

    public static final MotionInput STOP = new MotionInput(0, 0, true, List.of());
    public static final MotionInput IDLE = new MotionInput(0, 0, false, List.of());

    public MotionInput {
        actions = List.copyOf(actions);
        space = List.copyOf(space);
        if (forward < -1 || forward > 1 || right < -1 || right > 1
                || fineLean < -1 || fineLean > 1 || right != 0 && fineLean != 0
                || blocked && (forward != 0 || right != 0 || fineLean != 0 || !actions.isEmpty() || !space.isEmpty())) {
            throw new IllegalArgumentException("Invalid movement input");
        }
    }

    public MotionInput held() {
        return actions.isEmpty() && space.isEmpty() ? this : new MotionInput(forward, right, fineLean, blocked, List.of());
    }
}
