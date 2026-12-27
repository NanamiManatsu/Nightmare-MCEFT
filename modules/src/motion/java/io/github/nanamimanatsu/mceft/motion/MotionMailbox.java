package io.github.nanamimanatsu.mceft.motion;

import java.util.ArrayList;
import java.util.List;

/**
 * The integrated server consumes the latest direction once per tick, never one move per client update.
 * A screen/focus interruption is a barrier, including when opened and closed within one server tick.
 */
public final class MotionMailbox {
    public record Sample(MotionInput keys, float yaw, float pitch) {}
    private final List<MotionInput.Action> pending = new ArrayList<>();
    private final List<MotionInput.Space> space = new ArrayList<>();
    private MotionInput held = MotionInput.STOP;
    private int age, pendingLean;
    private boolean barrier;
    private float yaw, pitch;

    public MotionMailbox(float yaw) {
        this.yaw = yaw;
    }

    public synchronized void offer(MotionInput input, float yaw, float pitch) {
        if (!Float.isFinite(yaw) || !Float.isFinite(pitch)) throw new IllegalArgumentException("Invalid view");
        this.yaw = yaw;
        this.pitch = Math.clamp(pitch, -90, 90);
        if (input.blocked()) {
            barrier = true;
            pending.clear();
            space.clear();
            pendingLean = 0;
        } else if (input.fineLean() != 0 || input.right() != 0) {
            pendingLean = input.fineLean();
        }
        if (space.size() + input.space().size() > 32) {
            barrier = true;
            pending.clear();
            space.clear();
            pendingLean = 0;
            held = MotionInput.STOP;
            return;
        }
        space.addAll(input.space());
        age = 0;
        held = input.held();
        for (var action : input.actions()) if (pending.size() < 32) pending.add(action);
    }

    public synchronized Sample take() {
        if (++age > 5) {
            held = MotionInput.STOP;
            pending.clear();
            space.clear();
            pendingLean = 0;
        }
        if (barrier) {
            barrier = false;
            return new Sample(MotionInput.STOP, yaw, pitch);
        }
        int lean = pendingLean != 0 ? pendingLean : held.fineLean();
        pendingLean = 0;
        var input = pending.isEmpty() && space.isEmpty() && lean == held.fineLean() ? held
                : new MotionInput(held.forward(), held.right(), lean, held.blocked(), pending, space);
        pending.clear();
        space.clear();
        return new Sample(input, yaw, pitch);
    }
}
