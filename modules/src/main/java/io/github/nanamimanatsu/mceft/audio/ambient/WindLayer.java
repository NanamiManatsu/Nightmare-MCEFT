package io.github.nanamimanatsu.mceft.audio.ambient;

import java.util.Objects;

/** Three linear wind bus gains. One instance belongs to one environment mix. */
public final class WindLayer {
    public enum Season { TEMPERATE, WINTER, STORM }

    private static final double REFRESH_DELTA_SQUARED = 0.05;
    private final double fadeSeconds;
    private Season season;
    private double lastAcceptedSquared;
    private double remaining;
    private double light, medium, strong;
    private double targetLight, targetMedium, targetStrong;

    public WindLayer(double fadeSeconds) {
        if (!Double.isFinite(fadeSeconds) || fadeSeconds < 0) throw new IllegalArgumentException("Invalid fade time");
        this.fadeSeconds = fadeSeconds;
    }

    /** Supply the length of the wind vector, before clamping or squaring. */
    public void update(double windMagnitude, Season season, double dtSeconds) {
        Objects.requireNonNull(season);
        if (!Double.isFinite(windMagnitude) || windMagnitude < 0) throw new IllegalArgumentException("Invalid wind");
        if (!Double.isFinite(dtSeconds) || dtSeconds < 0) throw new IllegalArgumentException("Invalid time step");

        // Compare squared lengths with the last accepted sample, even when crossing a band.
        double squared = windMagnitude * windMagnitude;
        // While crossfading, defer ordinary refreshes without moving the comparison point.
        if (this.season != season || (remaining == 0
                && Math.abs(squared - lastAcceptedSquared) > REFRESH_DELTA_SQUARED)) {
            double magnitude = Math.clamp(windMagnitude, 0.1, 1.0);
            double multiplier = switch (season) {
                case TEMPERATE -> magnitude <= 0.2 ? 0.60 : magnitude <= 0.4 ? 0.55 : 0.50;
                case WINTER -> 0.55;
                case STORM -> 1.0;
            };
            double gain = Math.max(0.2, magnitude) * multiplier;
            double low = magnitude <= 0.2 ? gain : 0;
            double mid = magnitude > 0.2 && magnitude <= 0.4 ? gain : 0;
            double high = magnitude > 0.4 ? gain : 0;
            if (low != targetLight || mid != targetMedium || high != targetStrong) {
                remaining = this.season == null ? 0 : fadeSeconds;
                targetLight = low;
                targetMedium = mid;
                targetStrong = high;
            }
            lastAcceptedSquared = squared;
            this.season = season;
        }

        // A forced seasonal update can still start at the current audible mix.
        double fraction = dtSeconds >= remaining ? 1 : dtSeconds / remaining;
        light += (targetLight - light) * fraction;
        medium += (targetMedium - medium) * fraction;
        strong += (targetStrong - strong) * fraction;
        remaining = Math.max(0, remaining - dtSeconds);
    }

    public float light() { return (float) light; }
    public float medium() { return (float) medium; }
    public float strong() { return (float) strong; }
}
