package io.github.nanamimanatsu.mceft.motion;

import io.github.nanamimanatsu.mceft.audio.step.Gait;

import java.util.List;

/** One server-owned press stream and one physical action per actor. Advance once, then report contact. */
public final class Traversal {
    public static final int JUMP_RELEASE_MS = 600;
    // Reserve a short press for jumping onto a block before committing a held climb.
    private static final int LEDGE_HOLD_TICKS = 4;
    public static final int LANDING_TICKS = 8;
    static final double LANDING_FACTOR = .70;
    // Baseline without a perk modifier. The HUD always receives the current limit with the value.
    private static final double HANDS_CAPACITY = 80, HANDS_RESTORATION = 2.1;
    public enum Phase { FREE, WINDUP, JUMP, VAULT, CLIMB, FALL }
    public enum Reject { NONE, LONG_PRESS, AIR, HEALTH, STAMINA, OBSTRUCTED, CANCELLED }
    public record Health(boolean medicating, boolean treatingLeg, boolean noJump,
                         boolean noCrossing, int injuredLegs, int freeHands) {
        public static final Health NORMAL = new Health(false, false, false, false, 0, 2);
        public Health {
            if (injuredLegs < 0 || injuredLegs > 2 || freeHands < 0 || freeHands > 2)
                throw new IllegalArgumentException("Invalid limb count");
        }
        boolean jump() { return !medicating && !treatingLeg && !noJump; }
    }
    public record State(Phase phase, Reject reject, long id, int prepared, int jumps, int vaults, int climbs,
                        int landings, int interrupted, int injuredDamage, int slowTicks, double hands, double handsCapacity) {}
    public record Step(MotionInput controls, Phase phase, double speedFactor, double forward, double up) {
        public boolean crossing() { return phase == Phase.VAULT || phase == Phase.CLIMB; }
    }

    private Phase phase = Phase.FREE;
    private Reject reject = Reject.NONE;
    private long seen, pending, id;
    private int heldTicks;
    private int prepared, jumps, vaults, climbs, landings, interrupted, injuredDamage;
    private int slowTicks, waitTicks, index, armWait;
    private double hands = HANDS_CAPACITY, speed;
    private Jump.Flight flight;
    private boolean airborne;
    private Crossing.Plan plan;
    private Crossing.Space path;
    private boolean sprintVault;
    private Gait crossingCue;

    /** Cleared before each physics tick. Assigned only after that movement succeeds. */
    Gait crossingCue() { return crossingCue; }

    /** New connection, same body. An uncommitted press cannot survive the change of input owner. */
    public void resetInput() {
        seen = pending = 0;
        if (phase == Phase.WINDUP) cancel(Reject.CANCELLED);
    }

    public State state() {
        return new State(phase, reject, id, prepared, jumps, vaults, climbs, landings, interrupted,
                injuredDamage, slowTicks, hands, HANDS_CAPACITY);
    }

    public Step advance(MotionInput keys, MotionBody body, Carry carry, Health health, boolean floor,
                        double horizontalSpeed, Crossing.Space space) {
        crossingCue = null;
        double factor = slowTicks == 0 ? 1 : LANDING_FACTOR;
        if (slowTicks > 0) slowTicks--;
        if (armWait > 0) armWait--;
        else hands = Math.min(HANDS_CAPACITY, hands + HANDS_RESTORATION / 20);
        if (keys.blocked()) {
            pending = 0;
            if (phase == Phase.WINDUP) cancel(Reject.CANCELLED);
        }
        if (phase != Phase.FREE) {
            for (var e : keys.space()) seen = Math.max(seen, e.id());
            if (phase == Phase.WINDUP) {
                if (!floor) cancel(Reject.AIR);
                else if (!health.jump()) cancel(Reject.HEALTH);
                else if (!eligible(body, carry)) cancel(Reject.STAMINA);
                else if (--waitTicks == 0) takeOff(body, carry, health);
            }
            return committed(keys, body);
        }
        boolean rise = false;
        for (var edge : keys.space()) {
            if (phase != Phase.FREE || rise) {
                seen = Math.max(seen, edge.id());
                continue;
            }
            if (edge.phase() == MotionInput.Phase.CANCEL) {
                if (pending <= edge.id()) pending = 0;
                seen = Math.max(seen, edge.id());
            } else if (edge.phase() == MotionInput.Phase.DOWN) {
                if (edge.id() <= seen) continue;
                pending = seen = edge.id();
                heldTicks = 0;
                reject = Reject.NONE;
            } else if (pending == edge.id()) {
                // Recheck even when release is delivered within the same server sample as the press.
                if (cross(keys, body, carry, health, floor, space, horizontalSpeed,
                        heldTicks <= LEDGE_HOLD_TICKS && edge.millis() <= LEDGE_HOLD_TICKS * 50L)) break;
                id = pending;
                pending = 0;
                if (edge.millis() > JUMP_RELEASE_MS) reject = Reject.LONG_PRESS;
                else if (body.prone() || !Jump.mayLaunch(body.height())) rise = true;
                else if (!floor) reject = Reject.AIR;
                else if (!health.jump()) reject = Reject.HEALTH;
                else if (!eligible(body, carry)) reject = Reject.STAMINA;
                else {
                    speed = horizontalSpeed;
                    waitTicks = Jump.windup(speed);
                    prepared++;
                    if (waitTicks == 0) takeOff(body, carry, health);
                    else phase = Phase.WINDUP;
                }
            }
        }
        if (pending != 0) {
            cross(keys, body, carry, health, floor, space, horizontalSpeed, heldTicks < LEDGE_HOLD_TICKS);
            if (heldTicks <= LEDGE_HOLD_TICKS) heldTicks++;
        }
        if (phase != Phase.FREE) return committed(keys, body);
        var control = rise ? new MotionInput(keys.forward(), keys.right(), false, List.of(MotionInput.Action.JUMP)) : keys;
        return new Step(control, Phase.FREE, factor, 0, 0);
    }

    private static boolean eligible(MotionBody body, Carry carry) {
        return Math.min(body.stamina(), carry.capacity()) > 15 && !carry.overloaded();
    }

    private boolean cross(MotionInput keys, MotionBody body, Carry carry, Health health, boolean floor,
                          Crossing.Space space, double speed, boolean shortPress) {
        if (keys.forward() <= 0 || !floor || body.prone() || !eligible(body, carry)
                || health.noCrossing || health.medicating || health.treatingLeg) return false;
        var candidate = Crossing.choose(space, carry, body.height() < .6, body.sprinting(),
                health.freeHands, hands, shortPress && health.jump() && Jump.mayLaunch(body.height())
                        && Jump.clearsBlock(speed, carry));
        if (candidate == null) return false;
        path = space;
        plan = candidate;
        sprintVault = !plan.climb() && body.sprinting();
        id = pending;
        pending = 0;
        index = 0;
        body.pay(carry, plan.legsCost());
        hands = Math.max(0, hands - plan.handsCost());
        if (plan.handsCost() > 0) armWait = 2;
        if (plan.climb()) {
            climbs++;
            phase = Phase.CLIMB;
        } else {
            vaults++;
            phase = Phase.VAULT;
        }
        return true;
    }

    private void takeOff(MotionBody body, Carry carry, Health health) {
        phase = Phase.JUMP;
        flight = new Jump.Flight(speed, carry);
        body.pay(carry, carry.jumpCost(health.injuredLegs > 0));
        jumps++;
    }

    private void cancel(Reject reason) {
        reject = reason;
        interrupted++;
        phase = Phase.FREE;
    }

    private Step committed(MotionInput keys, MotionBody body) {
        if (phase == Phase.JUMP) {
            double dy = flight.advance();
            // Keep a running stride ready for touchdown. Its ground displacement is not added
            // to the jump. Only a sprint already active at takeoff may survive, never a new one.
            var controls = body.sprinting() && keys.forward() > 0 ? keys.held() : MotionInput.STOP;
            for (var action : keys.actions()) {
                switch (action) {
                    case SPRINT, CROUCH, LOWER, PRONE -> controls = MotionInput.STOP;
                    default -> { }
                }
            }
            return new Step(controls, phase, 0, 0, dy);
        }
        if (phase == Phase.CLIMB || phase == Phase.VAULT) {
            var from = plan.path().get(index);
            var to = plan.path().get(++index);
            if (path.supported(plan.path().getLast()) && path.clear(from, to)) {
                return new Step(MotionInput.STOP, phase, 0, to.forward() - from.forward(), to.up() - from.up());
            }
            abortPath();
        }
        return new Step(MotionInput.STOP, phase, 0, 0, 0);
    }

    private Gait crossingBeat(boolean floor) {
        var points = plan.path();
        if (index == points.size() - 1) {
            if (!floor) return null;
            return plan.climb() ? Gait.CLIMB_END : sprintVault ? Gait.SPRINT_VAULT_END : Gait.VAULT_END;
        }
        if (index == 1)
            return plan.climb() ? Gait.CLIMB_START : sprintVault ? Gait.SPRINT_VAULT_START : Gait.VAULT_START;
        if (plan.hands() == 0) return null;
        // The current path rises, goes across, then descends. Use actual path
        // transitions so a slower, loaded crossing cannot get ahead of its hands.
        var here = points.get(index);
        if (here.forward() == 0 && points.get(index + 1).forward() > 0)
            return plan.climb() ? Gait.CLIMB_GRAB : sprintVault ? Gait.SPRINT_VAULT_GRAB : Gait.VAULT_GRAB;
        double halfway = points.getLast().forward() / 2;
        if (points.get(index - 1).forward() < halfway && here.forward() >= halfway)
            return plan.climb() ? Gait.CLIMB_SLIDE : sprintVault ? Gait.SPRINT_VAULT_SLIDE : Gait.VAULT_SLIDE;
        return null;
    }

    private void abortPath() {
        interrupted++;
        reject = Reject.OBSTRUCTED;
        phase = Phase.FALL;
        plan = null;
        path = null;
    }

    /** floor is actual support after moving. Do not infer landing from a target point or a timer. */
    public void contact(boolean floor, boolean ceiling, boolean blockedPath, Health health) {
        if (!floor) airborne = true;
        if (phase == Phase.JUMP) {
            if (ceiling) flight.hitCeiling();
            if (floor && (airborne || ceiling || flight.descending())) {
                if (airborne) {
                    landings++;
                    injuredDamage += 3 * health.injuredLegs;
                    slowTicks = LANDING_TICKS;
                } else {
                    reject = Reject.OBSTRUCTED;
                    interrupted++;
                }
                phase = Phase.FREE;
            }
        } else if (phase == Phase.CLIMB || phase == Phase.VAULT) {
            if (blockedPath) {
                abortPath();
            } else {
                crossingCue = crossingBeat(floor);
                if (index == plan.path().size() - 1) {
                    phase = floor ? Phase.FREE : Phase.FALL;
                    path = null;
                    plan = null;
                }
            }
        }
        if (phase == Phase.FALL && floor) phase = Phase.FREE;
        if (floor) airborne = false;
    }
}
