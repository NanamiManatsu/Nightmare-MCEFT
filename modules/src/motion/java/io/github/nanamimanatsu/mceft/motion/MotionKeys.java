package io.github.nanamimanatsu.mceft.motion;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;

import static io.github.nanamimanatsu.mceft.motion.MotionInput.Action.*;
import static io.github.nanamimanatsu.mceft.motion.MotionKeys.Key.*;

/** Raw edges only, never repeated key events. Held keys are quarantined individually across screens. */
public final class MotionKeys {
    public enum Key { W, A, S, D, C, Q, E, CAPS, SHIFT, ALT }
    private final EnumSet<Key> down = EnumSet.noneOf(Key.class);
    private final EnumSet<Key> ignored = EnumSet.noneOf(Key.class);
    private final List<MotionInput.Action> edges = new ArrayList<>();
    private boolean blocked;
    private boolean chord;
    private double fraction;
    private int leanTap;

    public void block(boolean value) {
        if (value) {
            ignored.addAll(down);
            down.clear();
            leanTap = 0;
            edges.clear();
            chord = false;
            fraction = 0;
        }
        blocked = value;
    }

    public void press(Key key) {
        if (blocked) {
            ignored.add(key);
            return;
        }
        if (ignored.contains(key) || !down.add(key)) return;
        switch (key) {
            case C -> { chord = false; fraction = 0; }
            case CAPS -> add(WALK);
            case SHIFT -> add(SPRINT);
            case ALT, A, D -> {
                if (down.contains(ALT)) leanTap = held(D) - held(A);
            }
            // Alt+Q/E are reserved for sidesteps, not regular lean.
            case Q -> { if (!down.contains(ALT)) add(LEFT); }
            case E -> { if (!down.contains(ALT)) add(RIGHT); }
            default -> {}
        }
    }

    public void release(Key key) {
        ignored.remove(key);
        if (!down.remove(key)) return;
        if (key == ALT) {
            // Letting Alt go first must not turn a held lean into a strafe.
            if (down.remove(A)) ignored.add(A);
            if (down.remove(D)) ignored.add(D);
        }
        if (key == C) {
            if (!chord) add(CROUCH);
            fraction = 0;
            chord = false;
        }
    }

    public void scroll(double amount) {
        if (blocked || !Double.isFinite(amount) || amount == 0) return;
        boolean adjust = down.contains(C);
        if (adjust) chord = true;
        if (fraction * amount < 0) fraction = 0;
        fraction += Math.clamp(amount, -32.0, 32.0);
        int count = (int) fraction;
        fraction -= count;
        for (int i = 0; i < Math.abs(count); i++) {
            add(adjust ? (count > 0 ? RAISE : LOWER) : (count > 0 ? FASTER : SLOWER));
        }
    }

    private void add(MotionInput.Action action) {
        if (edges.size() < 32) edges.add(action);
    }

    private int held(Key key) { return down.contains(key) ? 1 : 0; }

    public MotionInput sample() {
        if (blocked) return MotionInput.STOP;
        boolean fine = down.contains(ALT);
        int side = held(D) - held(A);
        int lean = fine && side != 0 ? side : leanTap;
        leanTap = 0;
        var sample = new MotionInput(held(W) - held(S), fine || lean != 0 ? 0 : side, lean, false, edges);
        edges.clear();
        return sample;
    }
}
