package io.github.nanamimanatsu.mceft.audio.step;

/** One server-side visit. Travel between grounded samples approximates contact until animations supply it. */
public final class StepCadence {
    // Ground friction can take five ticks to fall below the motion threshold before the idle check.
    private static final long STOP_WINDOW_MS = 500;
    private static final double RUN_SPEED = 3.5;

    public enum Posture { UPRIGHT, CROUCHED, PRONE, EXCLUDED }
    public enum Drive { UNKNOWN, HELD, RELEASED }

    public record Sample(double x, double y, double z, float yaw, boolean grounded, boolean sprint,
                         Posture posture, Drive drive, float aimYaw, boolean jumping) {
        public Sample {
            java.util.Objects.requireNonNull(posture);
            java.util.Objects.requireNonNull(drive);
        }

        public Sample(double x, double y, double z, float yaw, boolean grounded, boolean sprint,
                      Posture posture, Drive drive) {
            this(x, y, z, yaw, grounded, sprint, posture, drive, yaw, false);
        }

        public Sample(double x, double y, double z, float yaw, boolean grounded, boolean sprint, Posture posture) {
            this(x, y, z, yaw, grounded, sprint, posture, Drive.UNKNOWN);
        }

        public Sample(double x, double y, double z, float yaw, boolean grounded, boolean sprint,
                      boolean crouch, boolean excluded) {
            this(x, y, z, yaw, grounded, sprint,
                    excluded ? Posture.EXCLUDED : crouch ? Posture.CROUCHED : Posture.UPRIGHT);
        }
    }

    private Sample previous;
    private long lastMs = -1, lastContact = -1000, lastMovement, lastTurn = -1000, lastRun = -1000;
    private double travel, turn, peakY, lastDistance;
    private boolean running;

    public Gait advance(long ms, Sample sample) {
        if (ms < 0 || !Double.isFinite(sample.x) || !Double.isFinite(sample.y)
                || !Double.isFinite(sample.z) || !Float.isFinite(sample.yaw) || !Float.isFinite(sample.aimYaw)) {
            throw new IllegalArgumentException("Invalid foot position");
        }
        if (ms <= lastMs) return null;
        var old = previous;
        long dt = ms - lastMs;
        previous = sample;
        lastMs = ms;
        boolean prone = sample.posture == Posture.PRONE;
        boolean upright = sample.posture == Posture.UPRIGHT;
        if (sample.posture == Posture.EXCLUDED || old == null || old.posture == Posture.EXCLUDED
                || prone != (old.posture == Posture.PRONE) || dt > 350
                || Math.abs(sample.y - old.y) > 2 || Math.hypot(sample.x - old.x, sample.z - old.z) > 1.25) {
            clear(sample.y);
            return null;
        }
        if (!sample.grounded) {
            peakY = Math.max(peakY, sample.y);
            travel = turn = 0;
            running = false;
            // Only a committed, rising takeoff. A windup, vault or step off a ledge is silent.
            return old.grounded && sample.jumping && sample.y > old.y ? impact(ms, Gait.JUMP) : null;
        }
        if (!old.grounded) {
            double drop = peakY - sample.y;
            clear(sample.y);
            return old.jumping || drop + 1e-6 >= .30 ? impact(ms, Gait.LAND) : null;
        }
        peakY = sample.y;
        double horizontal = Math.hypot(sample.x - old.x, sample.z - old.z);
        if (horizontal < .012) {
            if (ms - lastMovement >= 140) {
                boolean stop = running && upright && ms - lastRun <= STOP_WINDOW_MS;
                running = false;
                travel = 0;
                if (stop) return contact(ms, Gait.STOP);
                // The controlled body has already followed the aim by the excess over 45°.
                // Compare against its previous heading. Free look never changes aimYaw.
                double change = Math.IEEEremainder(sample.yaw - old.yaw, 360);
                turn = sample.drive == Drive.UNKNOWN ? turn + change
                        : Math.IEEEremainder(sample.aimYaw - old.yaw, 360);
                if (!prone && Math.abs(turn) > 45.0001 && Math.abs(change) > .0001) {
                    turn = 0;
                    if (ms - lastTurn >= 500 && ms - lastContact >= 135) {
                        lastTurn = ms;
                        return contact(ms, Gait.TURN);
                    }
                }
            }
            return null;
        }
        lastMovement = ms;
        boolean sprinting = sample.sprint && upright && horizontal * 1000 / dt > RUN_SPEED;
        if (sprinting) lastRun = ms;
        // The first braking tick can still exceed the running threshold. Prefer the actual
        // movement intent where available. Vanilla trials can only estimate it from friction.
        boolean slowing = switch (sample.drive) {
            case HELD -> false;
            case RELEASED -> horizontal < lastDistance;
            case UNKNOWN -> horizontal < lastDistance * .85;
        };
        running = sprinting || running && upright && ms - lastRun <= STOP_WINDOW_MS && slowing;
        lastDistance = horizontal;
        turn = 0;
        if (running && !sprinting) return null;
        travel += horizontal;
        // One metre per pull is a trial value until a crawl animation supplies contacts.
        double stride = prone ? 1 : !upright ? .95 : sprinting ? 1.6 : 1.35;
        if (travel < stride || ms - lastContact < 135) return null;
        travel %= stride;
        return contact(ms, prone ? Gait.CRAWL : !upright ? Gait.CROUCH : sprinting ? Gait.RUN : Gait.WALK);
    }

    private void clear(double y) {
        peakY = y;
        travel = turn = 0;
        running = false;
    }

    private Gait contact(long ms, Gait gait) {
        if (ms - lastContact < 135) return null;
        return impact(ms, gait);
    }

    // A step immediately before a jump must not swallow takeoff or a low-ceiling landing.
    private Gait impact(long ms, Gait gait) {
        lastContact = ms;
        return gait;
    }
}
