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

    private static String reserved(Path dir, String source, int value) throws Exception {
        var bytes = pcm(48000, 1, value);
        var sha = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        Files.write(Files.createDirectories(dir.resolve("reserve")).resolve(sha + ".wav"), bytes);
        return "footsteps/audio/" + source + ".wav\treserve/" + sha + ".wav\t" + sha + "\n";
    }

    @Test void indexedPackHonoursTheRealGroupKeysAndExplicitOverrides() throws Exception {
        var active = Files.createDirectory(root.resolve("active"));
        var table = reserved(root, "pronesoundbank/prone_concrete2", 16384)
                + reserved(root, "pronesoundbank/prone_concrete1", 8192)
                + reserved(root, "sounds/soil_prone_01", 4096)
                + reserved(root, "sounds/prone_wood1", -8192)
                + reserved(root, "sounds/bodydrop_concrete1", 512)
                + reserved(root, "sounds/prone_metal_thin1", 256);
        Files.writeString(root.resolve("index.tsv"), table);
        assertEquals(0, SoundBank.load(active).count());
        var bank = SoundBank.loadPack(active);
        assertEquals(6, bank.count());
        assertEquals(8, bank.keys().size());
        assertEquals(.0078125f, bank.clip("steps/garbage_metal/crawl", 0)[0]);
        assertSame(bank.clip("steps/wood/crawl", 0), bank.clip("steps/wood_thick/crawl", 0));
        assertEquals(.015625f, bank.clip("steps/concrete/prone_drop", 0)[0]);
        assertTrue(bank.warnings().isEmpty());
        assertEquals(.175f, bank.clip("steps/concrete/crawl", 0)[0]);
        assertEquals(.35f, bank.clip("steps/concrete/crawl", 1)[0]);
        assertSame(bank.clip("steps/wood/crawl", 0), bank.clip("steps/wood_thin/crawl", 0));
        assertEquals(.0875f, bank.clip("steps/soil/crawl", 0)[0]);
        assertEquals(.125f, bank.clip("steps/swamp/crawl", 0)[0]);
        put("active/steps/wood/crawl.wav", pcm(48000, 1, 8192));
        bank = SoundBank.loadPack(active);
        assertEquals(.25f, bank.clip("steps/wood/crawl", 1)[0]);
        assertEquals(-.25f, bank.clip("steps/wood_thin/crawl", 1)[0]);
    }

    @Test void approvedActiveAliasesVerifyTheBytesAndDoNotInheritUiGainOrCountTwice() throws Exception {
        var active = Files.createDirectory(root.resolve("active"));
        byte[] bytes = pcm(48000, 1, 8192);
        put("active/samples/gear_stereo22.wav", bytes);
        Files.writeString(active.resolve("sounds.tsv"), "ui/drag\tsamples/gear_stereo22.wav\t1.35\n");
        String sha = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
        String entry = "footsteps/audio/sounds/gear_stereo22.wav\tactive/samples/gear_stereo22.wav\t" + sha;
        Files.writeString(root.resolve("index.tsv"), entry);
        var bank = SoundBank.loadPack(active);
        assertEquals(1, bank.count());
        assertTrue(bank.warnings().isEmpty());
        assertEquals(.3375f, bank.clip("ui/drag", 0)[0]);
        assertEquals(.25f, bank.clip("gear/move", 0)[0]);
        for (var bad : java.util.List.of(entry.replace(sha, "a".repeat(64)),
                entry.replace("active/samples/", "active/../samples/"),
                entry.replace("active/samples/gear_stereo22", "active/samples/gear_stereo21"))) {
            Files.writeString(root.resolve("index.tsv"), bad);
            var rejected = SoundBank.loadPack(active);
            assertFalse(rejected.has("gear/move"));
            assertTrue(rejected.has("ui/drag"));
            assertFalse(rejected.warnings().isEmpty());
        }
    }

    @Test void movementLayersKeepTheirOwnRecordingsAndGains() throws Exception {
        var active = Files.createDirectory(root.resolve("active"));
        String rows = reserved(root, "sounds/run_wood_01", 16384)
                + reserved(root, "sounds/run_wood_11", 8192)
                + reserved(root, "sounds/gear_stereo1", 16384)
                + reserved(root, "sounds/gear_fast_stereo11", 8192)
                + reserved(root, "sounds/gear_vault_stereo1", 1024)
                + reserved(root, "sounds/soil_bodydrop_01", 4096);
        Files.writeString(root.resolve("index.tsv"), rows);
        var bank = SoundBank.loadPack(active);
        assertTrue(bank.warnings().isEmpty());
        assertEquals(5, bank.count());
        assertEquals(.0125f, bank.clip("gear/vault", 0)[0]);
        assertEquals(.34f, bank.clip("steps/wood/brisk", 1)[0]);
        assertEquals(.5f, bank.clip("gear/move", 0)[0]);
        assertEquals(.25f, bank.clip("gear/shift", 0)[0]);
        assertEquals(.125f, bank.clip("steps/soil/prone_drop", 0)[0]);
        assertEquals(.125f, bank.clip("steps/swamp/prone_drop", 0)[0]);
        assertFalse(bank.has("steps/wood/run"));
        assertFalse(bank.has("steps/swamp/brisk"));
        put("active/steps/wood/brisk.wav", pcm(48000, 1, 4096));
        assertEquals(.125f, SoundBank.loadPack(active).clip("steps/wood/brisk", 1)[0]);
    }

    @Test void surfaceReferencesAreSpecificAndNeverReplaceCustomKeys() throws Exception {
        var active = Files.createDirectory(root.resolve("active"));
        String rows = reserved(root, "sounds/stop_asphalt_01", 8192)
                + reserved(root, "sounds/sprint_asphalt_03", 4096)
                + reserved(root, "sounds/swamp_walk_06", 4096)
                + reserved(root, "sounds/prone_metal_thin_01", 2048)
                + reserved(root, "sounds/prone_metal_thin1", 1024)
                + reserved(root, "sounds/walk_wood_12", 512)
                + reserved(root, "sounds/vault_land_wood_thick_20_01", 16384)
                + reserved(root, "sounds/vault_land_plastic_03", 8192);
        Files.writeString(root.resolve("index.tsv"), rows);
        var bank = SoundBank.loadPack(active);
        assertTrue(bank.warnings().isEmpty());
        assertEquals(.17f, bank.clip("steps/concrete/stop", 0)[0]);
        assertEquals(.085f, bank.clip("steps/concrete/run", 0)[0]);
        assertFalse(bank.has("steps/asphalt/run"));
        assertEquals(.085f, bank.clip("steps/swamp/crouch", 0)[0]);
        assertEquals(.0625f, bank.clip("steps/metal_thin/crawl", 0)[0]);
        assertEquals(.03125f, bank.clip("steps/garbage_metal/crawl", 0)[0]);
        assertTrue(bank.has("steps/wood_thick/crouch"));
        assertFalse(bank.has("steps/wood_thick/walk"));
        assertSame(bank.clip("steps/wood/land_soft", 0), bank.clip("steps/wood_thick/land_soft", 0));
        assertEquals(.5f, bank.clip("steps/wood/land_soft", 0)[0]);
        assertEquals(.25f, bank.clip("steps/plastic/land_soft", 0)[0]);
        put("active/samples/custom.wav", pcm(48000, 1, 8192));
        Files.writeString(active.resolve("sounds.tsv"), "steps/concrete/run\tsamples/custom.wav\t0.5\n");
        var custom = SoundBank.loadPack(active);
        assertEquals(.125f, custom.clip("steps/concrete/run", 1)[0]);
    }

    @Test void takeoffsUseExactSurfaceGroupsAndExplicitKeysWin() throws Exception {
        var active = Files.createDirectory(root.resolve("active"));
        var table = reserved(root, "sounds/jump_concrete1", 8192)
                + reserved(root, "sounds/jump_whole_glass_01", 4096)
                + reserved(root, "sounds/jump_metal_thin_10", 16384)
                + reserved(root, "sounds/soil_jump_01", 1024)
                + reserved(root, "sounds/jump_proflist_01", 512)
                + reserved(root, "sounds/jump_metal_thin_010", 256);
        Files.writeString(root.resolve("index.tsv"), table);
        var bank = SoundBank.loadPack(active);
        assertEquals(5, bank.count());
        assertEquals(6, bank.keys().size());
        assertEquals(.009375f, bank.clip("steps/garbage_metal/jump", 0)[0]);
        assertEquals(.15f, bank.clip("steps/concrete/jump", 0)[0]);
        assertEquals(.1f, bank.clip("steps/whole_glass/jump", 0)[0]);
        assertEquals(.3f, bank.clip("steps/metal_thin/jump", 0)[0]);
        assertSame(bank.clip("steps/soil/jump", 0), bank.clip("steps/swamp/jump", 0));
        put("active/steps/concrete/jump.wav", pcm(48000, 1, 16384));
        assertEquals(.5f, SoundBank.loadPack(active).clip("steps/concrete/jump", 1)[0]);
    }

    @Test void invalidIndexDigestOrPathCannotSupplyAudioOrDisableOtherKeys() throws Exception {
        var active = Files.createDirectory(root.resolve("active"));
        var good = reserved(root, "sounds/prone_wood1", 8192);
        var bad = reserved(root, "sounds/prone_grasslow_01", 4096);
        Files.write(root.resolve(bad.split("\t")[1]), pcm(48000, 1, 2));
        Files.writeString(root.resolve("index.tsv"), good + good + bad
                + good.replace("wood1", "glass_01").replace("reserve/", "../reserve/"));
        var bank = SoundBank.loadPack(active);
        assertEquals(1, bank.count());
        assertEquals(3, bank.warnings().size());
        assertEquals(Set.of("steps/wood/crawl", "steps/wood_thin/crawl", "steps/wood_thick/crawl"), bank.keys());
        assertFalse(bank.has("steps/grass/crawl"));
        assertFalse(bank.has("steps/glass/crawl"));
    }

    @Test void optedInArchiveReadsOnlyIndexedMovement() throws Exception {
        var archive = root.resolve("pack.jar");
        try (var fs = java.nio.file.FileSystems.newFileSystem(archive, Map.of("create", "true"))) {
            var dir = Files.createDirectories(fs.getPath("/mceft/audio"));
            Files.createDirectory(dir.resolve("active"));
            Files.writeString(dir.resolve("index.tsv"), reserved(dir, "sounds/snow_prone_01", 8192));
            Files.write(dir.resolve("reserve/other.wav"), pcm(48000, 1, 1));
        }
        try (var fs = java.nio.file.FileSystems.newFileSystem(archive)) {
            var bank = SoundBank.loadPack(fs.getPath("/mceft/audio/active"));
            assertEquals(1, bank.count());
            assertEquals(.15f, bank.clip("steps/snow/crawl", 5)[0]);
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
