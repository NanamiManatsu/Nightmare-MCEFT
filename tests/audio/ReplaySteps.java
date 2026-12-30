import io.github.nanamimanatsu.mceft.audio.SoundBank;
import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.StepMixer;
import io.github.nanamimanatsu.mceft.audio.step.Surface;

import javax.sound.sampled.*;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;

/** Play the actual contact timeline into the production mixer, without opening a device. */
public final class ReplaySteps {
    private static final int RATE = 48_000;
    private record Hit(int sequence, int millis, Surface surface, Gait gait, float[] clip) {}

    public static void main(String[] args) throws IOException {
        if (args.length != 2) throw new IllegalArgumentException("Expected active directory or private JAR, then trial directory");
        Path source = Path.of(args[0]), trial = Path.of(args[1]);
        if (!Files.readString(trial.resolve("route.ok")).strip().equals("passed")) throw new IOException("Incomplete trial");
        SoundBank bank;
        if (Files.isDirectory(source)) bank = SoundBank.loadPack(source);
        else try (var archive = FileSystems.newFileSystem(source)) {
            bank = SoundBank.loadPack(archive.getPath("/mceft/audio/active"));
        }
        if (!bank.warnings().isEmpty()) throw new IOException(bank.warnings().toString());
        Path target = Path.of("modules/build/reports/audio-preview/steps").resolve(trial.toRealPath().getFileName());
        Files.createDirectories(target);
        var totals = new EnumMap<Gait, Integer>(Gait.class);
        int routes = 0;
        try (var entries = Files.list(trial)) {
            for (var path : entries.filter(f -> f.getFileName().toString().matches("[A-Z][A-Z0-9_]*\\.tsv")).sorted().toList()) {
                var hits = read(path, bank);
                var file = target.resolve(path.getFileName().toString().replace(".tsv", ".wav"));
                write(file, mix(bank, hits));
                routes++;
                for (var hit : hits) totals.merge(hit.gait, 1, Integer::sum);
                System.out.println(file.getFileName() + " " + hits.size());
            }
        }
        if (routes == 0) throw new IOException("No depot traces");
        System.out.println("routes=" + routes + " clips=" + bank.count() + " contacts=" + totals);
    }

    private static List<Hit> read(Path path, SoundBank bank) throws IOException {
        var hits = new ArrayList<Hit>();
        try (var input = Files.newBufferedReader(path)) {
            var header = Arrays.asList(input.readLine().split("\t"));
            int seq = header.indexOf("step"), ms = header.indexOf("step_ms");
            int floor = header.indexOf("surface"), gait = header.indexOf("gait");
            int first = -1;
            for (String line; (line = input.readLine()) != null;) {
                var row = line.split("\t");
                int n = Integer.parseInt(row[seq]);
                if (n == hits.size()) continue;
                if (n != hits.size() + 1) throw new IOException("Lost contact in " + path);
                int time = Integer.parseInt(row[ms]);
                if (first < 0) first = time;
                int offset = time - first + 100;
                if (time < 0 || offset > 120_000 || !hits.isEmpty() && offset - hits.getLast().millis < 135)
                    throw new IOException("Invalid contact time in " + path);
                var surface = Surface.parse(row[floor]);
                var action = Gait.valueOf(row[gait]);
                var key = StepMixer.key(surface, action);
                var clip = bank.clip(key, n);
                float peak = 0;
                for (float v : clip) peak = Math.max(peak, Math.abs(v));
                if (!(peak > 1f / 32768)) throw new IOException("Missing or silent " + key + " #" + n);
                hits.add(new Hit(n, offset, surface, action, clip));
            }
        }
        if (hits.isEmpty()) throw new IOException("No contacts in " + path);
        return hits;
    }

    private static short[] mix(SoundBank bank, List<Hit> hits) throws IOException {
        int length = hits.stream().mapToInt(h -> h.millis * 48 + h.clip.length).max().orElseThrow();
        var expected = new float[length];
        var mixer = new StepMixer(bank);
        var pcm = new short[length];
        int at = 0;
        for (var hit : hits) {
            int start = hit.millis * 48;
            render(mixer, pcm, at, start);
            mixer.offer(hit.surface, hit.gait, hit.sequence, 1, true);
            for (int i = 0; i < hit.clip.length; i++) expected[start + i] += hit.clip[i];
            at = start;
        }
        render(mixer, pcm, at, length);
        for (int i = 0; i < length; i++) {
            int reference = Math.round(expected[i] * 32768f);
            if (reference < Short.MIN_VALUE || reference > Short.MAX_VALUE) throw new IOException("Clipping at frame " + i);
            if (Math.abs(reference - pcm[i]) > 1) throw new IOException("Mixer mismatch at frame " + i);
        }
        return pcm;
    }

    private static void render(StepMixer mixer, short[] pcm, int start, int end) {
        while (start < end) {
            var buffer = new short[Math.min(end - start, 960)];
            mixer.mix(buffer, 0, 1);
            System.arraycopy(buffer, 0, pcm, start, buffer.length);
            start += buffer.length;
        }
    }

    private static void write(Path path, short[] pcm) throws IOException {
        var data = ByteBuffer.allocate(pcm.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        data.asShortBuffer().put(pcm);
        var format = new AudioFormat(RATE, 16, 1, true, false);
        try (var stream = new AudioInputStream(new ByteArrayInputStream(data.array()), format, pcm.length)) {
            AudioSystem.write(stream, AudioFileFormat.Type.WAVE, path.toFile());
        }
    }
}
