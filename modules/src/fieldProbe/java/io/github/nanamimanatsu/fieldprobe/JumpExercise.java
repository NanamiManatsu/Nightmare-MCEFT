package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.motion.MotionInput;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.function.Consumer;

import static org.lwjgl.glfw.GLFW.*;

/** Use the same keyboard entry as the player. Timings below only schedule requests, never authorize motion. */
final class JumpExercise {
    private enum Stage { WAIT, HOLD, CANCEL, OPEN_EARLY, CLOSE_EARLY, FIRST, AIR, GROUND, CLOSE_AIR,
        SECOND, RISE, LAND, CLOSE_LAND, RECOVER, DONE }
    private final StringBuilder log = new StringBuilder();
    private final ControlExercise controls;
    private final Path file;
    private Stage stage = Stage.WAIT;
    private long due = 300;
    private double floor;
    private boolean written;

    JumpExercise(Path dir, ControlExercise controls) {
        file = dir.resolve("jump.tsv");
        this.controls = controls;
    }

    private void next(Stage step, long ms, long delay) {
        stage = step;
        due = ms + delay;
    }

    boolean active() { return !written; }

    void advance(Minecraft mc, PeerProtocol.Update view, Consumer<Boolean> bag) {
        long ms = view.ms();
        if (ms < due) return;
        double y = mc.player.getY();
        if (y != view.y() || Math.abs(view.x() - 1.12) > .001)
            throw new IllegalStateException("Unconfirmed jump position " + view);
        switch (stage) {
            case WAIT -> {
                floor = y;
                ControlExercise.key(GLFW_KEY_SPACE, GLFW_PRESS);
                next(Stage.HOLD, ms, 800);
            }
            case HOLD -> {
                ControlExercise.key(GLFW_KEY_SPACE, GLFW_RELEASE);
                next(Stage.CANCEL, ms, 650);
            }
            case CANCEL -> {
                controls.tap(GLFW_KEY_SPACE);
                next(Stage.OPEN_EARLY, ms, 100);
            }
            case OPEN_EARLY -> {
                bag.accept(true);
                next(Stage.CLOSE_EARLY, ms, 500);
            }
            case CLOSE_EARLY -> {
                bag.accept(false);
                next(Stage.FIRST, ms, 500);
            }
            case FIRST -> {
                controls.tap(GLFW_KEY_SPACE);
                next(Stage.AIR, ms, 0);
            }
            case AIR -> {
                if (y <= floor) return;
                bag.accept(true);
                next(Stage.GROUND, ms, 0);
            }
            case GROUND -> {
                if (y > floor) return;
                next(Stage.CLOSE_AIR, ms, 600);
            }
            case CLOSE_AIR -> {
                bag.accept(false);
                next(Stage.SECOND, ms, 500);
            }
            case SECOND -> {
                controls.tap(GLFW_KEY_SPACE);
                next(Stage.RISE, ms, 0);
            }
            case RISE -> {
                if (y > floor) next(Stage.LAND, ms, 0);
            }
            case LAND -> {
                if (y > floor) return;
                bag.accept(true);
                next(Stage.CLOSE_LAND, ms, 600);
            }
            case CLOSE_LAND -> {
                bag.accept(false);
                next(Stage.RECOVER, ms, 450);
            }
            case RECOVER -> next(Stage.DONE, ms, 0);
            case DONE -> throw new IllegalStateException("Second jump playback");
        }
    }

    void record(Minecraft mc, PeerProtocol.Update view, MotionInput input) throws IOException {
        boolean opened = mc.screen instanceof PaperScreen;
        if (opened != input.blocked() || mc.screen != null && !opened)
            throw new IllegalStateException("Tab disagrees with input focus");
        log.append(view.ms()).append('\t').append(stage).append('\t').append(view.y()).append('\t')
                .append(view.stamina()).append('\t').append(opened).append('\t')
                .append(JumpAudit.edges(input)).append('\n');
        if (stage == Stage.DONE) {
            Files.writeString(file, log, StandardOpenOption.CREATE_NEW);
            written = true;
        }
    }
}
