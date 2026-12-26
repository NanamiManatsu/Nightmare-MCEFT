package io.github.nanamimanatsu.mceft.audio.mix;

import java.util.Objects;

/** Per-listener mono mixer. Select equipment and render frames on the same audio thread. */
public final class HeadphoneMixer {
    public static final int SAMPLE_RATE = 48_000;
    public static final int FADE_FRAMES = SAMPLE_RATE * 7 / 10;
    public static final String NORMAL = "mceft:normal";
    public static final String CLEAR = "mceft:clear";
    public static final String WARM = "mceft:warm";
    public static final String LIGHT = "mceft:light";
    public static final String STRONG = "mceft:strong";

    public enum Mute { NONE, LIGHT, STRONG }

    // Original listening tests. Linear bus gains, low/mid/high peak gains in dB,
    // compressor threshold in linear amplitude, ratio, attack and release in ms.
    private record Preset(String key, double environment, double rain, double self, double others,
                          double low, double mid, double high, double threshold, double ratio,
                          double attackMs, double releaseMs) {}

    private static final Preset DIRECT = new Preset(NORMAL, 1, 1, 1, 1, 0, 0, 0, 1, 1, 1, 1);
    private static final Preset SOFT = new Preset(LIGHT, .85, .84, .9, .87, 0, -1, -4, 1, 1, 1, 1);
    private static final Preset MUFFLED = new Preset(STRONG, .6, .58, .73, .67, 0, -4, -10, 1, 1, 1, 1);
    private static final Preset BRIGHT = new Preset(CLEAR, .76, .55, .81, .96, -3, 2, 2.5, .36, 3, 7, 140);
    private static final Preset ROUNDED = new Preset(WARM, .90, .72, .92, .89, 3, .5, -2, .52, 2, 16, 230);

    // Only the definitions are shared. Filter memories and control ramps belong to one listener.
    private static final Preset[] PRESETS = {DIRECT, SOFT, MUFFLED, BRIGHT, ROUNDED};
    private final Ramp environment = new Ramp(), rain = new Ramp(), self = new Ramp(), others = new Ramp();
    private final Ramp threshold = new Ramp(), ratio = new Ramp(), attackMs = new Ramp(), releaseMs = new Ramp();
    private final Peak low = new Peak(180, .65), mid = new Peak(1_350, .85), high = new Peak(6_400, .58);
    private Preset target;
    private int elapsed;
    private double attack, release, gain;

    public HeadphoneMixer() {
        reset();
    }

    /** Items bind to preset keys. Missing or unknown bindings fall through to the next slot. */
    public void select(String earpieceKey, String attachedKey, Mute head, Mute face) {
        Preset selected = find(earpieceKey);
        if (selected == null) selected = find(attachedKey);
        if (selected == null) {
            Mute mute = Objects.requireNonNull(head) == Mute.NONE ? face : head;
            selected = switch (mute) {
                case NONE -> DIRECT;
                case LIGHT -> SOFT;
                case STRONG -> MUFFLED;
            };
        }
        transition(selected);
    }

    public void setPreset(String key) {
        Preset selected = find(key);
        transition(selected == null ? DIRECT : selected);
    }

    public String targetKey() {
        return target.key;
    }

    private static Preset find(String key) {
        for (Preset preset : PRESETS) {
            if (preset.key.equals(key)) return preset;
        }
        return null;
    }

    private void transition(Preset selected) {
        if (selected == target) return;
        target = selected;
        elapsed = 0;
        environment.to(selected.environment);
        rain.to(selected.rain);
        self.to(selected.self);
        others.to(selected.others);
        low.db.to(selected.low);
        mid.db.to(selected.mid);
        high.db.to(selected.high);
        threshold.to(selected.threshold);
        ratio.to(selected.ratio);
        attackMs.to(selected.attackMs);
        releaseMs.to(selected.releaseMs);
    }

    /** Discard all tails and pending fades immediately when leaving a session. */
    public void reset() {
        transition(DIRECT);
        elapsed = FADE_FRAMES;
        updateControls();
        clearHistory();
    }

    private void clearHistory() {
        low.clear();
        mid.clear();
        high.clear();
        gain = 1;
    }

    private void updateControls() {
        double t = (double) elapsed / FADE_FRAMES;
        double up = elapsed == FADE_FRAMES ? 1 : 1 - Math.pow(2, -10 * t);
        double down = t * t;
        environment.update(up, down);
        rain.update(up, down);
        self.update(up, down);
        others.update(up, down);
        low.update(up, down);
        mid.update(up, down);
        high.update(up, down);
        threshold.update(up, down);
        ratio.update(up, down);
        attack = 1 - Math.exp(-1000 / (SAMPLE_RATE * attackMs.update(up, down)));
        release = 1 - Math.exp(-1000 / (SAMPLE_RATE * releaseMs.update(up, down)));
    }

    /** Consume one 48 kHz frame. UI joins after all world processing, before the output clamp. */
    public float process(float environment, float rain, float self, float others, float ui) {
        if (elapsed < FADE_FRAMES) {
            elapsed++;
            updateControls();
            if (target == DIRECT && elapsed == FADE_FRAMES) clearHistory();
        }
        double world = sample(environment) * this.environment.value + sample(rain) * this.rain.value
                + sample(self) * this.self.value + sample(others) * this.others.value;
        if (target != DIRECT || elapsed < FADE_FRAMES) {
            world = compress(high.process(mid.process(low.process(world))));
        }
        return (float) Math.clamp(world + sample(ui), -1.0, 1.0);
    }

    private static float sample(float value) {
        return Float.isFinite(value) ? Math.clamp(value, -1f, 1f) : 0;
    }

    private double compress(double input) {
        if (ratio.value == 1) {
            gain = 1;
            return input;
        }
        double level = Math.abs(input);
        double wanted = level <= threshold.value ? 1
                : (threshold.value + (level - threshold.value) / ratio.value) / level;
        gain += (wanted - gain) * (wanted < gain ? attack : release);
        return input * gain;
    }

    /** Each parameter starts at its audible value, including when redirected mid-fade. */
    private static final class Ramp {
        double start, end, value;

        void to(double next) {
            start = value;
            end = next;
        }

        double update(double up, double down) {
            double progress = end > start ? up : down;
            value = progress == 1 ? end : start + (end - start) * progress;
            return value;
        }
    }

    /** Peaking EQ biquad. Recompute coefficients from smoothed dB gains only during a fade. */
    private static final class Peak {
        final Ramp db = new Ramp();
        final double alpha, cosine;
        double b0, b1, b2, a2;
        double z1, z2;

        Peak(double hz, double q) {
            double omega = 2 * Math.PI * hz / SAMPLE_RATE;
            alpha = Math.sin(omega) / (2 * q);
            cosine = -2 * Math.cos(omega);
        }

        void update(double up, double down) {
            double a = Math.pow(10, db.update(up, down) / 40);
            double a0 = 1 + alpha / a;
            b0 = (1 + alpha * a) / a0;
            b1 = cosine / a0;
            b2 = (1 - alpha * a) / a0;
            a2 = (1 - alpha / a) / a0;
        }

        double process(double input) {
            double output = b0 * input + z1;
            z1 = b1 * (input - output) + z2; // Both first-order coefficients equal b1.
            z2 = b2 * input - a2 * output;
            return output;
        }

        void clear() {
            z1 = z2 = 0;
        }
    }
}
