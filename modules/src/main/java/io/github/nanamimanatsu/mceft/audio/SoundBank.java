package io.github.nanamimanatsu.mceft.audio;

import org.lwjgl.stb.STBVorbis;
import org.lwjgl.stb.STBVorbisInfo;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.regex.Pattern;

import static java.nio.file.FileVisitResult.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Private client effects, decoded once on load. Returned 48 kHz mono arrays are shared and read-only. */
public final class SoundBank {
    private static final int RATE = 48_000;
    private static final int MAX_FILES = 1024, MAX_FILE_BYTES = 24 << 20, MAX_BYTES = 256 << 20;
    private static final int MAX_FRAMES = (256 << 20) / Float.BYTES, MAX_SECONDS = 96;
    private static final Pattern KEY = Pattern.compile("[a-z0-9_-]+(?:/[a-z0-9_-]+)*");
    private static final float[] SILENT = new float[0];
    private static final SoundBank EMPTY = new SoundBank(Map.of(), 0, List.of());
    private final Map<String, List<float[]>> groups;
    private final int count;
    private final List<String> warnings;

    private SoundBank(Map<String, List<float[]>> groups, int count, List<String> warnings) {
        this.groups = Collections.unmodifiableMap(groups);
        this.count = count;
        this.warnings = List.copyOf(warnings);
    }

    public static SoundBank empty() { return EMPTY; }
    public boolean has(String key) { return groups.containsKey(key); }
    public Set<String> keys() { return groups.keySet(); }
    public int count() { return count; }
    public static Set<String> crossingKeys() { return MovementRecordings.crossingKeys(); }
    public List<String> warnings() { return warnings; }

    public float[] clip(String key, long seed) {
        var group = groups.get(key);
        return group == null ? SILENT : group.get(Math.floorMod(seed, group.size()));
    }

    public static SoundBank of(Map<String, float[]> clips) {
        if (clips.size() > MAX_FILES) throw new IllegalArgumentException("Too many clips");
        var groups = new TreeMap<String, List<float[]>>();
        int remaining = MAX_FRAMES;
        for (var entry : clips.entrySet()) {
            float[] data = entry.getValue();
            if (!valid(entry.getKey()) || data.length == 0 || data.length > RATE * MAX_SECONDS
                    || data.length > remaining) throw new IllegalArgumentException("Invalid clip");
            var copy = data.clone();
            for (float v : copy) if (!(v >= -1 && v <= 1)) throw new IllegalArgumentException("Invalid sample");
            groups.put(entry.getKey(), List.of(copy));
            remaining -= copy.length;
        }
        return new SoundBank(groups, groups.size(), List.of());
    }

    public static SoundBank load(Path directory) throws IOException {
        return load(directory, false);
    }

    /** The developer library and the bundled pack may use an adjacent, indexed reserve. */
    public static SoundBank loadPack(Path active) throws IOException {
        return load(active, active.getFileName() != null && active.getFileName().toString().equals("active"));
    }

    private static SoundBank load(Path directory, boolean indexed) throws IOException {
        if (Files.notExists(directory, NOFOLLOW_LINKS)) return EMPTY;
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) throw new IOException("音效目录无效");
        var loader = new Loader(directory);
        Files.walkFileTree(directory, Set.of(), 12, loader);
        return loader.decode(indexed);
    }

    private static boolean valid(String key) {
        return key.length() <= 128 && KEY.matcher(key).matches();
    }

    private static String automatic(String name) {
        String stem = name.substring(0, name.lastIndexOf('.'));
        int slash = stem.lastIndexOf('/');
        if (slash < 0) return stem;
        // A direct file at a known key depth, or a directory of arbitrarily named variants.
        int depth = stem.startsWith("steps/") ? 3
                : stem.startsWith("weather/") || stem.startsWith("breath/") ? 2 : 1;
        return stem.split("/", -1).length == depth ? stem : stem.substring(0, slash);
    }

    private static final class Loader extends SimpleFileVisitor<Path> {
        final Path root;
        final Map<String, Path> files = new TreeMap<>();
        final List<String> warnings = new ArrayList<>();
        final Map<String, Float> gains = new HashMap<>();
        Path manifest;
        int entries;

        Loader(Path root) { this.root = root; }

        void warn(String text) {
            if (warnings.size() < 64) warnings.add(text.substring(0, Math.min(128, text.length())).replaceAll("\\p{Cntrl}", " "));
        }

        @Override public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attr) throws IOException {
            if (++entries > 8192) throw new IOException("音效目录条目过多");
            if (attr.isOther() || attr.isSymbolicLink()) {
                warn("已跳过链接目录");
                return SKIP_SUBTREE;
            }
            return CONTINUE;
        }

        @Override public FileVisitResult visitFileFailed(Path file, IOException failure) throws IOException {
            if (file.equals(root)) throw failure;
            if (++entries > 8192) throw new IOException("音效目录条目过多");
            warn("无法访问 " + root.relativize(file));
            return CONTINUE;
        }

        @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attr) throws IOException {
            if (++entries > 8192) throw new IOException("音效目录条目过多");
            String name = root.relativize(file).toString().replace(file.getFileSystem().getSeparator(), "/");
            if (!attr.isRegularFile() || attr.isSymbolicLink() || name.contains("\\") || name.contains(":")) {
                warn("已跳过链接、特殊文件或过深目录 " + name);
            } else if (name.equals("sounds.tsv")) {
                manifest = file;
            } else if (audio(name)) {
                files.put(name, file);
            }
            return CONTINUE;
        }

        private static boolean audio(String name) {
            String lower = name.toLowerCase(Locale.ROOT);
            return lower.endsWith(".wav") || lower.endsWith(".ogg");
        }

        private byte[] read(Path path, int max) throws IOException {
            // JAR and NeoForge union file systems do not implement NOFOLLOW_LINKS on streams.
            boolean disk = path.getFileSystem() == java.nio.file.FileSystems.getDefault();
            try (var input = disk ? Files.newInputStream(path, NOFOLLOW_LINKS) : Files.newInputStream(path)) {
                byte[] bytes = input.readNBytes(max + 1);
                if (bytes.length > max) throw new IOException("文件超过容量限制");
                return bytes;
            }
        }

        // Resolve TSV entries exclusively against the no-follow inventory, never as arbitrary filesystem paths.
        private Map<String, Set<String>> bindings(boolean indexed) throws IOException {
            var result = new HashMap<String, Set<String>>();
            if (manifest == null) return result;
            byte[] raw = read(manifest, 256 << 10);
            boolean migrate = indexed && MovementRecordings.historicalTable(digest(raw));
            String text = new String(raw, StandardCharsets.UTF_8);
            if (text.startsWith("\ufeff")) text = text.substring(1);
            int number = 0;
            for (var lines = text.lines().iterator(); lines.hasNext();) {
                String line = lines.next();
                if (++number > 4096) throw new IOException("sounds.tsv 行数超过限制");
                if (line.isBlank() || line.startsWith("#")) continue;
                var fields = line.split("\t", -1);
                if (fields.length < 2 || fields.length > 3 || !valid(fields[0]) || !files.containsKey(fields[1])) {
                    warn("sounds.tsv 第 " + number + " 行键名或路径无效");
                    continue;
                }
                // All aliases share the same source recording and its gain.
                float gain;
                try {
                    gain = fields.length == 3 ? Float.parseFloat(fields[2]) : 1;
                } catch (NumberFormatException ex) {
                    gain = Float.NaN;
                }
                if (!(gain >= 0 && gain <= 32) || gains.getOrDefault(fields[1], gain) != gain) {
                    warn("sounds.tsv 第 " + number + " 行录音增益无效或冲突");
                    continue;
                }
                // In the original pack, the height curve supplies the whole landing level.
                if (migrate && fields[0].endsWith("/land")) gain = 1;
                gains.put(fields[1], gain);
                var keys = result.computeIfAbsent(fields[1], ignored -> new LinkedHashSet<>());
                if (!migrate || !fields[0].equals("steps/concrete/run") && !fields[0].equals("steps/asphalt/run"))
                    keys.add(fields[0]);
            }
            return result;
        }

        SoundBank decode(boolean indexed) throws IOException {
            var groups = new TreeMap<String, List<float[]>>();
            var selections = indexed ? movementIndex() : List.<MovementRecordings.Selection>of();
            var bindings = bindings(!selections.isEmpty());
            var shared = new HashMap<String, MovementRecordings.Selection>();
            for (var item : selections) if (item.active() != null) shared.put(item.active(), item);
            var prepared = new HashMap<String, Map<Float, float[]>>();
            int count = 0, attempts = 0, bytesLeft = MAX_BYTES, framesLeft = MAX_FRAMES;
            for (var file : files.entrySet()) {
                String name = file.getKey();
                var keys = bindings.get(name);
                if (keys == null) {
                    String key = automatic(name);
                    if (!valid(key)) {
                        warn("请在 sounds.tsv 绑定 " + name);
                        continue;
                    }
                    keys = Set.of(key);
                }
                if (++attempts > MAX_FILES || bytesLeft == 0 || framesLeft == 0) {
                    warn("音效文件数量或总容量超过限制");
                    break;
                }
                try {
                    long size = Files.readAttributes(file.getValue(), BasicFileAttributes.class, NOFOLLOW_LINKS).size();
                    if (size > MAX_FILE_BYTES || size > bytesLeft) {
                        warn("文件超过容量限制 " + name);
                        continue;
                    }
                    byte[] bytes = read(file.getValue(), (int) size);
                    bytesLeft -= bytes.length;
                    float[] clip;
                    try {
                        clip = name.toLowerCase(Locale.ROOT).endsWith(".wav")
                                ? wave(bytes, framesLeft) : Vorbis.decode(bytes, framesLeft);
                    } catch (IOException ex) {
                        warn(ex.getMessage() + " " + name);
                        continue;
                    }
                    framesLeft -= clip.length;
                    float gain = gains.getOrDefault(name, 1f);
                    // Resolve shared WAVs once, before a UI-specific boost. Identical
                    // levels share the same PCM, distinct gains count against the budget.
                    var item = shared.get(name);
                    if (item != null && digest(bytes).equals(item.hash())) {
                        var variants = new HashMap<Float, float[]>();
                        variants.put(gain, clip);
                        framesLeft = variants(item, clip, variants, framesLeft, Set.of());
                        prepared.put(name, variants);
                    }
                    if (gain != 1) {
                        // Limit a recording's gain as a whole to keep transients intact.
                        if (gain > 1) {
                            float peak = 0;
                            for (float v : clip) peak = Math.max(peak, Math.abs(v));
                            if (peak * gain > 1) gain = 1 / peak;
                        }
                        for (int i = 0; i < clip.length; i++) clip[i] *= gain;
                    }
                    for (var key : keys) groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(clip);
                    count++;
                } catch (IOException | IllegalArgumentException ex) {
                    warn("无法读取音效 " + name);
                } catch (LinkageError ex) {
                    warn("Vorbis 解码器不可用 " + name);
                }
            }
            if (!selections.isEmpty()) {
                // The indexed reserve adds 199 short clips (24.42 MiB of mono PCM).
                // Keep the same file, byte and decoded-frame limits for arbitrary loose packs.
                count += movements(groups, selections, prepared, MAX_FILES + 200 - attempts, bytesLeft,
                        framesLeft + (32 << 20) / Float.BYTES);
                MovementRecordings.linkCrossings(groups);
            }
            return new SoundBank(groups, count, warnings);
        }

        private static String digest(byte[] bytes) {
            try {
                return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
            } catch (NoSuchAlgorithmException ex) {
                throw new IllegalStateException(ex);
            }
        }

        private Collection<MovementRecordings.Selection> movementIndex() {
            Path index = root.resolveSibling("index.tsv");
            if (!Files.isRegularFile(index, NOFOLLOW_LINKS)) return List.of();
            try {
                String text = new String(read(index, 2 << 20), StandardCharsets.UTF_8);
                if (text.startsWith("\ufeff")) text = text.substring(1);
                return MovementRecordings.select(text, this::warn);
            } catch (IOException ex) {
                warn("无法读取动作录音索引");
                return List.of();
            }
        }

        private int variants(MovementRecordings.Selection item, float[] clip, Map<Float, float[]> variants,
                             int framesLeft, Set<String> provided) {
            for (var entry : item.gains().entrySet()) {
                float gain = entry.getValue();
                if (provided.contains(entry.getKey()) || variants.containsKey(gain)) continue;
                if (clip.length > framesLeft) {
                    warn("动作采样超过解码总量限制 " + item.name());
                    break;
                }
                framesLeft -= clip.length;
                float[] audio = gain == 1 && variants.isEmpty() ? clip : clip.clone();
                if (gain != 1) for (int i = 0; i < audio.length; i++) audio[i] *= gain;
                variants.put(gain, audio);
            }
            return framesLeft;
        }

        private int movements(Map<String, List<float[]>> groups, Collection<MovementRecordings.Selection> selections,
                              Map<String, Map<Float, float[]>> prepared, int slots, int bytesLeft, int framesLeft) {
            Path reserve = root.resolveSibling("reserve");
            boolean hasReserve = Files.isDirectory(reserve, NOFOLLOW_LINKS);
            var provided = Set.copyOf(groups.keySet());
            int count = 0;
            for (var item : selections) {
                if (provided.containsAll(item.gains().keySet())) continue;
                Map<Float, float[]> variants;
                if (item.active() != null) {
                    variants = prepared.get(item.active());
                    if (variants == null) {
                        warn("无法核对启用目录内的动作录音 " + item.name());
                        continue;
                    }
                } else {
                    if (!hasReserve) continue;
                    if (slots-- <= 0 || bytesLeft == 0 || framesLeft == 0) {
                        warn("动作录音超过音效库容量");
                        break;
                    }
                    Path path = reserve.resolve(item.hash() + ".wav");
                    try {
                        var attr = Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW_LINKS);
                        if (!attr.isRegularFile() || attr.size() > Math.min(bytesLeft, MAX_FILE_BYTES))
                            throw new IOException("无效录音文件");
                        byte[] bytes = read(path, (int) attr.size());
                        bytesLeft -= bytes.length;
                        if (!digest(bytes).equals(item.hash())) throw new IOException("录音校验失败");
                        variants = new HashMap<>();
                        framesLeft = variants(item, wave(bytes, framesLeft), variants, framesLeft, provided);
                        count++;
                    } catch (IOException | IllegalArgumentException ex) {
                        warn("无法载入动作录音 " + item.name());
                        continue;
                    }
                }
                for (var entry : item.gains().entrySet()) {
                    if (provided.contains(entry.getKey())) continue;
                    var audio = variants.get(entry.getValue());
                    if (audio != null) groups.computeIfAbsent(entry.getKey(), ignored -> new ArrayList<>()).add(audio);
                }
            }
            return count;
        }
    }

    private static int length(int channels, int rate, int frames, int remaining) throws IOException {
        if (channels < 1 || channels > 2 || rate < 8000 || rate > 96_000 || frames < 1
                || frames > MAX_SECONDS * rate) throw new IOException("不支持的音效参数");
        int result = (int) Math.max(1, Math.round((double) frames * RATE / rate));
        if (result > remaining) throw new IOException("解码总量超过限制");
        return result;
    }

    private static float[] wave(byte[] bytes, int remaining) throws IOException {
        var b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        if (bytes.length < 12 || b.getInt() != 0x46464952 || b.getInt() != bytes.length - 8
                || b.getInt() != 0x45564157) throw new IOException("非 RIFF WAVE");
        int channels = 0, rate = 0, start = -1, size = 0;
        while (b.hasRemaining()) {
            if (b.remaining() < 8) throw new IOException("WAV 文件截断");
            int type = b.getInt(), n = b.getInt();
            if (n < 0 || n > b.remaining() - (n & 1)) throw new IOException("WAV 数据块越界");
            int next = b.position() + n + (n & 1);
            if (type == 0x20746d66) { // fmt
                if (n < 16 || channels != 0 || b.getShort() != 1) throw new IOException("需要 PCM 格式");
                channels = b.getShort();
                rate = b.getInt();
                if ((channels != 1 && channels != 2) || b.getInt() != rate * channels * 2
                        || b.getShort() != channels * 2 || b.getShort() != 16) throw new IOException("需要 PCM16");
            } else if (type == 0x61746164) { // data
                if (start != -1) throw new IOException("重复 WAV 数据块");
                start = b.position();
                size = n;
            }
            b.position(next);
        }
        if (channels == 0 || start < 0 || size % (2 * channels) != 0) throw new IOException("缺少完整 PCM 帧");
        int frames = size / (2 * channels);
        int target = length(channels, rate, frames, remaining);
        float[] mono = new float[frames];
        b.position(start);
        for (int i = 0; i < frames; i++) {
            int sample = b.getShort();
            mono[i] = channels == 1 ? sample / 32768f : (sample + b.getShort()) / 65536f;
        }
        return convert(mono, rate, target);
    }

    private static float[] convert(float[] input, int rate, int length) {
        if (rate == RATE) return input;
        float[] output = new float[length];
        for (int i = 0; i < length; i++) {
            double position = (double) i * rate / RATE;
            int index = (int) position;
            float a = input[index];
            float b = input[Math.min(index + 1, input.length - 1)];
            output[i] = a + (b - a) * (float) (position - index);
        }
        return output;
    }

    /** Keep STB optional for standalone WAV tools. Bound output before allocating decoded samples. */
    private static final class Vorbis {
        static float[] decode(byte[] bytes, int remaining) throws IOException {
            if (bytes.length < 27 || ByteBuffer.wrap(bytes).getInt() != 0x4f676753) throw new IOException("非 Ogg");
            try (var stack = MemoryStack.stackPush()) {
                var data = MemoryUtil.memAlloc(bytes.length);
                long handle = 0;
                try {
                    data.put(bytes).flip();
                    handle = STBVorbis.stb_vorbis_open_memory(data, stack.mallocInt(1), null);
                    if (handle == 0) throw new IOException("无效 Vorbis");
                    var info = STBVorbis.stb_vorbis_get_info(handle, STBVorbisInfo.malloc(stack));
                    int channels = info.channels(), rate = info.sample_rate();
                    int frames = STBVorbis.stb_vorbis_stream_length_in_samples(handle);
                    int target = length(channels, rate, frames, remaining);
                    float[] mono = new float[frames];
                    var block = stack.mallocFloat(1024 * channels);
                    for (int start = 0; start < frames;) {
                        int n = STBVorbis.stb_vorbis_get_samples_float_interleaved(handle, channels, block);
                        if (n <= 0 || n > frames - start) throw new IOException("Vorbis 长度不符");
                        for (int i = 0; i < n; i++) {
                            float v = channels == 1 ? block.get(i) : (block.get(2 * i) + block.get(2 * i + 1)) * .5f;
                            if (!Float.isFinite(v)) throw new IOException("无效 Vorbis 采样");
                            mono[start++] = Math.clamp(v, -1f, 1f);
                        }
                    }
                    return convert(mono, rate, target);
                } finally {
                    if (handle != 0) STBVorbis.stb_vorbis_close(handle);
                    MemoryUtil.memFree(data);
                }
            }
        }
    }
}
