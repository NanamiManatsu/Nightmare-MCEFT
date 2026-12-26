package io.github.nanamimanatsu.mceft.audio;

import io.github.nanamimanatsu.mceft.audio.mix.HeadphoneMixer;
import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.StepMixer;
import io.github.nanamimanatsu.mceft.audio.step.Surface;

import java.util.Objects;

/** Render the same local recordings through each listening preset without opening a device. */
public final class ListeningRoute {
    public enum Mode {
        NORMAL, CLEAR, WARM, SWITCH, WEATHER, OUTDOOR;

        public boolean ambient() { return this == WEATHER || this == OUTDOOR; }
        public int seconds() { return ambient() ? WeatherRoute.SECONDS : SECONDS; }
    }
    public static final int RATE = HeadphoneMixer.SAMPLE_RATE;
    public static final int SECONDS = 8;
    private static final String STEP = StepMixer.key(Surface.CONCRETE, Gait.WALK);
    private static final String BREATH = "breath/low";

    public static short[] render(Mode mode) {
        return render(mode, SoundBank.empty());
    }

    public static short[] render(Mode mode, SoundBank bank) {
        Objects.requireNonNull(mode);
        Objects.requireNonNull(bank);
        if (mode.ambient()) return WeatherRoute.render(mode == Mode.OUTDOOR, bank);
        if (!bank.has(STEP) && !bank.has(BREATH)) return new short[0];

        // Each take uses the same contacts and variants. Let real tails overlap at walking pace.
        float[] self = new float[SECONDS * RATE];
        for (int start = RATE / 4, n = 0; start < self.length; start += RATE / 2, n++) {
            overlay(self, start, self.length, bank.clip(STEP, n));
        }
        // Simulated stamina for the comparison only. Never repeat a short clip faster than one breath.
        if (Breathing.audible(14, 20, false, true)) {
            for (int start = 4 * RATE, n = 0; start < 7 * RATE; n++) {
                float[] breath = bank.clip(BREATH, n);
                if (breath.length == 0) break;
                overlay(self, start, 7 * RATE, breath);
                start += Math.max(breath.length, 3 * RATE / 2);
            }
        }

        var mixer = new HeadphoneMixer();
        short[] pcm = new short[self.length];
        for (int i = 0; i < pcm.length; i++) {
            if (i % RATE == 0) selectEquipment(mixer, mode, i / RATE);
            pcm[i] = encode(mixer.process(0, 0, self[i], 0, 0), i, pcm.length);
        }
        return pcm;
    }

    private static void overlay(float[] mix, int start, int end, float[] clip) {
        int count = Math.min(clip.length, end - start);
        // Soften a recording cut short by the end of the comparison window.
        int fade = count < clip.length ? Math.min(count, RATE / 50) : 0;
        for (int i = 0; i < count; i++) {
            float gain = i < count - fade ? 1 : (float) (count - 1 - i) / fade;
            mix[start + i] += clip[i] * gain;
        }
    }

    static short encode(float value, int frame, int length) {
        if (!Float.isFinite(value)) throw new IllegalStateException("Non-finite mix");
        float fade = Math.min(1f, Math.min(frame, length - 1 - frame) / (0.08f * RATE));
        return (short) Math.round(Short.MAX_VALUE * fade * Math.clamp(value, -0.9f, 0.9f));
    }

    // At t=2 both slots are present, t=4 removes the standalone set, t=6 removes both.
    private static void selectEquipment(HeadphoneMixer mixer, Mode mode, int second) {
        boolean standalone = mode == Mode.CLEAR || (mode == Mode.SWITCH && second >= 2 && second < 4);
        boolean attached = mode == Mode.WARM || (mode == Mode.SWITCH && second >= 2 && second < 6);
        mixer.select(standalone ? HeadphoneMixer.CLEAR : null, attached ? HeadphoneMixer.WARM : null,
                HeadphoneMixer.Mute.NONE, HeadphoneMixer.Mute.NONE);
    }

    private ListeningRoute() {}
}
