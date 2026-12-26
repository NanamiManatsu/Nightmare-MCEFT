package io.github.nanamimanatsu.mceft.audio.step;

/** One server-side visit. Travel between grounded samples approximates contact until animations supply it. */
public final class StepCadence {
    // Ground friction can take five ticks to fall below the motion threshold before the idle check.
    private static final long STOP_WINDOW_MS = 500;
    private static final double RUN_SPEED = 3.5;

    public record Sample(double x, double y, double z, float yaw, boolean grounded, boolean sprint,
                         boolean crouch, boolean excluded) {}

    private Sample previous;
    private long lastMs = -1, lastContact = -1000, lastMovement, lastTurn = -1000, lastRun = -1000;
    private double travel, turn, peakY, lastDistance;
    private boolean running;

    public Gait advance(long ms, Sample sample) {
        if (ms < 0 || !Double.isFinite(sample.x) || !Double.isFinite(sample.y)
                || !Double.isFinite(sample.z) || !Float.isFinite(sample.yaw)) {
            throw new IllegalArgumentException("Invalid foot position");
        }
        if (ms <= lastMs) return null;
        var old = previous;
        long dt = ms - lastMs;
        previous = sample;
        lastMs = ms;
        if (sample.excluded || old == null || old.excluded || dt > 350
                || Math.abs(sample.y - old.y) > 2 || Math.hypot(sample.x - old.x, sample.z - old.z) > 1.25) {
            clear(sample.y);
            return null;
        }
        if (!sample.grounded) {
            peakY = Math.max(peakY, sample.y);
            travel = turn = 0;
            running = false;
            return null;
        }
        if (!old.grounded) {
            double drop = peakY - sample.y;
            clear(sample.y);
            return drop >= .65 ? contact(ms, Gait.LAND) : null;
        }
        peakY = sample.y;
        double horizontal = Math.hypot(sample.x - old.x, sample.z - old.z);
        if (horizontal < .012) {
            if (ms - lastMovement >= 140) {
                boolean stop = running && !sample.crouch && ms - lastRun <= STOP_WINDOW_MS;
                running = false;
                travel = 0;
                if (stop) return contact(ms, Gait.STOP);
                turn += Math.IEEEremainder(sample.yaw - old.yaw, 360);
                if (Math.abs(turn) >= 100) {
                    turn = 0;
                    if (!sample.crouch && ms - lastTurn >= 500) {
                        lastTurn = ms;
                        return contact(ms, Gait.TURN);
                    }
                }
            }
            return null;
        }
        lastMovement = ms;
        boolean sprinting = sample.sprint && !sample.crouch && horizontal * 1000 / dt > RUN_SPEED;
        if (sprinting) lastRun = ms;
        // Retain the stop only through a slowing glide. A walking pace or renewed input cancels it.
        running = sprinting || running && !sample.crouch && ms - lastRun <= STOP_WINDOW_MS
                && horizontal * 1000 / Math.max(50, dt) <= RUN_SPEED && horizontal < lastDistance * .85;
        lastDistance = horizontal;
        turn = 0;
        if (running && !sprinting) return null;
        travel += horizontal;
        double stride = sample.crouch ? .95 : sprinting ? 1.6 : 1.35;
        if (travel < stride || ms - lastContact < 135) return null;
        travel %= stride;
        return contact(ms, sample.crouch ? Gait.CROUCH : sprinting ? Gait.RUN : Gait.WALK);
    }

    private void clear(double y) {
        peakY = y;
        travel = turn = 0;
        running = false;
    }

    private Gait contact(long ms, Gait gait) {
        if (ms - lastContact < 135) return null;
        lastContact = ms;
        return gait;
    }
}
