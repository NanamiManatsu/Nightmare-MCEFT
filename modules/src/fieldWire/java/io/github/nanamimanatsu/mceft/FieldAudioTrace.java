package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.PreviewPlayer;
import io.github.nanamimanatsu.mceft.audio.output.AudioOutput;
import io.github.nanamimanatsu.mceft.audio.output.OpenAlOutput;
import io.github.nanamimanatsu.mceft.audio.step.StepMixer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.function.Supplier;

import static java.nio.file.StandardOpenOption.CREATE_NEW;

/** Isolated field trials only. The real mixer feeds the real device at source gain zero.
 * Store timing and counts, never PCM, device names or player identifiers. */
public final class FieldAudioTrace {
    private final long origin;
    private final boolean mix;
    private final List<SilentStream> outputs = new ArrayList<>();
    private final StringBuffer drains = new StringBuffer("ns\tstream\town\tbatch\tageNs\toutcome\n");
    private final StringBuffer interruptions = new StringBuffer("ns\tstream\tpreviousNs\tlastAudioNs\n");
    final PreviewPlayer player;

    public FieldAudioTrace(long origin, boolean mix) { this(origin, mix, OpenAlOutput::new); }

    FieldAudioTrace(long origin, boolean mix, Function<String, AudioOutput> open) {
        this.origin = origin;
        this.mix = mix;
        player = new PreviewPlayer(device -> {
            if (!mix) throw new IllegalStateException("Unexpected field output");
            var out = new SilentStream(open.apply(device), outputs.size() + 1);
            outputs.add(out);
            return out;
        });
    }

    private long now() { return System.nanoTime() - origin; }

    float bus(float master) {
        if (master != 0) throw new IllegalStateException("The isolated game must be muted");
        return mix ? 1 : 0;
    }

    StepMixer.Observer watch(int stream) {
        return (own, batch, age, outcome) -> drains.append(now() + "\t" + stream + "\t"
                + (own ? 1 : 0) + "\t" + batch + "\t" + age + "\t" + outcome + "\n");
    }

    public void save(Path dir) throws IOException {
        // active() synchronizes with the final close on the preview worker. Never block a frame on I/O there.
        if (player.active()) throw new IllegalStateException("Output still active at home");
        var rows = new StringBuilder("stream\topenNs\tstartNs\tcloseNs\tpolls\tblocks\tnonzero\tpeak"
                + "\tmaxGapNs\tstopped\tmulti\ttriple\tgain\n");
        int stream = 0;
        for (var out : outputs) rows.append(++stream).append('\t').append(out.row());
        Files.writeString(dir.resolve("outputs.tsv"), rows, CREATE_NEW);
        Files.writeString(dir.resolve("drains.tsv"), drains, CREATE_NEW);
        Files.writeString(dir.resolve("interruptions.tsv"), interruptions, CREATE_NEW);
    }

    private final class SilentStream implements AudioOutput {
        private final AudioOutput device;
        private final long open = now();
        private final int stream;
        private long start, close, previous, maxGap, lastAudio = -1;
        private int polls, blocks, nonzero, peak, stopped, multi, triple;
        private boolean muted;

        SilentStream(AudioOutput device, int stream) {
            this.device = device;
            this.stream = stream;
        }

        @Override public void gain(float ignored) {
            device.gain(0);
            muted = true;
        }

        @Override public void stream(Supplier<short[]> next, int rate) {
            if (!muted || rate != 48_000) throw new IllegalStateException("Unsafe trial output");
            int before = blocks;
            if (polls > 0 && !device.playing()) {
                // The poll detects a drained queue, not the exact instant playback ran out.
                interruptions.append(now() + "\t" + stream + "\t" + previous + "\t" + lastAudio + "\n");
                stopped++;
            }
            device.stream(() -> {
                long time = now();
                if (blocks == 0) start = time;
                else maxGap = Math.max(maxGap, time - previous);
                previous = time;
                short[] pcm = next.get();
                if (pcm.length != 960) throw new IllegalStateException("Unexpected block size");
                int high = 0;
                for (short value : pcm) high = Math.max(high, Math.abs((int) value));
                peak = Math.max(peak, high);
                if (high > 0) {
                    lastAudio = time;
                    nonzero++;
                }
                blocks++;
                return pcm;
            }, rate);
            int count = blocks - before;
            if (polls == 0 && count != 3 || count > 3)
                throw new IllegalStateException("Unexpected output priming");
            if (polls > 0 && count > 1) multi++;
            if (polls > 0 && count == 3) triple++;
            polls++;
        }

        @Override public void play(short[] pcm, int rate) { throw new IllegalStateException("Expected step stream"); }
        @Override public boolean playing() { return device.playing(); }
        @Override public void pause(boolean paused) { device.pause(paused); }
        @Override public void close() {
            device.close();
            close = now();
        }

        String row() {
            if (!muted || close == 0) throw new IllegalStateException("Unverified output");
            return open + "\t" + start + "\t" + close + "\t" + polls + "\t" + blocks + "\t" + nonzero
                    + "\t" + peak + "\t" + maxGap + "\t" + stopped + "\t" + multi + "\t" + triple + "\t0\n";
        }
    }
}
