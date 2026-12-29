package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.PreviewPlayer;
import io.github.nanamimanatsu.mceft.audio.SoundBank;
import io.github.nanamimanatsu.mceft.audio.output.AudioOutput;
import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.StepMixer;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import io.github.nanamimanatsu.mceft.storage.FieldTemplate;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class FieldPlaybackTest {
    private static final UUID SESSION = UUID.randomUUID(), TOKEN = UUID.randomUUID(), RAID = UUID.randomUUID();

    private static FieldFootsteps.Receiver receiver() {
        return new FieldFootsteps.Receiver(SESSION, TOKEN, UUID.randomUUID(), RAID, FieldTemplate.WEST, 0, false, true);
    }

    private static FieldFootsteps.Contact contact(long order, boolean own) {
        return new FieldFootsteps.Contact(new StepChannel(SESSION, TOKEN, RAID, order * 50, order,
                own ? Surface.CONCRETE : Surface.WOOD, own ? Gait.WALK : Gait.RUN, own ? 1 : .4f, own));
    }

    @Test void listeningReferenceKeepsTheAuthorizedContactValues() {
        var own = contact(3, true);
        assertEquals(150, own.elapsedMs());
        assertEquals(Gait.WALK, own.gait());
        assertEquals(Surface.CONCRETE, own.surface());
        assertEquals(1f, own.gain());
        var other = contact(4, false);
        assertEquals(Gait.RUN, other.gait());
        assertEquals(.4f, other.gain());
    }

    @Test void oldPacketsAndMissingSamplesNeverReachTheOutput() {
        var starts = new AtomicInteger();
        var playback = new FieldPlayback(receiver(), new PreviewPlayer(d -> {
            starts.incrementAndGet();
            throw new IllegalStateException();
        }));
        playback.controls(SoundBank.empty(), "", 1, 1, false);
        assertFalse(playback.receive(contact(1, true), 401));
        for (int i = 0; i < 3; i++) {
            var foreign = new StepChannel(i == 0 ? UUID.randomUUID() : SESSION, i == 1 ? UUID.randomUUID() : TOKEN,
                    i == 2 ? UUID.randomUUID() : RAID, 450, 9, Surface.CONCRETE, Gait.WALK, 1, true);
            assertFalse(playback.receive(new FieldFootsteps.Contact(foreign), 450));
        }
        assertTrue(playback.receive(contact(9, true), 450));
        assertFalse(playback.receive(contact(9, true), 450));
        assertFalse(playback.receive(contact(8, false), 450));
        playback.close();
        assertFalse(playback.receive(contact(10, false), 500));
        assertEquals("1\t1\t1\t0\t0\t0", playback.evidence());
        assertEquals(0, starts.get());
    }

    /** Capture the real stream source. The test controls buffer demand without touching system audio. */
    private static final class Capture implements AudioOutput {
        final String device;
        volatile Supplier<short[]> samples;
        volatile float gain;
        volatile boolean closed;
        Capture(String device) { this.device = device; }

        @Override public void stream(Supplier<short[]> next, int rate) {
            if (rate != 48_000) throw new IllegalStateException("unexpected sample rate");
            samples = next;
        }
        @Override public void play(short[] pcm, int rate) { throw new IllegalStateException("not a single clip"); }
        @Override public boolean playing() { return true; }
        @Override public void gain(float value) { gain = value; }
        @Override public void pause(boolean paused) {}
        @Override public void close() { closed = true; }
    }

    private static void until(BooleanSupplier test) throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(4);
        while (!test.getAsBoolean() && System.nanoTime() < deadline) Thread.sleep(3);
        assertTrue(test.getAsBoolean(), "output timeout");
    }

    private static Capture next(LinkedBlockingQueue<Capture> queue) throws Exception {
        var out = queue.poll(4, TimeUnit.SECONDS);
        assertNotNull(out);
        until(() -> out.samples != null);
        return out;
    }

    @Test void measuredPlaybackRefusesUnmutedGameAndStaysClosedWithoutSteps() {
        var trace = new FieldAudioTrace(System.nanoTime(), true, d -> {
            throw new IllegalStateException("Unexpected output");
        });
        try (var audio = new FieldPlayback(receiver(), trace)) {
            assertThrows(IllegalStateException.class, () -> audio.controls(SoundBank.empty(), "", .01f, 0, false));
            audio.controls(SoundBank.empty(), "", 0, 1, false);
            assertTrue(audio.receive(contact(1, true), 50));
            assertFalse(trace.player.active());
        }
    }

    private void measuredOutput(SoundBank bank, Path dir) throws Exception {
        var playing = new AtomicInteger();
        var trace = new FieldAudioTrace(System.nanoTime(), true, d -> new AudioOutput() {
            private boolean first = true;
            private float gain = 1;
            @Override public void play(short[] pcm, int rate) { fail(); }
            @Override public void gain(float value) { gain = value; }
            @Override public boolean playing() { return true; }
            @Override public void pause(boolean paused) { assertFalse(paused); }
            @Override public void close() { playing.incrementAndGet(); }
            @Override public void stream(Supplier<short[]> next, int rate) {
                if (gain != 0 || rate != 48_000) throw new IllegalStateException("Unexpected gain or rate");
                for (int i = first ? 3 : 1; i > 0; i--)
                    for (short value : next.get()) if (value != 0) { playing.compareAndSet(0, 1); break; }
                first = false;
            }
        });
        var audio = new FieldPlayback(receiver(), trace);
        try (audio) {
            audio.controls(bank, "", 0, 0, false);
            assertTrue(audio.receive(contact(1, true), 50));
            until(() -> playing.get() == 1);
            assertThrows(IllegalStateException.class, () -> trace.save(dir));
        }
        until(() -> !trace.player.active());
        assertEquals(2, playing.get());
        trace.save(dir);
        assertEquals("1\t1\t0\t0\t1\t1", audio.evidence());
        var drains = Files.readAllLines(dir.resolve("drains.tsv"));
        assertEquals(2, drains.size());
        assertTrue(drains.getLast().endsWith("\tSTARTED"));
        var stats = Files.readAllLines(dir.resolve("outputs.tsv"));
        assertEquals(2, stats.size());
        assertTrue(stats.getLast().endsWith("\t0"));
    }

    // Local authored recordings are optional in a public checkout. Never synthesize a missing clip.
    @TestFactory Stream<DynamicTest> localRecordings(@TempDir Path dir) throws Exception {
        String folder = System.getenv("MCEFT_TEST_FIELD_AUDIO");
        if (folder == null) return Stream.empty();
        var bank = SoundBank.load(Path.of(folder));
        assertTrue(bank.has("steps/concrete/walk") && bank.has("steps/wood/run"));
        return Stream.of(DynamicTest.dynamicTest("PCM, gains, mute, reload and device handoff", () -> stream(bank)),
                DynamicTest.dynamicTest("measured buffers stay silent until shutdown", () -> measuredOutput(bank, dir)),
                DynamicTest.dynamicTest("device failure stays quiet until a control change", () -> failure(bank)));
    }

    private void stream(SoundBank bank) throws Exception {
        var queue = new LinkedBlockingQueue<Capture>();
        var player = new PreviewPlayer(device -> {
            var out = new Capture(device);
            queue.add(out);
            return out;
        });
        var audio = new FieldPlayback(receiver(), player);
        try (audio) {
            audio.controls(bank, "a", 0, 1, false);
            assertTrue(audio.receive(contact(1, true), 50));
            audio.controls(bank, "a", 1, 0, false);
            assertTrue(audio.receive(contact(2, true), 100));
            audio.controls(bank, "a", 1, 1, true);
            assertTrue(audio.receive(contact(3, true), 150));
            assertFalse(player.active());
            audio.controls(bank, "a", .25f, .5f, false);
            var first = next(queue);
            assertEquals(.125f, first.gain);
            assertArrayEquals(new short[960], first.samples.get());
            checkRecording(audio, first, bank, contact(4, true));
            audio.controls(bank, "a", .5f, .5f, false);
            until(() -> first.gain == .25f);
            checkRecording(audio, first, bank, contact(5, false));
            assertTrue(audio.receive(contact(6, true), 300));
            audio.controls(bank, "b", 1, 1, false);
            var second = next(queue);
            assertTrue(first.closed);
            assertEquals("b", second.device);
            assertArrayEquals(new short[960], second.samples.get());
            assertTrue(audio.receive(contact(7, false), 350));
            audio.controls(SoundBank.empty(), "b", 1, 1, false);
            until(() -> second.closed && !player.active());
            assertTrue(audio.receive(contact(8, true), 400));
            audio.controls(bank, "b", 1, 1, false);
            var third = next(queue);
            assertArrayEquals(new short[960], third.samples.get());
            audio.controls(bank, "b", 0, 1, false);
            until(() -> third.closed && !player.active());
        }
        assertEquals("3\t8\t1\t3\t4\t3", audio.evidence());
        assertTrue(queue.isEmpty());
    }

    private void checkRecording(FieldPlayback audio, Capture output, SoundBank bank, FieldFootsteps.Contact contact) {
        var step = contact.step();
        var clip = bank.clip(StepMixer.key(step.surface(), step.gait()), step.sequence());
        assertTrue(audio.receive(contact, step.elapsedMs()));
        assertFalse(audio.receive(contact, step.elapsedMs()));
        int nonzero = 0;
        float filtered = 0;
        for (int start = 0; start < clip.length; start += 960) {
            short[] actual = output.samples.get();
            assertEquals(960, actual.length);
            var expected = new short[960];
            for (int i = 0; i < Math.min(960, clip.length - start); i++) {
                float value = clip[start + i];
                if (step.own()) filtered = value;
                else filtered += (.06f + .94f * step.gain()) * (value - filtered);
                expected[i] = (short) Math.clamp(Math.round(filtered * step.gain() * 32768), -32768, 32767);
                if (expected[i] != 0) nonzero++;
            }
            assertArrayEquals(expected, actual);
        }
        assertTrue(nonzero > 0);
        assertArrayEquals(new short[960], output.samples.get());
    }

    private void failure(SoundBank bank) throws Exception {
        var attempts = new AtomicInteger();
        var player = new PreviewPlayer(d -> {
            attempts.incrementAndGet();
            throw new IllegalStateException("simulated unavailable output");
        });
        try (var audio = new FieldPlayback(receiver(), player)) {
            audio.controls(bank, "a", 1, 1, false);
            until(() -> !player.active());
            for (int i = 0; i < 20; i++) audio.controls(bank, "a", 1, 1, false);
            assertEquals(1, attempts.get());
            audio.controls(bank, "b", 1, 1, false);
            until(() -> !player.active());
            assertEquals(2, attempts.get());
        }
    }
}
