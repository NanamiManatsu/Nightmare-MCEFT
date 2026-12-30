package io.github.nanamimanatsu.mceft.motion;

import java.util.function.DoublePredicate;

/** One actor, one authoritative 50 ms tick. All geometry is supplied by the world adapter. */
public final class MotionBody {
    public static final double STEP = .166;
    static final double DT = .05;
    private static final double MIN_WALK = .1;
    private static final double[] ICONS = {0, STEP, .332, .498, .664, .830, 1};

    public record Move(double forward, double right, double height, double lean, boolean sprint, boolean prone) {}
    public record State(double height, double lean, double stamina, double capacity, double walkSpeed,
                        boolean sprint, boolean obstructed, boolean stopped,
                        double targetHeight, double targetLean, double selectedPace, boolean prone, Prone.Denied denied) {
        public int icon() { return MotionBody.icon(height); }
    }

    public static int icon(double height) {
        int best = 0;
        for (int i = 1; i < ICONS.length; i++) {
            if (Math.abs(ICONS[i] - height) < Math.abs(ICONS[best] - height)) best = i;
        }
        return best;
    }

    private final Stride stride = new Stride();
    // 1 requests the maximum. Temporary restrictions, even zero, never erase a selected slower pace.
    private double pace = 1, savedPace, stamina, recoveryWait, rapidCost;
    private double height = 1, target = 1, memory = 1;
    private double lean, leanTarget;
    private boolean sprint, starting, remember, blockedRise;
    private int sinceSprint = 41, fineDirection;
    private boolean prone;
    private double preProne;
    private Prone.Denied denied = Prone.Denied.NONE;

    public boolean prone() { return prone; }
    public double height() { return height; }
    public double stamina() { return stamina; }
    public boolean sprinting() { return sprint; }
    public boolean preparingSprint() { return starting; }
    public double lean() { return lean; }

    void center() { leanTarget = 0; }

    void slide() {
        endSprint();
        stride.stop();
        target = lean = leanTarget = 0;
        remember = false;
    }

    void pay(Carry carry, double cost) {
        if (cost > 0) spend(cost, .1, carry);
    }

    public MotionBody(Carry carry, double initialStamina) {
        if (!Double.isFinite(initialStamina)) throw new IllegalArgumentException("Invalid stamina");
        stamina = Math.clamp(initialStamina, 0, carry.capacity());
    }

    /** While disconnected the body rests in place. Never replay a held button or a turn on login. */
    void rest(Carry carry, int ticks) {
        if (ticks < 0) throw new IllegalArgumentException("Negative rest");
        stopInPlace();
        for (int i = 0; i < ticks; i++) {
            advance(carry, MotionInput.STOP, ignored -> false);
            finish(carry, 0, 0);
        }
    }

    private void stopInPlace() {
        stride.stop();
        endSprint();
        target = height;
        fineDirection = 0;
        remember = false;
        lean = leanTarget = 0;
    }

    private double effectivePace(Carry carry) { return Math.min(pace, carry.walkLimit()); }

    static final double PACE_SCALE = 6.4;

    // Project conversion to blocks/s at the current pace, posture and load.
    double groundSpeed(Carry carry) {
        return PACE_SCALE * (sprint ? carry.walkLimit() + carry.sprintBonus() : effectivePace(carry) * (.54 + .46 * height));
    }

    /** Output is local displacement in blocks, before collisions. Call finish with actual contact. */
    public Move advance(Carry carry, MotionInput input, DoublePredicate fits) {
        return advance(carry, input, fits, Prone.Access.OPEN);
    }

    public Move advance(Carry carry, MotionInput input, DoublePredicate fits, Prone.Access access) {
        denied = Prone.Denied.NONE;
        stamina = Math.min(stamina, carry.capacity());
        if (sinceSprint < 41) sinceSprint++;
        blockedRise = false;
        if (input.fineLean() == 0 || sprint || starting || prone && input.forward() != 0) fineDirection = 0;
        if (input.blocked()) stopInPlace();
        if (input.forward() <= 0 || carry.overloaded() || stamina <= 0) endSprint();
        for (var action : input.actions()) {
            if (prone) {
                switch (action) {
                    case PRONE, JUMP -> rise(preProne, fits);
                    case LEFT, RIGHT, HOLD_LEFT, HOLD_RIGHT, RELEASE_LEFT, RELEASE_RIGHT -> {
                        if (input.forward() == 0 && input.right() == 0) tilt(action);
                    }
                    case CROUCH, LOWER, RAISE -> rise(0, fits);
                    default -> { }
                }
                continue;
            }
            switch (action) {
                case JUMP -> request(1, false, fits);
                case PRONE -> {
                    denied = access.entry();
                    if (denied == Prone.Denied.NONE) {
                        preProne = height;
                        endSprint();
                        stride.stop();
                        prone = true;
                        remember = false;
                        target = height = lean = leanTarget = 0;
                    }
                }
                case FASTER, SLOWER -> {
                    if (sprint || starting) break;
                    savedPace = 0;
                    double change = action == MotionInput.Action.FASTER ? .05 : -.05;
                    if (carry.walkLimit() > MIN_WALK) {
                        double next = Math.max(MIN_WALK, effectivePace(carry) + change);
                        pace = next >= carry.walkLimit() - 1e-9 ? 1 : next;
                    }
                }
                case WALK -> {
                    if (sprint || starting) break;
                    if (savedPace > 0) {
                        pace = savedPace;
                        savedPace = 0;
                    } else {
                        savedPace = pace;
                        pace = MIN_WALK;
                    }
                }
                case SPRINT -> {
                    if (starting || sprint) {
                        endSprint();
                    } else if (input.forward() > 0 && !carry.overloaded() && stamina > 15 && sinceSprint >= 8) {
                        starting = request(1, false, fits);
                        if (starting) lean = leanTarget = 0;
                    }
                }
                case CROUCH -> {
                    endSprint();
                    double next = Math.abs(height - memory) > 1e-6 ? memory : height >= .5 ? 0 : 1;
                    request(next, false, fits);
                }
                case LOWER, RAISE -> {
                    boolean down = action == MotionInput.Action.LOWER;
                    if (sprint || starting) {
                        if (down) {
                            endSprint();
                            request(0, false, fits);
                        }
                    } else {
                        double next = Math.clamp(target + (down ? -STEP : STEP), 0, carry.overloaded() ? .9 : 1);
                        request(next, true, fits);
                    }
                }
                case LEFT, RIGHT, HOLD_LEFT, HOLD_RIGHT, RELEASE_LEFT, RELEASE_RIGHT -> {
                    if (!sprint && !starting) tilt(action);
                }
            }
        }
        if (prone) {
            if (input.forward() != 0 || input.right() != 0) lean = leanTarget = 0;
            else adjustLean(input);
            if (!access.health().crawl()) {
                if (input.forward() != 0 || input.right() != 0) denied = Prone.Denied.CRAWL;
                stride.stop();
            } else {
                // Project scale pending animation calibration: one block/s with the normal unloaded gait.
                stride.update(input, effectivePace(carry) * 1.6 * DT, carry.inertia(), false);
            }
            return new Move(stride.forward, stride.right, 0, lean, false, true);
        }
        if (carry.overloaded()) target = Math.min(.9, target);
        if (target > height && !fits.test(target)) {
            starting = false;
            blockedRise = true;
            target = height;
        }
        double before = height;
        height = toward(height, target, STEP);
        if (remember) memory = height;
        if (height > before) {
            spend((height - before) / STEP * (1.1 + 1.9 * carry.load()), .1, carry);
        }
        if (starting && height == 1) {
            starting = false;
            if (stamina > 15) {
                rapidCost = sinceSprint <= 40 ? Math.min(5, rapidCost + .5) : 0;
                sinceSprint = 0;
                sprint = true;
                if (rapidCost > 0) spend(rapidCost, 1, carry);
            }
        }
        if (!sprint && !starting) adjustLean(input);
        stride.update(input, groundSpeed(carry) * DT, carry.inertia(), !sprint);
        return new Move(stride.forward, stride.right, height, lean, sprint, false);
    }

    private void tilt(MotionInput.Action action) {
        switch (action) {
            case HOLD_LEFT, HOLD_RIGHT -> leanTarget = action == MotionInput.Action.HOLD_LEFT ? -1 : 1;
            case RELEASE_LEFT -> { if (leanTarget < 0) leanTarget = 0; }
            case RELEASE_RIGHT -> { if (leanTarget > 0) leanTarget = 0; }
            case LEFT, RIGHT -> {
                int sign = action == MotionInput.Action.LEFT ? -1 : 1;
                leanTarget = leanTarget * sign > 0 ? 0 : sign;
            }
            default -> throw new IllegalArgumentException("Not a lean request");
        }
    }

    private void adjustLean(MotionInput input) {
        // The first input (including a reversal) moves one notch. Held fine lean
        // advances at most three notches per simulation tick, regardless of frame rate.
        int sign = input.fineLean();
        if (sign != 0) {
            // On reversal discard the invisible part blocked by a wall. Otherwise the
            // gap limit can lock both directions until the player moves away.
            if ((leanTarget - lean) * sign < 0 && Math.abs(leanTarget) > Math.abs(lean))
                leanTarget = lean;
            int steps = fineDirection == sign ? 3 : 1;
            for (int i = 0; i < steps && Math.abs(leanTarget - lean) < .2 - 1e-9; i++)
                leanTarget = Math.clamp(Math.round(leanTarget * 50) + sign, -50, 50) / 50.0;
        }
        fineDirection = sign;
        lean = toward(lean, leanTarget, .25);
    }

    private void rise(double wanted, DoublePredicate fits) {
        double next = fits.test(wanted) ? wanted : 0;
        if (next == 0 && !fits.test(0)) {
            denied = Prone.Denied.RISE;
            blockedRise = true;
            return;
        }
        prone = false;
        lean = leanTarget = 0;
        stride.stop();
        target = next;
    }

    private boolean request(double next, boolean save, DoublePredicate fits) {
        if (next > height && !fits.test(next)) {
            blockedRise = true;
            return false;
        }
        target = next;
        remember = save;
        return true;
    }

    private void endSprint() {
        if (sprint) {
            pace = 1;
            savedPace = 0;
        }
        sprint = starting = false;
    }

    public State finish(Carry carry, double distance, double allowedLean) {
        return finish(carry, distance, allowedLean, false);
    }

    public State finish(Carry carry, double distance, double allowedLean, boolean committed) {
        lean = Math.copySign(Math.min(Math.abs(lean), Math.abs(allowedLean)), lean);
        boolean moving = distance > 1e-5;
        double cost = committed ? 0 : sprint ? 4 * (1 + carry.load()) : moving ? (prone ? 1 : carry.walkingCost(height)) : 0;
        if (cost > 0) {
            spend(cost * DT, sprint ? 1 : .1, carry);
        } else if (committed || recoveryWait > 0) {
            recoveryWait = Math.max(0, recoveryWait - DT);
        } else {
            double rate = prone ? carry.recovery(1) * 1.45 : carry.recovery(height);
            if (carry.overloaded()) rate = Math.min(rate, prone ? 3 : height < .6 ? 2 : 0);
            stamina = Math.min(carry.capacity(), stamina + rate * DT);
        }
        if (stamina <= 0) endSprint();
        return new State(height, lean, stamina, carry.capacity(), effectivePace(carry), sprint, blockedRise, !moving,
                target, leanTarget, Math.min(pace, carry.walkBase()), prone, denied);
    }

    private void spend(double cost, double delay, Carry carry) {
        recoveryWait = Math.max(recoveryWait, delay + 1 - stamina / carry.capacity());
        stamina = Math.max(0, stamina - cost);
    }

    private static double toward(double value, double target, double step) {
        return Math.abs(target - value) <= step ? target : value + Math.copySign(step, target - value);
    }

    /** Reversals withhold the opposed direction, never the entire following tick. */
    private static final class Stride {
        private final WalkResponse walk = new WalkResponse();
        private int oldForward, oldRight, beforeF, beforeR;
        private double brake;
        private boolean special;
        double forward, right;

        void stop() {
            forward = right = brake = 0;
            oldForward = oldRight = 0;
            special = false;
            walk.reset(0, 0);
        }

        void update(MotionInput keys, double distance, double inertia, boolean walking) {
            int f = keys.forward(), r = keys.right();
            if (f == 0 && r == 0 || brake > 0 && beforeF * f + beforeR * r >= 0) {
                brake = 0;
            } else if (oldForward * f + oldRight * r < 0 && brake == 0) {
                beforeF = oldForward;
                beforeR = oldRight;
                brake = .035 + .090 * inertia;
                // A sprint exit or a crawl keeps its existing full-step stop.
                if (special || !walking) brake = Math.ceil(brake / DT) * DT;
                walk.reset(0, 0);
                forward = right = 0;
            }
            boolean changed = f != oldForward || r != oldRight;
            oldForward = f;
            oldRight = r;
            special = !walking;
            double seconds = DT - brake;
            brake = Math.max(0, brake - DT);
            if (seconds <= 1e-9) return;
            if (walking) {
                walk.advance(f, r, changed, distance, inertia, seconds);
                forward = walk.forward;
                right = walk.right;
                return;
            }
            double scale = distance / Math.max(1, Math.hypot(f, r));
            double df = f * scale - forward, dr = r * scale - right;
            double gain = Math.min(1, (.095 - .06 * inertia) / Math.max(1e-8, Math.hypot(df, dr)));
            forward += df * gain;
            right += dr * gain;
            walk.reset(forward, right);
        }
    }
}
