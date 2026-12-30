package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.FieldAudioTrace;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.sounds.SoundSource;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.function.Supplier;

import static java.nio.file.StandardOpenOption.CREATE_NEW;

/** One isolated controls client. Keep the measured loop free of file writes apart from the existing pictures. */
final class FrameTrial {
    private final String mode = System.getProperty("mceft.trial.frames");
    private final StringBuilder rows = new StringBuilder("ns\tgapNs\trenderNs\tstage\tactive\tshots\tshotNs\theap\n");
    private long origin, uptime, pre, first, previous, shotNs, reloadStart, reloadEnd;
    private int shots, width, height, count;
    private boolean finished;
    private FieldAudioTrace audio;

    void listen(boolean isolated, Supplier<String> stage) {
        if (mode == null) return;
        if (!isolated || !Set.of("empty", "muted", "mix").contains(mode))
            throw new IllegalArgumentException("Use one isolated personal navigation client");
        var runtime = ManagementFactory.getRuntimeMXBean();
        uptime = runtime.getUptime();
        origin = System.nanoTime();
        audio = new FieldAudioTrace(origin, mode.equals("mix"));
        NeoForge.EVENT_BUS.addListener((RenderFrameEvent.Pre event) -> pre = now());
        NeoForge.EVENT_BUS.addListener((RenderFrameEvent.Post event) -> {
            if (!finished) frame(stage.get());
        });
    }

    FieldAudioTrace audio() { return audio; }
    private long now() { return System.nanoTime() - origin; }

    private void frame(String stage) {
        long end = now();
        if (stage == null) return;
        var mc = Minecraft.getInstance();
        var window = mc.getWindow();
        if (previous == 0) {
            var jvm = Runtime.getRuntime();
            if (jvm.maxMemory() != 4L * 1024 * 1024 * 1024 || jvm.availableProcessors() != 4)
                throw new IllegalStateException("Unexpected client JVM limits");
            first = end;
            width = window.getWidth();
            height = window.getHeight();
        }
        if (window.getWidth() != width || window.getHeight() != height || window.getFramerateLimit() != 120
                || mc.options.guiScale().get() != 2 || mc.options.renderDistance().get() != 4
                || mc.options.simulationDistance().get() != 5 || mc.options.framerateLimit().get() != 120
                || mc.options.enableVsync().get() || !mc.options.getCameraType().isFirstPerson()
                || mc.options.getSoundSourceVolume(SoundSource.MASTER) != 0)
            throw new IllegalStateException("Unstable frame settings");
        // The interval includes the previous present and FPS limiter, input, client ticks and this CPU render.
        if (previous != 0) {
            if (reloadStart != 0 && (reloadEnd == 0 || previous < reloadEnd)) stage = "RELOAD";
            var jvm = Runtime.getRuntime();
            count++;
            rows.append(end).append('\t').append(end - previous).append('\t').append(end - pre).append('\t')
                    .append(stage).append('\t').append(mc.isWindowActive() ? 1 : 0).append('\t')
                    .append(shots).append('\t').append(shotNs).append('\t')
                    .append(jvm.totalMemory() - jvm.freeMemory()).append('\n');
        }
        previous = end;
        shots = 0;
        shotNs = 0;
    }

    void startReload() { if (mode != null) reloadStart = now(); }
    void finishReload() { if (mode != null) reloadEnd = now(); }

    void picture(Minecraft mc, Path file) throws IOException {
        long start = mode == null ? 0 : now();
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(file);
        }
        if (mode != null) {
            shotNs += now() - start;
            shots++;
        }
    }

    void save(Path dir) throws IOException {
        if (mode == null) return;
        finished = true;
        if (shots != 0 || reloadEnd <= reloadStart || previous < reloadEnd)
            throw new IllegalStateException("Incomplete route");
        audio.save(dir);
        Files.writeString(dir.resolve("frames.tsv"), rows, CREATE_NEW);
        Files.writeString(dir.resolve("frame-run.tsv"), mode + "\t" + uptime + "\t" + width + "\t" + height
                + "\t120\t" + reloadStart + "\t" + reloadEnd + "\t" + first + "\t" + previous
                + "\t" + count + "\n", CREATE_NEW);
    }
}
