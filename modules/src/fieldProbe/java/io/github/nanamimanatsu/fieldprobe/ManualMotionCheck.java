package io.github.nanamimanatsu.fieldprobe;

import net.minecraft.world.phys.Vec3;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static io.github.nanamimanatsu.fieldprobe.ControlExercise.key;
import static io.github.nanamimanatsu.fieldprobe.FieldProbe.check;
import static org.lwjgl.glfw.GLFW.*;

/** Explicit --verify motion only. Inject between regular samples, tracing both paths in the same frame. */
final class ManualMotionCheck {
    private final StringBuilder trace = new StringBuilder("ns\tevent\tms\tx\tz\trawX\trawZ\n");
    private long since;
    private int phase;

    boolean advance(PeerProtocol.Update view) {
        if (since == 0) since = System.nanoTime();
        if (phase < 6 && elapsed() > 6_000) {
            // Exit via the usual confirmation so even a stalled route leaves a trace for diagnosis.
            com.mojang.logging.LogUtils.getLogger().warn("Manual motion stalled phase={} x={} z={}", phase, view.x(), view.z());
            return true;
        }
        if (phase != 6 || elapsed() < 550) return false;
        check(view.x() > 2 && view.z() < 7, "motion check did not turn");
        return true;
    }

    private long elapsed() { return (System.nanoTime() - since) / 1_000_000; }

    void steer(PeerProtocol.Update view) {
        if (since == 0 || phase == 6) return;
        switch (phase) {
            case 0 -> {
                if (elapsed() < 8) return;
                change(view, "start", 0, GLFW_KEY_W);
            }
            case 1 -> {
                if (view.x() < 4.1) return;
                change(view, "release", GLFW_KEY_W, 0);
            }
            case 2 -> {
                if (elapsed() < 630) return;
                change(view, "restart", 0, GLFW_KEY_W);
            }
            case 3 -> {
                // Reverse before the body meets the low ceiling at x=7.
                if (view.x() < 6.1) return;
                change(view, "reverse", GLFW_KEY_W, GLFW_KEY_S);
            }
            case 4 -> {
                if (view.x() > 5.2) return;
                change(view, "turn", GLFW_KEY_S, GLFW_KEY_A);
            }
            case 5 -> {
                if (view.z() > 6.45) return;
                change(view, "stop", GLFW_KEY_A, 0);
            }
        }
    }

    private void change(PeerProtocol.Update view, String name, int up, int down) {
        since = System.nanoTime();
        mark(name, view);
        if (up != 0) key(up, GLFW_RELEASE);
        if (down != 0) key(down, GLFW_PRESS);
        phase++;
    }

    void mark(String name, PeerProtocol.Update view) {
        if (since != 0) row(System.nanoTime(), name, view.ms(), view.x(), view.z(), view.x(), view.z());
    }

    void frame(long now, long sceneMs, Vec3 base, Vec3 feet) {
        if (since != 0) row(now, "frame", sceneMs, feet.x, feet.z, base.x, base.z);
    }

    private void row(long now, String event, long ms, double x, double z, double rawX, double rawZ) {
        trace.append(now).append('\t').append(event).append('\t').append(ms).append('\t')
                .append(x).append('\t').append(z).append('\t').append(rawX).append('\t').append(rawZ).append('\n');
    }

    void save(Path dir) {
        try {
            Files.writeString(dir.resolve("manual-motion.tsv"), trace);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
