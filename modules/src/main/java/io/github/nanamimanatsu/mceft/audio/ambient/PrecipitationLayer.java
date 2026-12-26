package io.github.nanamimanatsu.mceft.audio.ambient;

/** One listener's linear precipitation gains. Update once per block before reading the three weights. */
public final class PrecipitationLayer {
    /** Heights in world coordinates. Equal gains select fixed volume, including outdoors. */
    public record Profile(double floorY, double ceilingY, double floorGain, double ceilingGain) {
        public Profile {
            if (!Double.isFinite(ceilingY - floorY) || ceilingY < floorY
                    || (ceilingY == floorY && floorGain != ceilingGain)) {
                throw new IllegalArgumentException("Invalid room height");
            }
            if (!unit(floorGain) || !unit(ceilingGain)) throw new IllegalArgumentException("Invalid gain");
        }

        private double gainAt(double y) {
            if (floorGain == ceilingGain || y <= floorY) return floorGain;
            if (y >= ceilingY) return ceilingGain;
            return floorGain + (ceilingGain - floorGain) * ((y - floorY) / (ceilingY - floorY));
        }
    }

    private final double fadeSeconds, dynamicSeconds, threshold;
    private final double[] start = new double[3], mix = new double[3];
    private int targetBand = -1;
    private double targetGain, duration, elapsed;

    public PrecipitationLayer(double fadeSeconds, double dynamicSeconds, double threshold) {
        if (!Double.isFinite(fadeSeconds) || fadeSeconds < 0
                || !Double.isFinite(dynamicSeconds) || dynamicSeconds < 0 || !unit(threshold)) {
            throw new IllegalArgumentException("Invalid precipitation transition");
        }
        this.fadeSeconds = fadeSeconds;
        this.dynamicSeconds = dynamicSeconds;
        this.threshold = threshold;
    }

    private static boolean unit(double value) {
        return value >= 0 && value <= 1;
    }

    private static int band(double intensity) {
        if (intensity > 0.70) return 3;
        if (intensity > 0.20) return 2;
        if (intensity > 0.01) return 1;
        return 0;
    }

    public void update(double rain, double snow, Profile profile, double listenerY,
                       boolean roomChanged, double dtSeconds) {
        if (!Double.isFinite(rain) || !Double.isFinite(snow) || !Double.isFinite(listenerY)
                || !Double.isFinite(dtSeconds) || dtSeconds < 0) {
            throw new IllegalArgumentException("Invalid precipitation update");
        }
        int nextBand = band(Math.max(rain, snow));
        double gain = nextBand == 0 ? 0 : profile.gainAt(listenerY);
        // A weather or room change may interrupt a fade. Small height changes accumulate
        // against the previous target and only start another fade after this one finishes.
        boolean ordinary = nextBand != targetBand || roomChanged;
        boolean dynamic = elapsed >= duration && (gain > targetGain + threshold || gain < targetGain - threshold);
        if ((ordinary || dynamic) && (nextBand != targetBand || gain != targetGain)) {
            System.arraycopy(mix, 0, start, 0, mix.length);
            duration = targetBand < 0 ? 0 : (ordinary ? fadeSeconds : dynamicSeconds);
            elapsed = 0;
            targetBand = nextBand;
            targetGain = gain;
        }
        elapsed = Math.min(duration, elapsed + dtSeconds);
        for (int i = 0; i < mix.length; i++) {
            double end = i + 1 == targetBand ? targetGain : 0;
            mix[i] = elapsed >= duration ? end : start[i] + (end - start[i]) * (elapsed / duration);
        }
    }

    public float light()  { return (float) mix[0]; }
    public float medium() { return (float) mix[1]; }
    public float heavy()  { return (float) mix[2]; }
}
