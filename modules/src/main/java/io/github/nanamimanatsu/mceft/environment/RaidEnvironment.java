package io.github.nanamimanatsu.mceft.environment;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Immutable raid timeline. Only the time of day advances at the configured scale. */
public final class RaidEnvironment {
    private static final int DAY = 86_400;
    private static final int SAMPLE_SCALE = 7;

    /** Weather intensities range from zero to one. Timestamps use elapsed raid seconds. */
    public record Keyframe(double elapsedSeconds, double rain, double snow, double wind) {
        public Keyframe {
            requireTime(elapsedSeconds);
            requireIntensity(rain);
            requireIntensity(snow);
            requireIntensity(wind);
        }
    }

    public record State(UUID raidId, double elapsedSeconds, double secondOfDay,
                        double rain, double snow, double wind) {
        public State {
            Objects.requireNonNull(raidId, "raidId");
            requireTime(elapsedSeconds);
            requireClock(secondOfDay);
            requireIntensity(rain);
            requireIntensity(snow);
            requireIntensity(wind);
        }
    }

    private final UUID raidId;
    private final double startSecondOfDay;
    private final double timeScale;
    private final List<Keyframe> forecast;

    public RaidEnvironment(UUID raidId, double startSecondOfDay, double timeScale, List<Keyframe> forecast) {
        this.raidId = Objects.requireNonNull(raidId, "raidId");
        requireClock(startSecondOfDay);
        if (!Double.isFinite(timeScale) || timeScale < 0) {
            throw new IllegalArgumentException("Time scale must be finite and nonnegative");
        }
        this.startSecondOfDay = startSecondOfDay;
        this.timeScale = timeScale;
        this.forecast = List.copyOf(forecast);
        if (this.forecast.isEmpty() || this.forecast.getFirst().elapsedSeconds != 0) {
            throw new IllegalArgumentException("Weather must start at zero");
        }
        for (int i = 1; i < this.forecast.size(); i++) {
            if (this.forecast.get(i).elapsedSeconds <= this.forecast.get(i - 1).elapsedSeconds) {
                throw new IllegalArgumentException("Weather times must be strictly increasing");
            }
        }
    }

    /** Anchor once at raid creation. Reduce before multiplying to keep long timestamps safe. */
    public static RaidEnvironment fromUnix(UUID raidId, long unixSeconds, boolean past, List<Keyframe> forecast) {
        int offset = 3 * 3600 + (past ? DAY / 2 : 0);
        int start = (Math.floorMod(unixSeconds, DAY) * SAMPLE_SCALE + offset) % DAY;
        return new RaidEnvironment(raidId, start, SAMPLE_SCALE, forecast);
    }

    /** Sample by authoritative elapsed time, independent of entry time and previous queries. */
    public State at(double elapsedSeconds) {
        requireTime(elapsedSeconds);
        double advanced = elapsedSeconds * timeScale;
        if (!Double.isFinite(advanced)) throw new IllegalArgumentException("Scaled time overflow");
        double dayTime = (startSecondOfDay + advanced % DAY) % DAY;

        int left = 0, right = forecast.size();
        while (left + 1 < right) {
            int mid = (left + right) >>> 1;
            if (forecast.get(mid).elapsedSeconds <= elapsedSeconds) left = mid;
            else right = mid;
        }
        Keyframe a = forecast.get(left);
        if (right == forecast.size() || a.elapsedSeconds == elapsedSeconds) {
            return new State(raidId, elapsedSeconds, dayTime, a.rain, a.snow, a.wind);
        }
        // Linear transitions are a preview policy. All listeners must use the same keyframes.
        Keyframe b = forecast.get(right);
        double t = (elapsedSeconds - a.elapsedSeconds) / (b.elapsedSeconds - a.elapsedSeconds);
        return new State(raidId, elapsedSeconds, dayTime,
                a.rain + (b.rain - a.rain) * t,
                a.snow + (b.snow - a.snow) * t,
                a.wind + (b.wind - a.wind) * t);
    }

    private static void requireClock(double secondOfDay) {
        if (!(secondOfDay >= 0 && secondOfDay < DAY)) {
            throw new IllegalArgumentException("Time of day must be in [0, 86400)");
        }
    }

    private static void requireTime(double time) {
        if (!Double.isFinite(time) || time < 0) {
            throw new IllegalArgumentException("Elapsed seconds must be finite and nonnegative");
        }
    }

    private static void requireIntensity(double value) {
        if (!(value >= 0 && value <= 1)) throw new IllegalArgumentException("Intensity must be in [0, 1]");
    }
}
