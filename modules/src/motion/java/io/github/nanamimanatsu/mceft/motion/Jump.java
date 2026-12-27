package io.github.nanamimanatsu.mceft.motion;

/** The horizontal input is last tick's actual blocks/s. Use the sample tangents, not a linear ramp. */
public final class Jump {
    private Jump() {}

    public static boolean mayLaunch(double posture) { return posture > .6; }

    public static double velocity(double speed, Carry carry) {
        if (!Double.isFinite(speed) || speed < 0) throw new IllegalArgumentException("Invalid movement");
        double up = speed < 1.9 ? curve(speed / 1.9, 2.7, 4, .718758 * 1.9)
                : speed <= 4 ? 4 : curve(Math.min(1, (speed - 4) / 2), 4, 3.5, -.44531873 * 2);
        return up * (1 - .34 * carry.load()) * (1 + .004 * Math.min(50, carry.strength()));
    }

    private static double curve(double t, double a, double b, double startSlope) {
        return a + (b - a) * t * t * (3 - 2 * t) + startSlope * t * (1 - t) * (1 - t);
    }

    public static int windup(double speed) {
        // Infinite incoming tangent at 0.30. The tiny negative tail never advances simulation time.
        return speed < .30 ? 6 : 0;
    }
}
