package io.github.nanamimanatsu.mceft.audio;

import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.Surface;

import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.function.LongSupplier;

/** Client-side clip selection, audio-thread playback of the bank's read-only 48 kHz mono samples. */
public final class EffectMixer {
    private static final long MAX_AGE_NS = 180_000_000L;
    private final SoundBank bank;
    private final LongSupplier clock;
    private final ArrayBlockingQueue<Hit> local = new ArrayBlockingQueue<>(4);
    private final ArrayBlockingQueue<Hit> remote = new ArrayBlockingQueue<>(28);
    private final Voice[] voices = new Voice[8];
    private int active;
    private long lastMix;

    private record Hit(float[] clip, float gain, boolean own, long time) {}

    public EffectMixer(SoundBank bank) { this(bank, System::nanoTime); }

    EffectMixer(SoundBank bank, LongSupplier clock) {
        this.bank = Objects.requireNonNull(bank);
        this.clock = Objects.requireNonNull(clock);
        Arrays.setAll(voices, i -> new Voice());
    }

    public static String stepKey(Surface surface, Gait gait) {
        return "steps/" + surface.key() + "/" + gait.name().toLowerCase(Locale.ROOT);
    }

    public void offer(Surface surface, Gait gait, long seed, double gain, boolean own) {
        offer(stepKey(surface, gait), seed, gain, own);
    }

    void offer(String key, long seed, double gain, boolean own) {
        if (!(gain >= 0 && gain <= 1)) throw new IllegalArgumentException("Invalid effect gain");
        if (gain == 0) return;
        float[] clip = bank.clip(key, seed);
        if (clip.length == 0) return;
        var queue = own ? local : remote;
        var hit = new Hit(clip, (float) gain, own, clock.getAsLong());
        if (!queue.offer(hit)) {
            queue.poll();
            queue.offer(hit);
        }
    }

    /** Mix a bounded group of one-shots into the previous bus. */
    public void mix(short[] pcm, float inputGain, float effectGain) {
        if (!(inputGain >= 0 && inputGain <= 1 && effectGain >= 0 && effectGain <= 1)) {
            throw new IllegalArgumentException("Invalid audio bus gain");
        }
        long now = clock.getAsLong();
        if (now - lastMix > MAX_AGE_NS || effectGain == 0) active = 0;
        lastMix = now;
        if (effectGain == 0) {
            local.clear();
            remote.clear();
        } else {
            drain(local, now);
            drain(remote, now);
        }
        if (active == 0 && inputGain == 1) return;
        for (int i = 0; i < pcm.length; i++) {
            float sum = 0;
            for (int j = active - 1; j >= 0; j--) {
                var voice = voices[j];
                sum += voice.sample();
                if (voice.index == voice.clip.length) {
                    voices[j] = voices[--active];
                    voices[active] = voice;
                }
            }
            int mixed = Math.round(pcm[i] * inputGain + sum * effectGain * 32768f);
            pcm[i] = (short) Math.clamp(mixed, Short.MIN_VALUE, Short.MAX_VALUE);
        }
    }

    private void drain(ArrayBlockingQueue<Hit> queue, long now) {
        // Bound the work per buffer even while new contacts are arriving.
        for (int n = queue.size(); n > 0; n--) {
            var hit = queue.poll();
            if (hit == null || now - hit.time > MAX_AGE_NS) continue;
            if (active < voices.length) {
                voices[active++].start(hit);
                continue;
            }
            Voice quietest = voices[0];
            for (var voice : voices) if (voice.priority() < quietest.priority()) quietest = voice;
            if (hit.own || hit.gain >= quietest.priority()) quietest.start(hit);
        }
    }

    private static final class Voice {
        private float[] clip;
        private int index;
        private float priority, gain, smoothing, filtered;

        float priority() { return priority * (1 - (float) index / clip.length); }

        void start(Hit hit) {
            clip = hit.clip;
            index = 0;
            gain = hit.gain;
            priority = hit.own ? 2 + gain : gain;
            smoothing = hit.own ? 1 : .06f + .94f * gain;
            filtered = 0;
        }

        float sample() {
            float value = clip[index++];
            if (smoothing == 1) return value * gain;
            filtered += smoothing * (value - filtered);
            return filtered * gain;
        }
    }
}
