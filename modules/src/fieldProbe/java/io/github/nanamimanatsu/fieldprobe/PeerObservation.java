package io.github.nanamimanatsu.fieldprobe;


import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.function.Consumer;

/** A stationary prelude using the same control profile. Read the observer's real client entities,
 * without any knowledge of the other seat's inputs, position or private update. */
final class PeerObservation {
    private final Path dir;
    private final int start;
    private final StringBuilder log = new StringBuilder("ms\ty\theight\tgrams\tpeers\tfeet\tpose\tbox\teye\tground\n");
    private int stage;
    private long previous = -1, crouchingSince = -1;
    private boolean jump, low, finished;

    PeerObservation(Path dir, int n) {
        this.dir = dir;
        start = n == 1 ? 400 : 3200;
    }

    boolean active() { return !finished; }

    void advance(Minecraft mc, PeerProtocol.Update view, Consumer<String> tap) throws IOException {
        long ms = view.ms();
        if (previous == ms) return;
        previous = ms;
        if (ms >= 6200) {
            if (stage != 3) throw new IllegalStateException("Incomplete observation");
            Files.writeString(dir.resolve("poses.tsv"), log, StandardOpenOption.CREATE_NEW);
            finished = true;
            return;
        }
        long age = ms - start;
        if (stage == 0 && age >= 0) {
            tap.accept("Space");
            stage++;
        } else if (stage == 1 && age >= 1050) {
            tap.accept("C");
            stage++;
        } else if (stage == 2 && age >= 2050) {
            tap.accept("C");
            stage++;
        }
        var players = mc.level.players();
        log.append(ms).append('\t').append(view.y()).append('\t').append(view.height())
                .append('\t').append(view.grams()).append('\t').append(players.size() - 1);
        if (players.size() == 1 && view.observed().entity() != 0) throw new IllegalStateException("Foreign pose");
        if (players.size() == 1) log.append("\t-\t-\t-\t-\t-");
        for (var other : players) {
            if (other == mc.player) continue;
            var box = other.getBoundingBox();
            log.append('\t').append(other.getY()).append('\t').append(other.getPose())
                    .append('\t').append(box.getYsize()).append('\t').append(other.getEyeHeight())
                    .append('\t').append(other.onGround());
            if (!jump && other.getY() > 64.24) jump = capture(mc, "witnessJump.png");
            if (!other.isCrouching()) crouchingSince = -1;
            else if (crouchingSince < 0) crouchingSince = ms;
            else if (!low && ms - crouchingSince >= 300) low = capture(mc, "witnessLow.png");
        }
        log.append('\n');
    }

    private boolean capture(Minecraft mc, String name) throws IOException {
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(dir.resolve(name));
        }
        return true;
    }
}
