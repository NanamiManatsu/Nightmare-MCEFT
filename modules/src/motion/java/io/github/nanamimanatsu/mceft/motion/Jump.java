package io.github.nanamimanatsu.mceft.motion;

/** The horizontal input is last tick's actual blocks/s. Use the sample tangents, not a linear ramp. */
public final class Jump {
    private Jump() {}

    public static boolean mayLaunch(double posture) { return posture > .6; }

    private static double base(double speed) {
        if (!Double.isFinite(speed) || speed < 0) throw new IllegalArgumentException("Invalid movement");
        return speed < 1.9 ? curve(speed / 1.9, 2.7, 4, .718758 * 1.9)
                : speed <= 4 ? 4 : curve(Math.min(1, (speed - 4) / 2), 4, 3.5, -.44531873 * 2);
    }

    private static double modifier(Carry carry) {
        return (1 - .34 * carry.load()) * (1 + .004 * Math.min(50, carry.strength()));
    }

    /** Reference velocity, used for the original duration and its skill/load response. */
    public static double velocity(double speed, Carry carry) {
        return base(speed) * modifier(carry);
    }

    // Project mapping: at baseline load, 1.10 blocks standing, 1.18 running, 1.23 walking.
    // Apply the carry factor once to height. Even the best light jump stays below a 1.5 high fence.
    static double height(double speed, Carry carry) {
        return (1.10 + .10 * (base(speed) - 2.7)) * modifier(carry);
    }

    private static double apexTicks(double speed, Carry carry) {
        return Gravity.launch(velocity(speed, carry)) / Gravity.CHANGE;
    }

    // A continuous apex just above the lip is insufficient if both adjacent ticks fall short.
    static boolean clearsBlock(double speed, Carry carry) {
        double ticks = apexTicks(speed, carry);
        double offset = Math.rint(ticks) / ticks - 1;
        return height(speed, carry) * (1 - offset * offset) > 1 + 1e-5;
    }

    /** Fix the apex time first. Scaling just the launch impulse would also prolong airtime. */
    static final class Flight {
        private final double initial;
        private double up, acceleration;

        Flight(double speed, Carry carry) {
            double toApex = apexTicks(speed, carry);
            initial = up = 2 * height(speed, carry) / toApex;
            acceleration = initial / toApex;
        }

        double advance() {
            double dy = up - acceleration / 2;
            up -= acceleration;
            // Below takeoff height, carry the downward momentum into normal free fall.
            if (up <= -initial) acceleration = Gravity.CHANGE;
            return dy;
        }

        boolean descending() { return up <= 0; }

        void hitCeiling() {
            up = Math.min(0, up);
            acceleration = Gravity.CHANGE;
        }
    }

    private static double curve(double t, double a, double b, double startSlope) {
        return a + (b - a) * t * t * (3 - 2 * t) + startSlope * t * (1 - t) * (1 - t);
    }

    public static int windup(double speed) {
        // Infinite incoming tangent at 0.30. The tiny negative tail never advances simulation time.
        return speed < .30 ? 6 : 0;
    }
}
