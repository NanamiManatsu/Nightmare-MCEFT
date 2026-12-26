package io.github.nanamimanatsu.mceft.audio.ambient;

/** Times are measured in game seconds since midnight, independently of real-time fades. */
public record DaylightMix(double dawn, double sunriseDuration, double dusk, double sunsetDuration) {
    // Defaults in decimal hours: 5.15, 0.45, 21.15, 1.30.
    public static final DaylightMix DEFAULT = new DaylightMix(18_540, 1_620, 76_140, 4_680);

    public DaylightMix {
        if (!(dawn >= 0 && sunriseDuration > 0 && dawn + sunriseDuration <= dusk
                && sunsetDuration > 0 && dusk + sunsetDuration <= 86_400)) {
            throw new IllegalArgumentException("Invalid day/night blend intervals");
        }
    }

    public float dayFraction(double secondOfDay) {
        if (!(secondOfDay >= 0 && secondOfDay < 86_400)) throw new IllegalArgumentException("Invalid clock");
        double progress = secondOfDay < dusk
                ? (secondOfDay - dawn) / sunriseDuration
                : 1 - (secondOfDay - dusk) / sunsetDuration;
        return (float) Math.clamp(progress, 0, 1);
    }
}
