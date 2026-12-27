package io.github.nanamimanatsu.fieldprobe;


import io.github.nanamimanatsu.mceft.motion.MotionDriver;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Ground truth stays on the server until the offline comparison. */
final class ObserverAudit {
    private final StringBuilder log = new StringBuilder(
            "ms\tseat\ty\theight\tgrams\tbox\teye\tground\tjumps\tlandings\tself\tother\n");

    void record(long time, int seat, MotionDriver.Frame f, int self, int other) {
        log.append(time).append('\t').append(seat).append('\t').append(f.feet().y)
                .append('\t').append(f.body().height()).append('\t').append(f.carry().grams())
                .append('\t').append(f.collider()).append('\t').append(f.eye()).append('\t').append(f.ground())
                .append('\t').append(f.traversal().jumps()).append('\t').append(f.traversal().landings())
                .append('\t').append(self).append('\t').append(other).append('\n');
    }

    void finish(Path directory, String phase) {
        try {
            Files.writeString(directory.resolve(phase + "-poses.tsv"), log, StandardOpenOption.CREATE_NEW);
        } catch (IOException failure) {
            throw new IllegalStateException("Writing the observer trial failed", failure);
        }
    }
}
