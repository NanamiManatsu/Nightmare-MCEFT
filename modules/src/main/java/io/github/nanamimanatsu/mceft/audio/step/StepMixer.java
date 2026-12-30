package io.github.nanamimanatsu.mceft.audio.step;

import io.github.nanamimanatsu.mceft.audio.SoundBank;

import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.function.LongSupplier;

/** Client-side clip selection, audio-thread playback of the bank's read-only 48 kHz mono samples. */
public final class StepMixer {
    private static final long MAX_AGE_NS = 180_000_000L;
    private final SoundBank bank;
    private final LongSupplier clock;
    private final Observer observer;

    public enum Outcome { STARTED, REPLACED, REJECTED, EXPIRED, EVICTED }

    /** Optional diagnostics. Evictions run on the producer, drains on the audio worker.
     * Batch is the remaining queue at drain time, not an estimate of device latency. */
    @FunctionalInterface
    public interface Observer {
        void removed(boolean own, int batch, long ageNanos, Outcome outcome);
    }

    private final ArrayBlockingQueue<Hit> ownSteps = new ArrayBlockingQueue<>(4);
    private final ArrayBlockingQueue<Hit> otherSteps = new ArrayBlockingQueue<>(28);
    private final Voice[] voices = new Voice[8];
    private int active;
    private long lastMix;

    public static final String GEAR = "gear/move";
    public static final String SHIFT = "gear/shift";
    private static final float[] SILENT = new float[0];

    // The walk equipment layer follows the foot by 100 ms in the same voice.
    private static final int GEAR_DELAY = 4_800;
    private record Hit(float[] clip, float[] secondary, float[] gear, int delay, StepMix mix,
                       float gain, boolean own, long time) {}

    public StepMixer(SoundBank bank) { this(bank, System::nanoTime); }

    StepMixer(SoundBank bank, LongSupplier clock) { this(bank, clock, null); }

    public StepMixer(SoundBank bank, LongSupplier clock, Observer observer) {
        this.observer = observer;
        this.bank = Objects.requireNonNull(bank);
        this.clock = Objects.requireNonNull(clock);
        Arrays.setAll(voices, i -> new Voice());
    }

    public static String briskKey(Surface surface) { return "steps/" + surface.key() + "/brisk"; }

    public static String softKey(Surface surface) { return "steps/" + surface.key() + "/land_soft"; }

    public static String secondaryKey(Surface surface, Gait gait) {
        return gait == Gait.LAND ? softKey(surface) : briskKey(surface);
    }

    public static String key(Surface surface, Gait gait) {
        if (gait == Gait.GEAR_SHIFT) return SHIFT;
        return "steps/" + surface.key() + "/" + gait.name().toLowerCase(Locale.ROOT);
    }

    public static String gearKey(Gait gait) {
        return gait.crossingGear() == null ? GEAR : gait.crossingGear();
    }

    public static boolean recorded(SoundBank bank, Surface surface, Gait gait, StepMix mix) {
        return mix.primary() > 0 && bank.has(key(surface, gait))
                || mix.secondary() > 0 && bank.has(secondaryKey(surface, gait))
                || mix.gear() > 0 && gait.crossingGear() != null && bank.has(gait.crossingGear());
    }

    public void offer(Surface surface, Gait gait, long seed, double gain, boolean own) {
        offer(surface, gait, seed, gain, own, StepMix.SINGLE);
    }

    /** A missing secondary layer stays silent. Never enqueue a substitute or an extra contact. */
    public void offer(Surface surface, Gait gait, long seed, double gain, boolean own, StepMix mix) {
        if (!(gain >= 0 && gain <= 1)) throw new IllegalArgumentException("Invalid footstep gain");
        if (gain == 0) return;
        float[] clip = mix.primary() == 0 ? SILENT : bank.clip(key(surface, gait), seed);
        float[] secondary = mix.secondary() == 0 ? SILENT : bank.clip(secondaryKey(surface, gait), seed);
        var gear = mix.gear() == 0 ? SILENT : bank.clip(gearKey(gait), seed);
        // Grab and end explicitly move equipment even when the obstacle has no surface recording.
        if (clip.length == 0 && secondary.length == 0 && (gear.length == 0 || gait.crossingGear() == null)) return;
        var queue = own ? ownSteps : otherSteps;
        int delay = gear.length == 0 || gait == Gait.TURN || gait.crossing() ? 0 : GEAR_DELAY;
        var hit = new Hit(clip, secondary, gear, delay, mix, (float) gain, own, clock.getAsLong());
        if (!queue.offer(hit)) {
            Hit evicted = queue.poll();
            if (evicted != null && observer != null)
                observer.removed(own, 0, Math.max(0, hit.time - evicted.time), Outcome.EVICTED);
            if (!queue.offer(hit) && observer != null) observer.removed(own, 0, 0, Outcome.EVICTED);
        }
    }

    /** Scale the weather once, then saturate the sum of all contacts once per sample. */
    public void mix(short[] pcm, float weatherGain, float playerGain) {
        if (!(weatherGain >= 0 && weatherGain <= 1 && playerGain >= 0 && playerGain <= 1)) {
            throw new IllegalArgumentException("Invalid audio bus gain");
        }
        long now = clock.getAsLong();
        if (now - lastMix > MAX_AGE_NS || playerGain == 0) active = 0;
        lastMix = now;
        if (playerGain == 0) {
            ownSteps.clear();
            otherSteps.clear();
        } else {
            drain(ownSteps, now);
            drain(otherSteps, now);
        }
        if (active == 0 && weatherGain == 1) return;
        for (int i = 0; i < pcm.length; i++) {
            float steps = 0;
            for (int j = active - 1; j >= 0; j--) {
                var voice = voices[j];
                steps += voice.sample();
                if (voice.index == voice.length) {
                    voices[j] = voices[--active];
                    voices[active] = voice;
                }
            }
            int mixed = Math.round(pcm[i] * weatherGain + steps * playerGain * 32768f);
            pcm[i] = (short) Math.clamp(mixed, Short.MIN_VALUE, Short.MAX_VALUE);
        }
    }

    private void drain(ArrayBlockingQueue<Hit> queue, long now) {
        // Bound the work per buffer even while new contacts are arriving.
        for (int n = queue.size(); n > 0; n--) {
            var hit = queue.poll();
            if (hit == null) continue;
            Outcome outcome;
            if (now - hit.time > MAX_AGE_NS) outcome = Outcome.EXPIRED;
            else if (active < voices.length) {
                voices[active++].start(hit);
                outcome = Outcome.STARTED;
            } else {
                Voice quietest = voices[0];
                for (var voice : voices) if (voice.priority() < quietest.priority()) quietest = voice;
                if (hit.own || hit.gain >= quietest.priority()) {
                    quietest.start(hit);
                    outcome = Outcome.REPLACED;
                } else outcome = Outcome.REJECTED;
            }
            if (observer != null) observer.removed(hit.own, n, Math.max(0, now - hit.time), outcome);
        }
    }

    private static final class Voice {
        private float[] clip, secondary, gear;
        private int index, length, gearDelay;
        private float primaryGain, secondaryGain, gearGain;
        private float priority, gain, smoothing, filtered;

        float priority() { return priority * (1 - (float) index / length); }

        void start(Hit hit) {
            clip = hit.clip;
            secondary = hit.secondary;
            gear = hit.gear;
            gearDelay = hit.delay;
            primaryGain = hit.mix.primary() / 100f;
            secondaryGain = hit.mix.secondary() / 100f;
            gearGain = hit.mix.gear() / 100f;
            length = Math.max(clip.length, Math.max(secondary.length, gearDelay + gear.length));
            index = 0;
            gain = hit.gain;
            priority = hit.own ? 2 + gain : gain;
            smoothing = hit.own ? 1 : .06f + .94f * gain;
            filtered = 0;
        }

        float sample() {
            int i = index++;
            float value = i < clip.length ? clip[i] * primaryGain : 0;
            if (i < secondary.length) value += secondary[i] * secondaryGain;
            int g = i - gearDelay;
            if (g >= 0 && g < gear.length) value += gear[g] * gearGain;
            if (smoothing == 1) return value * gain;
            filtered += smoothing * (value - filtered);
            return filtered * gain;
        }
    }
}
