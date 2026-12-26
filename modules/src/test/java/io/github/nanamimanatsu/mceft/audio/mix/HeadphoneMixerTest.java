package io.github.nanamimanatsu.mceft.audio.mix;

import org.junit.jupiter.api.Test;

import static io.github.nanamimanatsu.mceft.audio.mix.HeadphoneMixer.*;
import static org.junit.jupiter.api.Assertions.*;

class HeadphoneMixerTest {
    @Test void selectsOneBindingBySlotThenFallsBackToMuteAndNormal() {
        var mixer = new HeadphoneMixer();
        assertEquals(NORMAL, mixer.targetKey());
        mixer.select(CLEAR, WARM, Mute.LIGHT, Mute.STRONG);
        assertEquals(CLEAR, mixer.targetKey());
        mixer.select("pack:missing", WARM, Mute.LIGHT, Mute.STRONG);
        assertEquals(WARM, mixer.targetKey());
        mixer.select(null, "pack:missing", Mute.LIGHT, Mute.STRONG);
        assertEquals(LIGHT, mixer.targetKey());
        mixer.select(null, null, Mute.NONE, Mute.STRONG);
        assertEquals(STRONG, mixer.targetKey());
        mixer.select(null, null, Mute.NONE, Mute.NONE);
        assertEquals(NORMAL, mixer.targetKey());
        mixer.setPreset(CLEAR);
        mixer.setPreset("pack:missing");
        assertEquals(NORMAL, mixer.targetKey());
    }

    @Test void fadesInSevenTenthsOfASecondWithoutRestartingForEquivalentBinding() {
        var mixer = new HeadphoneMixer();
        mixer.select(CLEAR, null, Mute.NONE, Mute.NONE);
        assertEquals(33_600, FADE_FRAMES);
        // Falling rain gain uses t squared. Small tolerance for EQ under a changing input.
        assertEquals(.1 * (1 - .45 * .25), rain(mixer, FADE_FRAMES / 2), 1e-4);
        mixer.select(null, new String(CLEAR), Mute.NONE, Mute.NONE);
        assertEquals(.055, rain(mixer, FADE_FRAMES / 2), 5e-5);
        mixer.setPreset(NORMAL);
        // Rising gain uses 1 - 2^(-10t), then snaps exactly to its target on the last frame.
        assertEquals(.1 * (1 - .45 / 32), rain(mixer, FADE_FRAMES / 2), 5e-5);
        assertEquals(.1f, rain(mixer, FADE_FRAMES / 2));
    }

    @Test void sameTransitionUsesOppositeDirectionsForDifferentBusGains() {
        var rain = ready(CLEAR);
        var others = ready(CLEAR);
        rain.setPreset(WARM);
        others.setPreset(WARM);
        for (int i = 1; i < FADE_FRAMES / 2; i++) {
            rain.process(0, 0, 0, 0, 0);
            others.process(0, 0, 0, 0, 0);
        }
        // Equal impulses at the halfway point cancel the shared filter response in the ratio.
        float a = rain.process(0, .1f, 0, 0, 0);
        float b = others.process(0, 0, 0, .1f, 0);
        double rising = .55 + (.72 - .55) * (1 - 1.0 / 32);
        double falling = .96 + (.89 - .96) * .25;
        assertEquals(rising / falling, a / b, 1e-6);
    }

    @Test void redirectsFromTheCurrentBlendAndPreservesAudibleHistory() {
        var mixer = new HeadphoneMixer();
        mixer.setPreset(CLEAR);
        float start = rain(mixer, FADE_FRAMES / 2);
        mixer.setPreset(WARM);
        assertEquals(start, rain(mixer, 1), 1e-5);
        assertEquals(start + (.072 - start) * .25, rain(mixer, FADE_FRAMES / 2 - 1), 5e-5);
        assertEquals(.072, rain(mixer, FADE_FRAMES / 2), 5e-5);
        mixer.setPreset(CLEAR);
        rain(mixer, 50);
        mixer.reset();
        assertEquals(NORMAL, mixer.targetKey());
        assertEquals(0f, mixer.process(0, 0, 0, 0, 0));
        assertEquals(.1f, rain(mixer, 1));
    }

    @Test void treatsTheFourWorldBusesSeparatelyAndLeavesUiOutOfCompression() {
        var mixer = ready(CLEAR);
        for (int i = 0; i < SAMPLE_RATE; i++) {
            assertEquals(.4f, mixer.process(0, 0, 0, 0, .4f));
        }
        float e = mixer.process(.1f, 0, 0, 0, 0);
        float r = ready(CLEAR).process(0, .1f, 0, 0, 0);
        float s = ready(CLEAR).process(0, 0, .1f, 0, 0);
        float o = ready(CLEAR).process(0, 0, 0, .1f, 0);
        assertTrue(r < e && e < s && s < o);
        assertEquals(e + .4f, ready(CLEAR).process(.1f, 0, 0, 0, .4f), 1e-6);
    }

    @Test void presetsApplyDifferentEqAndStrongInputReducesTheEffectiveGain() {
        assertTrue(rms(CLEAR, 180, .1) < rms(WARM, 180, .1));
        assertTrue(rms(CLEAR, 1350, .1) > rms(WARM, 1350, .1));
        assertTrue(rms(CLEAR, 6400, .1) > rms(WARM, 6400, .1));
        assertTrue(rms(STRONG, 6400, .1) < rms(LIGHT, 6400, .1));
        assertTrue(rms(CLEAR, 1350, .7) < 6 * rms(CLEAR, 1350, .1));
    }

    @Test void malformedInputCannotPoisonTheNextFrameOrAnotherListener() {
        var first = ready(WARM);
        var second = ready(WARM);
        assertEquals(.2f, first.process(Float.NaN, Float.NEGATIVE_INFINITY, Float.POSITIVE_INFINITY, 0, .2f));
        assertEquals(second.process(.1f, 0, 0, 0, 0), first.process(.1f, 0, 0, 0, 0));
        for (int i = 0; i < 5_000; i++) {
            if (i % 41 == 0) first.setPreset(i % 2 == 0 ? CLEAR : WARM);
            float output = first.process(Float.MAX_VALUE, 1f, 1f, 1f, Float.NaN);
            assertTrue(Float.isFinite(output) && Math.abs(output) <= 1);
        }
        second.reset();
        assertEquals(.1f, rain(second, 1));
        assertNotEquals(NORMAL, first.targetKey());
    }

    private static HeadphoneMixer ready(String key) {
        var mixer = new HeadphoneMixer();
        mixer.setPreset(key);
        for (int i = 0; i < FADE_FRAMES; i++) mixer.process(0, 0, 0, 0, 0);
        return mixer;
    }

    private static float rain(HeadphoneMixer mixer, int count) {
        float last = 0;
        for (int i = 0; i < count; i++) last = mixer.process(0, .1f, 0, 0, 0);
        return last;
    }

    private static double rms(String key, int hz, double amplitude) {
        var mixer = ready(key);
        double squares = 0;
        for (int i = 0; i < SAMPLE_RATE; i++) {
            float input = (float) (amplitude * Math.sin(2 * Math.PI * hz * i / SAMPLE_RATE));
            float output = mixer.process(0, 0, input, 0, 0);
            if (i >= SAMPLE_RATE / 2) squares += output * output;
        }
        return Math.sqrt(2 * squares / SAMPLE_RATE);
    }
}
