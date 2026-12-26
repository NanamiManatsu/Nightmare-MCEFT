import io.github.nanamimanatsu.mceft.audio.ListeningRoute;
import io.github.nanamimanatsu.mceft.audio.SoundBank;

import javax.sound.sampled.AudioFileFormat;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** Run from the repository root with the private sound bank directory as the only argument. */
public final class ExportListeningRoute {
    public static void main(String[] args) throws IOException {
        if (args.length != 1 || args[0].isBlank()) {
            throw new IllegalArgumentException("请提供本地声音目录参数");
        }
        Path source = Path.of(args[0]);
        if (!Files.isDirectory(source)) throw new IOException("本地声音目录不存在");
        var bank = SoundBank.load(source);
        bank.warnings().forEach(System.err::println);
        var folder = Path.of("modules/build/reports/audio-preview/recordings");
        var format = new AudioFormat(ListeningRoute.RATE, 16, 1, true, false);
        int written = 0;
        for (var mode : ListeningRoute.Mode.values()) {
            short[] samples = ListeningRoute.render(mode, bank);
            if (silent(samples)) {
                System.err.println("已跳过没有可听采样的模式 " + mode);
                continue;
            }
            Files.createDirectories(folder);
            var bytes = ByteBuffer.allocate(samples.length * 2).order(ByteOrder.LITTLE_ENDIAN);
            bytes.asShortBuffer().put(samples);
            var file = folder.resolve(mode.name().toLowerCase(Locale.ROOT) + ".wav");
            try (var stream = new AudioInputStream(new ByteArrayInputStream(bytes.array()), format, samples.length)) {
                AudioSystem.write(stream, AudioFileFormat.Type.WAVE, file.toFile());
            }
            System.out.println(file);
            written++;
        }
        if (written == 0) throw new IOException("没有可供试听的本地采样，未写入文件");
    }

    private static boolean silent(short[] samples) {
        for (short sample : samples) if (sample != 0) return false;
        return true;
    }
}
