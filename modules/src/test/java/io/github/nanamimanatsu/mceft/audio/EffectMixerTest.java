package io.github.nanamimanatsu.mceft.audio;

import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import org.junit.jupiter.api.Test;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static io.github.nanamimanatsu.mceft.audio.step.Gait.*;
import static io.github.nanamimanatsu.mceft.audio.step.Surface.*;
import static org.junit.jupiter.api.Assertions.*;

/** Tiny PCM vectors verify routing and arithmetic without opening a device or exporting audio. */
class EffectMixerTest {
    private static final SoundBank BANK = SoundBank.of(Map.of(
            "steps/wood/walk", new float[]{.25f, -.5f, .125f},
            "steps/metal/run", new float[]{.5f, -.5f},
            "steps/generic/walk", new float[]{-.25f}));

    private static short[] take(EffectMixer mixer, int count) {
        var pcm = new short[count];
        mixer.mix(pcm, 1, 1);
        return pcm;
    }

    @Test void eachSurfaceAndGaitRequiresItsExactLocalKey() {
        for (var surface : Surface.values()) {
            for (var gait : Gait.values()) {
                var key = "steps/" + surface.key() + "/" + gait.name().toLowerCase(Locale.ROOT);
                assertEquals(key, EffectMixer.stepKey(surface, gait));
                var mixer = new EffectMixer(SoundBank.of(Map.of(key, new float[]{.125f})), () -> 0);
                mixer.offer(surface, gait, 42, 1, true);
                assertArrayEquals(new short[]{4096, 0}, take(mixer, 2), key);
            }
        }
    }

    @Test void missingClipsNeverBorrowFromAnotherGaitOrGenericOrEvictAQueuedContact() {
        var empty = new EffectMixer(SoundBank.empty());
        empty.offer(WOOD, WALK, 0, 1, true);
        short[] weather = {Short.MIN_VALUE, 20, Short.MAX_VALUE};
        var expected = weather.clone();
        empty.mix(weather, 1, 1);
        assertArrayEquals(expected, weather);
        var mixer = new EffectMixer(BANK, () -> 0);
        mixer.offer(GENERIC, WALK, 0, 1, true);
        for (int i = 0; i < 8; i++) {
            mixer.offer(WOOD, RUN, i, 1, true);
            mixer.offer(METAL, WALK, i, 1, true);
            mixer.offer(SNOW, WALK, i, 1, false);
        }
        assertArrayEquals(new short[]{-8192, 0, 0}, take(mixer, 3));
    }

    @Test void clipsAdvanceOneForOneAcrossBuffersAndNeverMutateTheBank() {
        var mixer = new EffectMixer(BANK, () -> 0);
        mixer.offer(WOOD, WALK, 1, 1, true);
        assertArrayEquals(new short[]{8192}, take(mixer, 1));
        assertArrayEquals(new short[]{-16384, 4096, 0}, take(mixer, 3));
        mixer.offer(WOOD, WALK, 2, .5, true);
        assertArrayEquals(new short[]{4096, -8192, 2048, 0}, take(mixer, 4));
        assertArrayEquals(new float[]{.25f, -.5f, .125f}, BANK.clip("steps/wood/walk", 2));
    }

    @Test void remoteFilteringStopsAtClipEndAndDoesNotLeakIntoTheNextVoice() {
        var mixer = new EffectMixer(BANK, () -> 0);
        mixer.offer(METAL, RUN, 1, .5, false);
        var far = take(mixer, 3);
        assertTrue(far[0] > 0 && far[0] < 8192);
        assertTrue(far[1] < 0 && far[1] > -8192);
        assertEquals(0, far[2]);
        mixer.offer(METAL, RUN, 1, 1, false);
        assertArrayEquals(new short[]{16384, -16384, 0}, take(mixer, 3));
    }

    @Test void weatherAndContactsMixIndependentlyAndMuteClearsQueuedAndActiveSamples() {
        var mixer = new EffectMixer(BANK, () -> 0);
        mixer.offer(WOOD, WALK, 1, 1, true);
        mixer.offer(GENERIC, WALK, 2, .5, true);
        short[] pcm = {1000, -1000};
        mixer.mix(pcm, .25f, .5f);
        assertArrayEquals(new short[]{2298, -8442}, pcm);
        mixer.offer(METAL, RUN, 3, 1, false);
        mixer.mix(pcm, 0, 0);
        assertArrayEquals(new short[2], pcm);
        mixer.offer(METAL, RUN, 4, 0, false);
        assertArrayEquals(new short[3], take(mixer, 3));
        for (double gain : new double[]{-.1, 1.1, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> mixer.offer(WOOD, WALK, 0, gain, true));
            assertThrows(IllegalArgumentException.class, () -> mixer.mix(pcm, (float) gain, 1));
            assertThrows(IllegalArgumentException.class, () -> mixer.mix(pcm, 1, (float) gain));
        }
    }

    @Test void eightVoiceLimitRejectsQuieterOverflowAndClampsBothPolarityPeaks() {
        var mixer = new EffectMixer(BANK, () -> 0);
        for (int i = 0; i < 8; i++) mixer.offer(METAL, RUN, i, 1, false);
        mixer.offer(WOOD, WALK, 9, .1, false);
        assertArrayEquals(new short[]{Short.MAX_VALUE, Short.MIN_VALUE, 0}, take(mixer, 3));
    }

    @Test void overloadRetainsTheLatestFourLocalAndTwentyEightRemoteRequests() {
        var full = new EffectMixer(BANK, () -> 0);
        var recent = new EffectMixer(BANK, () -> 0);
        full.offer(GENERIC, WALK, 1, 1, true);
        full.offer(GENERIC, WALK, 2, 1, false);
        for (var mixer : new EffectMixer[]{full, recent}) {
            for (int i = 0; i < 4; i++) mixer.offer(WOOD, WALK, i, .2, true);
            for (int i = 0; i < 28; i++) mixer.offer(METAL, RUN, i, .1, false);
        }
        assertArrayEquals(take(recent, 4), take(full, 4));
    }

    @Test void oldQueueEntriesAndPausedTailsExpireWithoutBlockingNewContacts() {
        var nanos = new AtomicLong();
        var mixer = new EffectMixer(BANK, nanos::get);
        mixer.offer(WOOD, WALK, 1, 1, true);
        assertArrayEquals(new short[]{8192}, take(mixer, 1));
        mixer.offer(METAL, RUN, 2, 1, false);
        nanos.set(181_000_000L);
        mixer.offer(GENERIC, WALK, 3, 1, true);
        assertArrayEquals(new short[]{-8192, 0, 0}, take(mixer, 3));
    }
}
