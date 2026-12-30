package io.github.nanamimanatsu.mceft.audio.step;

/** One server-side visit. Travel between grounded samples approximates contact until animations supply it. */
public final class StepCadence {
    // Ground friction can take five ticks to fall below the motion threshold before the idle check.
    private static final long STOP_WINDOW_MS = 500;
    private static final double RUN_SPEED = 3.5;

    public enum Posture { UPRIGHT, CROUCHED, PRONE, EXCLUDED }
    public enum Drive { UNKNOWN, HELD, RELEASED }

    public record Crossing(Gait action, Surface obstacle) {
        public Crossing {
            if (!action.crossing()) throw new IllegalArgumentException("Invalid crossing");
            java.util.Objects.requireNonNull(obstacle);
        }
    }

    public record Sample(double x, double y, double z, float yaw, boolean grounded, boolean sprint,
                         Posture posture, Drive drive, float aimYaw, boolean jumping, double pace, double height,
                         Crossing crossing) {
        public Sample(double x, double y, double z, float yaw, boolean grounded, boolean sprint,
                      Posture posture, Drive drive, float aimYaw, boolean jumping, double pace, double height) {
            this(x, y, z, yaw, grounded, sprint, posture, drive, aimYaw, jumping, pace, height, null);
        }

        public Sample {
            java.util.Objects.requireNonNull(posture);
            java.util.Objects.requireNonNull(drive);
            if (!(pace == -1 || pace >= 0 && pace <= 1) || !(height >= 0 && height <= 1))
                throw new IllegalArgumentException("Invalid contact posture or pace");
        }

        public Sample(double x, double y, double z, float yaw, boolean grounded, boolean sprint,
                      Posture posture, Drive drive, float aimYaw, boolean jumping) {
            this(x, y, z, yaw, grounded, sprint, posture, drive, aimYaw, jumping, -1, 1);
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
    private long lastLanding = -1000;
    private double travel, turn, peakY, launchY, lastDistance;
    private boolean jumped;
    private boolean running;
    private StepMix mix = StepMix.SINGLE;

    public StepMix mix() { return mix; }

    public Surface surface(Surface support) {
        return previous != null && previous.crossing != null && previous.crossing.action.onObstacle()
                ? previous.crossing.obstacle : support;
    }

    public Gait advance(long ms, Sample sample) {
        if (ms < 0 || !Double.isFinite(sample.x) || !Double.isFinite(sample.y)
                || !Double.isFinite(sample.z) || !Float.isFinite(sample.yaw) || !Float.isFinite(sample.aimYaw)) {
            throw new IllegalArgumentException("Invalid foot position");
        }
        mix = StepMix.SINGLE;
        if (ms <= lastMs) return null;
        var old = previous;
        long dt = ms - lastMs;
        previous = sample;
        lastMs = ms;
        boolean prone = sample.posture == Posture.PRONE;
        boolean upright = sample.posture == Posture.UPRIGHT;
        if (sample.posture == Posture.EXCLUDED || old == null || old.posture == Posture.EXCLUDED
                || dt > 350
                || Math.abs(sample.y - old.y) > 2 || Math.hypot(sample.x - old.x, sample.z - old.z) > 1.25) {
            clear(sample.y);
            return null;
        }
        if (sample.crossing != null) {
            var cue = sample.crossing.action;
            if (cue.ending()) {
                // Consume this touchdown instead of also generating a fall / jump landing.
                clear(sample.y);
                if (!sample.grounded) return null;
                lastLanding = ms;
            } else {
                peakY = Math.max(peakY, sample.y);
                travel = turn = 0;
                running = jumped = false;
            }
            mix = cue.crossingMix();
            return impact(ms, cue);
        }
        if (prone != (old.posture == Posture.PRONE)) {
            clear(sample.y);
            if (!old.grounded || !sample.grounded || old.pace < 0 || sample.pace < 0) return null;
            mix = StepMix.POSTURE;
            return impact(ms, prone && old.sprint ? Gait.PRONE_DROP : Gait.GEAR_SHIFT);
        }
        if (!sample.grounded) {
            if (old.grounded) {
                launchY = old.y;
                jumped = sample.jumping && sample.y > old.y;
            }
            peakY = Math.max(peakY, sample.y);
            travel = turn = 0;
            running = false;
            // Only a committed, rising takeoff. A windup, vault or step off a ledge is silent.
            return old.grounded && jumped ? impact(ms, Gait.JUMP) : null;
        }
        if (!old.grounded) {
            boolean jump = jumped;
            double height = Math.max(peakY - sample.y, jump ? peakY - launchY : 0);
            clear(sample.y);
            if (!jump && height + 1e-6 < .30 || ms - lastLanding < 500) return null;
            lastLanding = ms;
            mix = StepMix.landing(height, jump);
            return impact(ms, Gait.LAND);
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
                        if (sample.pace >= 0) mix = StepMix.turn(Math.abs(change) * 1000 / dt, sample.height);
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
        Gait gait = prone ? Gait.CRAWL : !upright ? Gait.CROUCH : sprinting ? Gait.RUN : Gait.WALK;
        mix = StepMix.stride(gait, sample.pace, sample.height);
        return contact(ms, gait);
    }

    private void clear(double y) {
        peakY = y;
        jumped = false;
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
