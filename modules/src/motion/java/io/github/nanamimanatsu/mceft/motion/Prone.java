package io.github.nanamimanatsu.mceft.motion;

/** The server checks head, torso and feet, including the arc between two sampled headings. */
public final class Prone {
    public static final double HEIGHT = .60;
    public static final double HALF_WIDTH = .30;
    public static final double END = .60;

    public enum Denied { NONE, INTERACTION, STATUS, SLOPE, SUPPORT, SPACE, CRAWL, RISE, TURN }
    public record Health(boolean noSprint, boolean noProne, boolean noCrawl, boolean medication,
                         boolean treatingLeg, boolean interacting) {
        public static final Health CLEAR = new Health(false, false, false, false, false, false);
        public boolean crawl() { return !noCrawl && !medication && !treatingLeg; }
    }

    public record Access(Health health, boolean supported, double slope, boolean fits) {
        public static final Access OPEN = new Access(Health.CLEAR, true, 0, true);

        public Denied entry() {
            if (health.interacting) return Denied.INTERACTION;
            if (health.noSprint || health.noProne || health.medication || health.treatingLeg) return Denied.STATUS;
            if (!supported) return Denied.SUPPORT;
            if (!Double.isFinite(slope) || Math.abs(slope) > 30) return Denied.SLOPE;
            return fits ? Denied.NONE : Denied.SPACE;
        }
    }

    /** Coordinates are horizontal offsets from the authoritative player centre in blocks. */
    @FunctionalInterface public interface Space { boolean clear(double x, double z); }

    private Prone() {}

    public static boolean fits(Space space, double x, double z, double yaw) {
        double radians = Math.toRadians(yaw);
        double dx = -Math.sin(radians) * END / 2, dz = Math.cos(radians) * END / 2;
        for (int part = -2; part <= 2; part++) {
            if (!space.clear(x + part * dx, z + part * dz)) return false;
        }
        return true;
    }

    public static double turn(Space space, double from, double target) {
        double delta = HeadLook.shortest(target - from);
        if (delta == 0) return from;
        int count = (int) Math.ceil(Math.abs(delta) / 4);
        for (int i = 1; i <= count; i++) {
            if (!fits(space, 0, 0, from + delta * i / count)) return from + delta * (i - 1) / count;
        }
        return from + delta;
    }

    /** Restrict horizontal intention only. Gravity is never cleared by a blocked attempt. */
    public static double fraction(Space space, double x, double z, double yaw) {
        double distance = Math.hypot(x, z);
        if (!Double.isFinite(distance) || distance > 8) return 0;
        int count = (int) Math.ceil(distance / .05);
        for (int i = 1; i <= count; i++) {
            if (!fits(space, x * i / count, z * i / count, yaw)) return (i - 1.0) / count;
        }
        return 1;
    }
}
