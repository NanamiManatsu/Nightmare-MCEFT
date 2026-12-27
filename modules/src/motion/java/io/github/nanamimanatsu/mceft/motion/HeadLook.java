package io.github.nanamimanatsu.mceft.motion;

/** A look offset never changes the player's aim or movement heading. Angles in degrees, time in seconds. */
public final class HeadLook {
    public record Angles(double yaw, double pitch) {}
    private double horizontal, vertical;

    public void reset() { horizontal = vertical = 0; }

    public void turn(double dx, double dy, boolean sprint, double basePitch) {
        if (!Double.isFinite(dx) || !Double.isFinite(dy) || !Double.isFinite(basePitch))
            throw new IllegalArgumentException("Non-finite rotation");
        horizontal = Math.clamp(horizontal + dx, -40, 40);
        vertical = Math.clamp(vertical + dy, -50, sprint && basePitch >= 50 && basePitch <= 90 ? 0 : 20);
    }

    /** The positive vertical correction affects the display only. Never feed it back into the input. */
    public Angles offset() {
        double x = horizontal / 40;
        return new Angles(horizontal, vertical > 0 ? vertical * (1 - x * x) : vertical);
    }

    public void advance(double seconds, boolean held) {
        if (held) return;
        double weight = Math.clamp(15 * duration(seconds), 0, 1);
        horizontal = relax(horizontal, weight);
        vertical = relax(vertical, weight);
    }

    private static double relax(double angle, double weight) {
        return Math.abs(angle) <= .01 ? 0 : angle * (1 - weight);
    }

    private static double duration(double seconds) {
        if (!Double.isFinite(seconds) || seconds < 0) throw new IllegalArgumentException("Invalid interval");
        return seconds;
    }

    public static double shortest(double degrees) {
        if (!Double.isFinite(degrees)) throw new IllegalArgumentException("Invalid heading");
        double wrapped = degrees % 360;
        if (wrapped >= 180) wrapped -= 360;
        if (wrapped < -180) wrapped += 360;
        return wrapped;
    }

    /** Stationary body compensates only the excess above 45 degrees. Moving body turns toward aim. */
    public static double follow(double body, double aim, boolean moving, double seconds) {
        double diff = shortest(aim - body);
        double step;
        if (moving) {
            double ramp = Math.clamp((Math.abs(diff) - 10) / 35, 0, 1);
            step = diff * Math.clamp(5 * duration(seconds) * (1 + ramp), 0, 1);
        } else {
            step = diff - Math.clamp(diff, -45, 45);
        }
        return shortest(body + step);
    }

    /** Convert mouse increments already scaled by Minecraft to the selected profile, with Y down. */
    public static Angles mouse(ControlProfile profile, boolean looking, double x, double y) {
        if (!Double.isFinite(x) || !Double.isFinite(y)) throw new IllegalArgumentException("Invalid mouse sample");
        double scale = profile.sensitivity() / .7;
        String name = looking ? "Look" : "Turn";
        return new Angles(x * scale * axis(profile, name + "X", "MouseXPlus", profile.invertX()),
                y * scale * axis(profile, name + "Y", "MouseYMinus", profile.invertY()));
    }

    private static int axis(ControlProfile profile, String name, String key, boolean inverted) {
        return profile.axes().get(name).value(java.util.Set.of(key)) * (inverted ? -1 : 1);
    }
}
