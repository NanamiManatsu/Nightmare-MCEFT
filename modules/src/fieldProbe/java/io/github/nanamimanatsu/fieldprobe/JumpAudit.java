package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.motion.MotionDriver;
import io.github.nanamimanatsu.mceft.motion.MotionInput;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.stream.Collectors;

/** Only the initial stationary leg, after the authority sampled inputs, collision and contacts. */
final class JumpAudit {
    private final StringBuilder log = new StringBuilder();

    static String edges(MotionInput input) {
        if (input.space().isEmpty()) return "-";
        return input.space().stream().map(k -> k.id() + "/" + k.phase() + "/" + k.millis())
                .collect(Collectors.joining(","));
    }

    void record(long time, MotionDriver.Frame frame, int contacts) {
        var t = frame.traversal();
        log.append(time).append('\t').append(frame.feet().x).append('\t').append(frame.feet().y)
                .append('\t').append(frame.body().stamina()).append('\t').append(frame.ground())
                .append('\t').append(frame.input().blocked()).append('\t').append(edges(frame.input()))
                .append('\t').append(t.id()).append('\t').append(t.phase()).append('\t').append(t.reject())
                .append('\t').append(t.prepared()).append('\t').append(t.jumps())
                .append('\t').append(t.landings()).append('\t').append(t.interrupted())
                .append('\t').append(t.slowTicks()).append('\t').append(contacts).append('\n');
    }

    void finish(Path directory) {
        try {
            Files.writeString(directory.resolve("jump.tsv"), log, StandardOpenOption.CREATE_NEW);
        } catch (IOException failure) {
            throw new IllegalStateException("Writing the jump trial failed", failure);
        }
    }
}
