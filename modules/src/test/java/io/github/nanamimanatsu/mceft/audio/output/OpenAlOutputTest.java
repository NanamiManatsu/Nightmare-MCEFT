package io.github.nanamimanatsu.mceft.audio.output;

import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.ALC;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.openal.ALC10.*;
import static org.lwjgl.openal.EXTThreadLocalContext.alcGetThreadContext;
import static org.lwjgl.openal.EnumerateAllExt.ALC_ALL_DEVICES_SPECIFIER;

/** Opt in on a machine with an OpenAL output. All samples are silent. */
@EnabledIfEnvironmentVariable(named = "MCEFT_TEST_OPENAL", matches = "true")
class OpenAlOutputTest {
    @Test void streamRefillsOnlyProcessedBuffersAndRecoversFromUnderrun() throws InterruptedException {
        long host = alcGetCurrentContext();
        var count = new AtomicInteger();
        short[] silent = new short[960];
        Supplier<short[]> chunk = () -> {
            count.incrementAndGet();
            return silent;
        };
        try (var output = new OpenAlOutput()) {
            output.gain(0);
            output.pause(true);
            output.stream(chunk, 48000);
            assertEquals(0, count.get());
            output.pause(false);
            output.stream(chunk, 48000);
            assertEquals(3, count.get());
            long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (count.get() < 8 && System.nanoTime() < end) {
                Thread.sleep(5);
                output.stream(chunk, 48000);
            }
            assertTrue(count.get() >= 8);
            output.pause(true);
            int held = count.get();
            output.stream(chunk, 48000);
            assertEquals(held, count.get());
            output.pause(false);
            end = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (output.playing() && System.nanoTime() < end) Thread.sleep(10);
            assertFalse(output.playing());
            output.stream(chunk, 48000);
            assertEquals(held + 3, count.get());
            assertTrue(output.playing());
        }
        assertEquals(host, alcGetCurrentContext());
    }

    @Test void pauseBeforePlaybackAndAfterCompletion() throws InterruptedException {
        try (var output = new OpenAlOutput()) {
            assertFalse(output.playing());
            output.gain(0f);
            output.pause(true);
            output.play(new short[2400], 48000);
            Thread.sleep(150);
            assertTrue(output.playing());
            output.pause(false);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (output.playing() && System.nanoTime() < deadline) Thread.sleep(10);
            assertFalse(output.playing());
            output.pause(true);
            output.pause(false);
            assertFalse(output.playing());

            output.play(new short[48000], 48000);
            output.pause(true);
            assertTrue(output.playing());
            output.gain(0.25f);
            output.play(new short[24000], 24000);
            output.pause(false);
            assertTrue(output.playing());
            assertThrows(IllegalArgumentException.class, () -> output.gain(Float.NaN));
            assertThrows(IllegalArgumentException.class, () -> output.play(new short[0], 48000));
        }
    }

    @Test void exactDeviceAndWorkerIsolationSurviveFailedOpenAndRepeatedClose() throws Exception {
        var original = ALC.getCapabilities();
        long before = alcGetCurrentContext();
        String deviceName;
        var output = new OpenAlOutput();
        try (output; var other = Executors.newSingleThreadExecutor()) {
            long local = alcGetThreadContext();
            assertNotEquals(0L, local);
            assertNotEquals(before, local);
            deviceName = alcGetString(alcGetContextsDevice(local), ALC_ALL_DEVICES_SPECIFIER);
            assertNotNull(deviceName);
            var capabilities = AL.getCapabilities();
            assertThrows(IllegalStateException.class, OpenAlOutput::new);
            assertSame(capabilities, AL.getCapabilities());
            assertEquals(local, alcGetThreadContext());
            other.submit(() -> {
                assertEquals(before, alcGetCurrentContext());
                assertThrows(IllegalStateException.class, output::playing);
                assertThrows(IllegalStateException.class, output::close);
            }).get(5, TimeUnit.SECONDS);
            assertFalse(output.playing());
        }
        output.close();
        assertSame(original, ALC.getCapabilities());
        assertEquals(before, alcGetCurrentContext());
        assertThrows(IllegalStateException.class, () -> new OpenAlOutput("MCEFT nonexistent device"));
        try (var exact = new OpenAlOutput(deviceName)) {
            assertEquals(deviceName, alcGetString(alcGetContextsDevice(alcGetThreadContext()), ALC_ALL_DEVICES_SPECIFIER));
            assertFalse(exact.playing());
        }
        assertEquals(before, alcGetCurrentContext());
    }
}
