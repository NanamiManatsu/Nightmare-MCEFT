package io.github.nanamimanatsu.mceft.motion;

import java.util.List;

/** Held directions survive between ticks. Edges only belong to one sample. */
public record MotionInput(int forward, int right, int fineLean, boolean blocked, List<Action> actions) {
    public MotionInput(int forward, int right, boolean blocked, List<Action> actions) {
        this(forward, right, 0, blocked, actions);
    }

    public enum Action { FASTER, SLOWER, WALK, SPRINT, CROUCH, RAISE, LOWER, LEFT, RIGHT, HOLD_LEFT, HOLD_RIGHT, RELEASE_LEFT, RELEASE_RIGHT, PRONE, JUMP }

    public static final MotionInput STOP = new MotionInput(0, 0, true, List.of());
    public static final MotionInput IDLE = new MotionInput(0, 0, false, List.of());

    public MotionInput {
        actions = List.copyOf(actions);
        if (forward < -1 || forward > 1 || right < -1 || right > 1
                || fineLean < -1 || fineLean > 1 || right != 0 && fineLean != 0
                || blocked && (forward != 0 || right != 0 || fineLean != 0 || !actions.isEmpty())) {
            throw new IllegalArgumentException("Invalid movement input");
        }
    }

    public MotionInput held() {
        return actions.isEmpty() ? this : new MotionInput(forward, right, fineLean, blocked, List.of());
    }
}
