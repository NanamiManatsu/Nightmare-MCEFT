package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.FieldAudioTrace;
import io.github.nanamimanatsu.mceft.FieldFootsteps;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static io.github.nanamimanatsu.fieldprobe.ControlExercise.key;
import static io.github.nanamimanatsu.fieldprobe.FieldProbe.check;
import static io.github.nanamimanatsu.fieldprobe.ManualCheck.tap;
import static org.lwjgl.glfw.GLFW.*;

/** Solo input replay on the flat lane on the window side of the hall. No teleport or terrain edits. */
final class ManualJumpCheck {
    private enum Stage { READY, STAND, DOOR, LANE, APPROACH, PRESS, BLOCK, TOP, DROP, SIDE, WAIT, RUN, SPRINT, COAST, BACK, WALK, RETURN, REST,
        REPEAT, RELEASE, HOLD, FINISH, RESET, PAUSE, AGAIN, INTERRUPT, BAG, CLOSE, STILL, LEFT, RIGHT, CENTER, TURN, REVERSE, DONE }
    private Stage stage = Stage.READY;
    private long since;
    private PeerProtocol.Update previous;
    private double confirmedSpeed;
    final FieldAudioTrace audio = new FieldAudioTrace(System.nanoTime(), System.getProperty("mceft.devAudio") != null);
    private final StringBuilder contacts = new StringBuilder("ms\tseq\tsurface\tgait\town\tgain\n");

    void heard(FieldFootsteps.Contact hit) {
        contacts.append(hit.elapsedMs()).append('\t').append(hit.sequence()).append('\t')
                .append(hit.surface()).append('\t').append(hit.gait()).append('\t')
                .append(hit.own()).append('\t').append(hit.gain()).append('\n');
    }

    private final StringBuilder trace = new StringBuilder("ms\tevent\tstage\tx\ty\tz\tsprint\tstamina\tjump\tfeetY\teyeY\tlean\tyaw\n");

    void record(PeerProtocol.Update v, String event, double feetY, double eyeY) {
        if (stage == Stage.READY) return;
        if (event.equals("receive")) {
            confirmedSpeed = previous != null && v.ms() - previous.ms() == 50
                    ? Math.hypot(v.x() - previous.x(), v.z() - previous.z()) * 20 : 0;
            previous = v;
        }
        trace.append(v.ms()).append('\t').append(event).append('\t').append(stage).append('\t')
                .append(v.x()).append('\t').append(v.y()).append('\t').append(v.z()).append('\t')
                .append(v.gauges().sprint()).append('\t').append(v.stamina()).append('\t')
                .append(v.gauges().jump()).append('\t').append(feetY).append('\t').append(eyeY)
                .append('\t').append(v.lean()).append('\t').append(v.yaw()).append('\n');
    }

    private void next(PeerProtocol.Update v, Stage to) {
        stage = to;
        since = v.ms();
        record(v, "input", 0, 0);
    }

    boolean advance(Minecraft mc, PeerProtocol.Update v) {
        long elapsed = v.ms() - since;
        if (stage != Stage.READY && elapsed > 4_000) {
            // Preserve the incomplete trace; the offline checker rejects missing transitions.
            com.mojang.logging.LogUtils.getLogger().warn("Jump check stalled at {} x={} y={} z={}", stage, v.x(), v.y(), v.z());
            return true;
        }
        switch (stage) {
            case READY -> {
                next(v, Stage.STAND);
                tap(GLFW_KEY_SPACE);
            }
            case STAND -> {
                if (elapsed < 1500) break;
                key(GLFW_KEY_W, GLFW_PRESS);
                next(v, Stage.DOOR);
            }
            case DOOR -> {
                if (v.x() < 4.1) break;
                key(GLFW_KEY_W, GLFW_RELEASE);
                key(GLFW_KEY_A, GLFW_PRESS);
                next(v, Stage.LANE);
            }
            case LANE -> {
                if (v.z() > 5.72) break;
                key(GLFW_KEY_A, GLFW_RELEASE);
                key(GLFW_KEY_W, GLFW_PRESS);
                next(v, Stage.APPROACH);
            }
            case APPROACH -> {
                // Existing barrel at (7, 64, 5), one solid block with no slope marker.
                if (Math.abs(v.x() - 6.7) > .001 || confirmedSpeed > .001) break;
                key(GLFW_KEY_SPACE, GLFW_PRESS);
                next(v, Stage.PRESS);
            }
            case PRESS -> {
                if (elapsed < 100) break;
                key(GLFW_KEY_SPACE, GLFW_RELEASE);
                next(v, Stage.BLOCK);
            }
            case BLOCK -> {
                if (v.gauges().jump() != PeerProtocol.JumpStage.LAND) break;
                key(GLFW_KEY_W, GLFW_RELEASE);
                next(v, Stage.TOP);
            }
            case TOP -> {
                if (elapsed < 600) break;
                key(GLFW_KEY_S, GLFW_PRESS);
                next(v, Stage.DROP);
            }
            case DROP -> {
                if (v.x() > 4.85 || v.y() > 64.001) break;
                key(GLFW_KEY_S, GLFW_RELEASE);
                key(GLFW_KEY_D, GLFW_PRESS);
                next(v, Stage.SIDE);
            }
            case SIDE -> {
                // Stay clear of the guard marker as well as the lane under the slab.
                if (v.z() < 9.7) break;
                key(GLFW_KEY_D, GLFW_RELEASE);
                next(v, Stage.WAIT);
            }
            case WAIT, REST, PAUSE -> {
                if (elapsed < 500) break;
                key(GLFW_KEY_W, GLFW_PRESS);
                tap(GLFW_KEY_LEFT_SHIFT);
                next(v, stage == Stage.WAIT ? Stage.RUN : stage == Stage.REST ? Stage.REPEAT : Stage.AGAIN);
            }
            case RUN, REPEAT, AGAIN -> {
                // A sprint flag can arrive several ticks before the stride reaches full speed.
                if (!v.gauges().sprint() || Math.abs(confirmedSpeed - 7.2) > .01) break;
                tap(GLFW_KEY_SPACE);
                next(v, stage == Stage.RUN ? Stage.SPRINT : stage == Stage.REPEAT ? Stage.RELEASE : Stage.INTERRUPT);
            }
            case SPRINT -> {
                if (elapsed < 400 || v.y() > 64.001) break;
                next(v, Stage.COAST);
            }
            case COAST -> {
                if (elapsed < 500) break;
                key(GLFW_KEY_W, GLFW_RELEASE);
                key(GLFW_KEY_S, GLFW_PRESS);
                next(v, Stage.BACK);
            }
            case BACK -> {
                if (v.x() > 12 || elapsed < 250 || Math.abs(confirmedSpeed - 4) > .01) break;
                tap(GLFW_KEY_SPACE);
                next(v, Stage.WALK);
            }
            case WALK -> {
                if (elapsed < 1050) break;
                next(v, Stage.RETURN);
            }
            case RETURN, RESET -> {
                if (v.x() > 5) break;
                key(GLFW_KEY_S, GLFW_RELEASE);
                next(v, stage == Stage.RETURN ? Stage.REST : Stage.PAUSE);
            }
            case RELEASE -> {
                if (v.y() < 64.32) break;
                key(GLFW_KEY_W, GLFW_RELEASE);
                next(v, Stage.HOLD);
            }
            case HOLD -> {
                if (elapsed < 200) break;
                key(GLFW_KEY_W, GLFW_PRESS);
                next(v, Stage.FINISH);
            }
            case FINISH -> {
                if (elapsed < 1000) break;
                key(GLFW_KEY_W, GLFW_RELEASE);
                key(GLFW_KEY_S, GLFW_PRESS);
                next(v, Stage.RESET);
            }
            case INTERRUPT -> {
                if (v.y() < 64.32) break;
                tap(GLFW_KEY_TAB);
                next(v, Stage.BAG);
            }
            case BAG -> {
                check(mc.screen instanceof PaperScreen, "bag did not open in midair");
                if (elapsed < 1000) break;
                tap(GLFW_KEY_TAB);
                next(v, Stage.CLOSE);
            }
            case CLOSE -> {
                check(mc.screen == null, "bag did not close after landing");
                if (elapsed < 400) break;
                key(GLFW_KEY_W, GLFW_RELEASE);
                next(v, Stage.STILL);
            }
            case STILL -> {
                if (elapsed < 500) break;
                key(GLFW_KEY_LEFT_ALT, GLFW_PRESS);
                key(GLFW_KEY_A, GLFW_PRESS);
                next(v, Stage.LEFT);
            }
            case LEFT -> {
                if (v.lean() > -.999) break;
                key(GLFW_KEY_A, GLFW_RELEASE);
                key(GLFW_KEY_D, GLFW_PRESS);
                next(v, Stage.RIGHT);
            }
            case RIGHT -> {
                if (v.lean() < .999) break;
                key(GLFW_KEY_D, GLFW_RELEASE);
                key(GLFW_KEY_LEFT_ALT, GLFW_RELEASE);
                tap(GLFW_KEY_E);
                next(v, Stage.CENTER);
            }
            case CENTER -> {
                if (elapsed < 500) break;
                check(v.lean() == 0, "lean did not return to centre");
                mc.player.turn(600, 0); // 90 degrees, less than the old body-only threshold
                next(v, Stage.TURN);
            }
            case TURN -> {
                if (elapsed < 850) break;
                mc.player.turn(-1000, 0);
                next(v, Stage.REVERSE);
            }
            case REVERSE -> {
                if (elapsed < 850) break;
                next(v, Stage.DONE);
            }
            case DONE -> { return elapsed >= 500; }
        }
        return false;
    }

    void save(Path dir) {
        try {
            Files.writeString(dir.resolve("manual-jump.tsv"), trace);
            Files.writeString(dir.resolve("manual-contacts.tsv"), contacts);
            audio.save(dir);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }
}
