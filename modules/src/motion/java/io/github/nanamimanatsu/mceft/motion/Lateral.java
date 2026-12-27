package io.github.nanamimanatsu.mceft.motion;

import static io.github.nanamimanatsu.mceft.motion.MotionInput.Action.*;

/** Side displacement belongs to the body, not the camera. Never correct a collision by snapping back. */
public final class Lateral {
    public enum Phase { FREE, CENTER, STEP, ROLL, RETURN, SLIDE }
    public enum Reason { NONE, MOVING, BUSY, AIR, NO_ROOM, NO_SUPPORT, INTERRUPTED, HIT }
    @FunctionalInterface public interface Space {
        Reason probe(double sideways, boolean prone);
    }
    public record State(Phase phase, Reason reason, double offset, double roll, int steps, int rolls, int slides) {}
    public record Move(boolean owns, double side, double forward) {
        static final Move PASS = new Move(false, 0, 0), WAIT = new Move(true, 0, 0);
    }

    private static final double EPS = .00001;
    private static final int SLIDE_TICKS = 8;
    private Phase phase = Phase.FREE;
    private Reason reason = Reason.NONE;
    private int direction, steps, rolls, slides, remaining;
    private double offset, stride, initial;
    private boolean prone;

    public State state() {
        return new State(phase, reason, offset, prone ? Math.clamp(offset / .50, -1, 1) : 0, steps, rolls, slides);
    }

    public boolean active() { return phase != Phase.FREE; }

    public Move advance(MotionInput input, MotionBody body, boolean floor, double distance, boolean busy,
                        Space space) {
        if (phase == Phase.SLIDE) return slide(floor, input.blocked());
        boolean moving = input.forward() != 0 || input.right() != 0;
        if (phase == Phase.FREE && !busy && !input.blocked() && floor && body.sprinting() && distance > EPS
                && (input.actions().contains(LOWER) || input.actions().contains(CROUCH))) {
            initial = distance;
            remaining = SLIDE_TICKS;
            reason = Reason.NONE;
            phase = Phase.SLIDE;
            slides++;
            body.slide();
            return slide(true, false);
        }
        int requested = 0;
        boolean released = false;
        for (var edge : input.actions()) {
            switch (edge) {
                case STEP_LEFT -> requested = -1;
                case STEP_RIGHT -> requested = 1;
                case RETURN_LEFT -> {
                    if (requested == -1) requested = 0;
                    if (direction == -1) released = true;
                }
                case RETURN_RIGHT -> {
                    if (requested == 1) requested = 0;
                    if (direction == 1) released = true;
                }
            }
        }
        if (phase == Phase.FREE) {
            if (requested == 0) return Move.PASS;
            if (busy || body.sprinting() || body.preparingSprint()) reason = Reason.BUSY;
            else if (moving || distance > EPS) reason = Reason.MOVING;
            else if (!floor) reason = Reason.AIR;
            else reason = space.probe(requested * (body.prone() ? .50 : .30), body.prone());
            if (reason != Reason.NONE) return Move.PASS;
            direction = requested;
            prone = body.prone();
            body.center();
            if (prone && body.lean() * direction < -EPS) phase = Phase.CENTER;
            else start();
        }
        if (!floor) {
            stop(Reason.AIR);
            return Move.WAIT;
        }
        boolean spaceKey = !input.space().isEmpty();
        if (phase != Phase.RETURN && (released || moving || input.blocked() || spaceKey
                || requested != 0 && requested != direction)) {
            if (input.blocked()) reason = Reason.INTERRUPTED;
            // Reference transition to walking is 0.333 seconds. Round up to whole server ticks.
            back(moving ? 7 : prone ? 6 : 4);
        }
        if (phase == Phase.CENTER) {
            if (Math.abs(body.lean()) > EPS) return Move.WAIT;
            if ((reason = space.probe(direction * .50, true)) != Reason.NONE) {
                stop(reason);
                return Move.WAIT;
            }
            start();
        }
        if (phase == Phase.FREE) return Move.WAIT;
        double goal = phase == Phase.RETURN ? 0 : direction * (prone ? .50 : .30);
        double step = Math.clamp(goal - offset, -stride, stride);
        if (Math.abs(step) < EPS) return Move.WAIT;
        var check = space.probe(step, prone);
        if (check != Reason.NONE) {
            if (phase == Phase.RETURN) stop(check);
            else {
                reason = check;
                back(prone ? 6 : 4);
            }
            return Move.WAIT;
        }
        return new Move(true, step, 0);
    }

    private void start() {
        if (prone) {
            phase = Phase.ROLL;
            stride = .50 / 6;
            rolls++;
        } else {
            phase = Phase.STEP;
            stride = .30 / 4;
            steps++;
        }
    }

    private void back(int ticks) {
        if (Math.abs(offset) < EPS) stop(reason);
        else {
            phase = Phase.RETURN;
            stride = Math.abs(offset) / ticks;
        }
    }

    private Move slide(boolean floor, boolean blocked) {
        if (!floor || blocked) {
            stop(floor ? Reason.INTERRUPTED : Reason.AIR);
            return Move.WAIT;
        }
        double step = initial * remaining-- / SLIDE_TICKS;
        return new Move(true, 0, step);
    }

    /** Supply actual signed travel in the original basis after world collision, including partial travel. */
    public void contact(Move move, double actualSide, boolean hit, boolean floor) {
        if (!move.owns || phase == Phase.FREE) return;
        if (!floor) {
            stop(Reason.AIR);
            return;
        }
        if (phase == Phase.SLIDE) {
            if (hit || remaining == 0) stop(hit ? Reason.HIT : Reason.NONE);
            return;
        }
        offset += actualSide;
        if (hit || Math.abs(actualSide - move.side) > EPS) {
            if (phase == Phase.RETURN) stop(Reason.HIT);
            else {
                reason = Reason.HIT;
                back(prone ? 6 : 4);
            }
        } else if (phase == Phase.RETURN && Math.abs(offset) < EPS) stop(reason);
    }

    private void stop(Reason cause) {
        phase = Phase.FREE;
        reason = cause;
        direction = 0;
        offset = 0;
        prone = false;
    }
}
