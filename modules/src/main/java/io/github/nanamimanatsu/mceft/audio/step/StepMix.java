package io.github.nanamimanatsu.mceft.audio.step;

/** One contact, including a possible speed crossfade and equipment layer. Percent units on both wires. */
public record StepMix(int primary, int secondary, int gear) {
    public static final StepMix SINGLE = new StepMix(100, 0, 0);
    public static final StepMix POSTURE = new StepMix(70, 0, 0);

    public StepMix {
        if (primary < 0 || primary > 100 || secondary < 0 || secondary > 100 - primary
                || gear < 0 || gear > 100 || primary + secondary == 0)
            throw new IllegalArgumentException("Invalid contact levels");
    }

    private static int percent(double level) {
        return (int) Math.round(Math.clamp(level, 0, 1) * 100);
    }

    static StepMix stride(Gait gait, double pace, double height) {
        if (pace < 0) return SINGLE;
        int gear = percent(gait == Gait.CROUCH || gait == Gait.CRAWL ? Math.min(.3, pace)
                : Math.clamp(.75 * Math.sqrt(height) * pace, .1, .5));
        // RunBlendOptions: silent, walking, brisk. DuckBlendOptions has no brisk bank.
        if (gait == Gait.WALK) {
            int fast = percent((pace - .60) / .41);
            return new StepMix(percent((pace + .20) / .60) - fast, fast, gear);
        }
        if (gait == Gait.CROUCH) return new StepMix(percent((pace + .01) / .21), 0, gear);
        return new StepMix(100, 0, gear);
    }

    static StepMix turn(double degreesPerSecond, double height) {
        double strength = Math.clamp((Math.max(45, degreesPerSecond) - 1) / (360 * (2 - height) - 1), 0, 1);
        return new StepMix(percent(strength), 0, strength > .4 ? percent(strength) : 0);
    }

    static StepMix landing(double metres, boolean jump) {
        double volume = landingVolume(Math.clamp(metres, 0, 1));
        int total = percent(volume);
        // Active jumps always select the first group. For falls, the other two
        // groups have identical samples, so only the first crossfade can change them.
        double t = jump ? 0 : Math.clamp((1 - volume) / .10, 0, 1);
        double fade = t < .5 ? 2 * t * t : 1 - 2 * (1 - t) * (1 - t);
        int soft = (int) Math.round(total * fade);
        return new StepMix(total - soft, soft, 0);
    }

    private static double landingVolume(double height) {
        // Unweighted height keys in metres, value and tangent at each endpoint.
        if (height < .289518) return hermite(height, 0, .05, .512056, .289518, .416166, 1.604388);
        if (height < .35) return hermite(height, .289518, .416166, 1.604388, .35, .596808, 1.756563);
        return hermite(height, .35, .596808, 1.756563, 1, 1, .025909);
    }

    private static double hermite(double h, double x0, double y0, double slope0, double x1, double y1, double slope1) {
        double span = x1 - x0, t = (h - x0) / span, s = 1 - t;
        return s * s * ((1 + 2 * t) * y0 + t * span * slope0)
                + t * t * ((1 + 2 * s) * y1 - s * span * slope1);
    }

    public StepMix on(Surface surface, Gait gait) {
        if (gait == Gait.LAND && secondary > 0 && !surface.softLanding())
            return new StepMix(primary + secondary, 0, 0);
        if (gait == Gait.TURN && gear > 0)
            return new StepMix(primary, 0, (int) Math.round(primary * (surface == Surface.SNOW ? .60 : .45)));
        // This bank has no speed blend parameters and lists one ordinary walking group.
        if (surface == Surface.SWAMP && (gait == Gait.WALK || gait == Gait.CROUCH)) return new StepMix(100, 0, gear);
        return this;
    }
}
