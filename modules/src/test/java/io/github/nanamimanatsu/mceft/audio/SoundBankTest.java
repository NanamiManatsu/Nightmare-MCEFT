package io.github.nanamimanatsu.mceft.audio;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SoundBankTest {
    @TempDir Path root;

    // Only a few PCM frames per parser fixture. No playback or asset generation.
    private static byte[] pcm(int rate, int channels, int... values) {
        int size = values.length * 2;
        var b = ByteBuffer.allocate(44 + size).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46464952).putInt(36 + size).putInt(0x45564157);
        b.putInt(0x20746d66).putInt(16).putShort((short) 1).putShort((short) channels);
        b.putInt(rate).putInt(rate * 2 * channels).putShort((short) (2 * channels)).putShort((short) 16);
        b.putInt(0x61746164).putInt(size);
        for (int value : values) b.putShort((short) value);
        return b.array();
    }

    private void put(String relative, byte[] bytes) throws IOException {
        Path file = root.resolve(relative);
        Files.createDirectories(file.getParent());
        Files.write(file, bytes);
    }

    @Test void missingLibraryAndMissingKeysShareEmptyDataWithoutCreatingDirectories() throws IOException {
        var missing = root.resolve("absent");
        var bank = SoundBank.load(missing);
        assertFalse(Files.exists(missing));
        assertEquals(0, bank.count());
        assertFalse(bank.has("weather/rain"));
        assertTrue(bank.warnings().isEmpty());
        assertEquals(0, bank.clip("a", 0).length);
        assertSame(bank.clip("a", 0), SoundBank.empty().clip("b", Long.MIN_VALUE));
    }

    @Test void uiAndGearSupportDirectFilesAndVariantFolders() throws IOException {
        put("ui/place.wav", pcm(48000, 1, 5));
        put("ui/drag/first.wav", pcm(48000, 1, 25));
        put("gear/bag_open.wav", pcm(48000, 1, 15));
        assertEquals(Set.of("ui/place", "ui/drag", "gear/bag_open"), SoundBank.load(root).keys());
    }

    @Test void injectedClipsAreCopiedOnceAndRejectInvalidValues() {
        float[] data = {-1, 1};
        var bank = SoundBank.of(Map.of("breath/low", data));
        data[0] = 0;
        assertEquals(-1f, bank.clip("breath/low", 42)[0]);
        assertSame(bank.clip("breath/low", 42), bank.clip("breath/low", -1));
        assertThrows(UnsupportedOperationException.class, () -> bank.keys().clear());
        assertThrows(IllegalArgumentException.class, () -> SoundBank.of(Map.of("../a", data)));
        assertThrows(IllegalArgumentException.class, () -> SoundBank.of(Map.of("a", new float[0])));
        for (float bad : new float[]{-1.01f, 1.01f, Float.NaN, Float.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> SoundBank.of(Map.of("a", new float[]{bad})));
        }
    }

    @Test void deterministicVariantsUseSortedNamesAndDirectFilesUseTheSameKeys() throws IOException {
        put("steps/wood/walk/02.wav", pcm(48000, 1, 16384));
        put("steps/wood/walk/01.WAV", pcm(48000, 1, -32768, 32767));
        put("steps/metal/walk.wav", pcm(48000, 1, 0));
        put("weather/rain.wav", pcm(48000, 1, 1024));
        put("weather/rain/小雨.wav", pcm(48000, 1, 2048));
        put("breath/low/a.wav", pcm(48000, 1, 1024));
        put("alert.wav", pcm(48000, 1, 0));
        var bank = SoundBank.load(root);
        assertTrue(bank.warnings().isEmpty(), bank.warnings().toString());
        assertEquals(7, bank.count());
        assertEquals(Set.of("steps/wood/walk", "steps/metal/walk", "weather/rain", "breath/low", "alert"), bank.keys());
        String key = "steps/wood/walk";
        assertArrayEquals(new float[]{-1, 32767f / 32768}, bank.clip(key, 0));
        assertArrayEquals(new float[]{.5f}, bank.clip(key, -1));
        assertSame(bank.clip(key, 1), bank.clip(key, Long.MAX_VALUE));
        assertArrayEquals(bank.clip(key, 0), SoundBank.load(root).clip(key, Long.MIN_VALUE));
    }

    @Test void stereoMixingAndResamplingWorkAtCommonRates() throws IOException {
        put("stereo.wav", pcm(48000, 2, -32768, 32767, 8192, 24576));
        put("half.wav", pcm(24000, 1, 0, 16384));
        put("cd.wav", pcm(44100, 1, 1, 2, 3, 4, 5, 6, 7));
        put("double.wav", pcm(96000, 1, 0, 1, 2, 3));
        var bank = SoundBank.load(root);
        assertEquals(4, bank.count());
        assertArrayEquals(new float[]{-1f / 65536, .5f}, bank.clip("stereo", 0));
        assertArrayEquals(new float[]{0, .25f, .5f, .5f}, bank.clip("half", 0));
        assertEquals(8, bank.clip("cd", 0).length);
        assertEquals(2, bank.clip("double", 0).length);
    }

    @Test void manifestOnlyReferencesInventoriedFilesAndDecodesAliasesOnce() throws IOException {
        var dir = root.resolve("bank");
        put("bank/原始 文件/片段.wav", pcm(48000, 1, 1));
        put("other.wav", pcm(48000, 1, 2));
        Files.writeString(dir.resolve("sounds.tsv"), "\ufeff# 音效\n"
                + "steps/glass/walk\t原始 文件/片段.wav\n"
                + "steps/glass/walk\t原始 文件/片段.wav\n"
                + "steps/glass/run\t原始 文件/片段.wav\n"
                + "bad\t../other.wav\nbad\t" + root.resolve("other.wav") + "\n"
                + "../key\t原始 文件/片段.wav\nbad\tmissing.wav\n");
        var bank = SoundBank.load(dir);
        assertEquals(1, bank.count());
        assertEquals(Set.of("steps/glass/walk", "steps/glass/run"), bank.keys());
        assertSame(bank.clip("steps/glass/walk", 1), bank.clip("steps/glass/run", 0));
        assertEquals(4, bank.warnings().size());
        assertThrows(UnsupportedOperationException.class, () -> bank.warnings().clear());
    }

    @Test void privateJarOnlyDecodesTheActiveDirectory() throws IOException {
        var archive = root.resolve("local.jar");
        try (var fs = java.nio.file.FileSystems.newFileSystem(archive, Map.of("create", "true"))) {
            var active = Files.createDirectories(fs.getPath("/mceft/audio/active"));
            Files.write(active.resolve("take.wav"), pcm(48000, 1, 8192));
            Files.writeString(active.resolve("sounds.tsv"), "steps/metal/walk\ttake.wav\n");
            Files.write(active.resolveSibling("unused.wav"), pcm(48000, 1, 512));
        }
        try (var fs = java.nio.file.FileSystems.newFileSystem(archive)) {
            var bank = SoundBank.load(fs.getPath("/mceft/audio/active"));
            assertEquals(1, bank.count());
            assertArrayEquals(new float[]{.25f}, bank.clip("steps/metal/walk", 1));
            assertTrue(bank.warnings().isEmpty());
        }
    }

    @Test void recordingGainIsAppliedExactlyOnceAcrossAliases() throws IOException {
        put("take.wav", pcm(48000, 1, 16384));
        Files.writeString(root.resolve("sounds.tsv"), "a\ttake.wav\t0.6\nb\ttake.wav\t0.6\n"
                + "c\ttake.wav\tNaN\nd\ttake.wav\t33\ne\ttake.wav\twrong\nf\ttake.wav\t0.9\n");
        var bank = SoundBank.load(root);
        assertEquals(Set.of("a", "b"), bank.keys());
        assertSame(bank.clip("a", 0), bank.clip("b", 0));
        assertEquals(.3f, bank.clip("a", 0)[0]);
        assertEquals(4, bank.warnings().size());
    }

    @Test void boostingQuietRecordingsPreservesPeakRatios() throws IOException {
        put("take.wav", pcm(48000, 1, 2048, -4096));
        Files.writeString(root.resolve("sounds.tsv"), "weather/day\ttake.wav\t32\n");
        assertArrayEquals(new float[]{.5f, -1}, SoundBank.load(root).clip("weather/day", 0));
    }

    @Test void invalidFilesDoNotHideValidNeighborsOrExhaustDiagnostics() throws IOException {
        put("missing.wav", pcm(48000, 1));
        put("partial.wav", pcm(48000, 2, 0));
        put("channels.wav", pcm(44100, 3, 0, 0, 0));
        put("rate.wav", pcm(7999, 1, 0));
        put("invalid.ogg", new byte[]{0});
        byte[] broken = pcm(48000, 1, 0);
        ByteBuffer.wrap(broken).order(ByteOrder.LITTLE_ENDIAN).putInt(40, Integer.MAX_VALUE);
        put("length.wav", broken);
        put("valid.wav", pcm(48000, 1, 0));
        var bank = SoundBank.load(root);
        assertEquals(Set.of("valid"), bank.keys());
        assertEquals(6, bank.warnings().size());
        for (int i = 0; i < 70; i++) put("bad" + i + ".wav", new byte[0]);
        assertEquals(64, SoundBank.load(root).warnings().size());
    }
}
