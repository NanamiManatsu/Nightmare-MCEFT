package io.github.nanamimanatsu.fieldprobe;

import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static io.github.nanamimanatsu.fieldprobe.ControlExercise.button;
import static io.github.nanamimanatsu.fieldprobe.ControlExercise.key;
import static io.github.nanamimanatsu.fieldprobe.FieldProbe.check;
import static io.github.nanamimanatsu.fieldprobe.ManualCheck.tap;
import static org.lwjgl.glfw.GLFW.*;

/** All changes use the personal controls and normal server decisions on the existing flat lane. */
final class ManualSoundCheck {
    private enum Stage { READY, DOOR, LANE, QUIET, SMALL, LOOK, RESET, SLOW, WALK, BACK,
        LOWER, CROUCH, WAIT, TURN, REVERSE, CENTRE, LIE, LOW_TURN, CRAWL, RISE, STAND,
        RETURN, REST, RUN, DROP, UP, REWIND, PAUSE, SPRINT, STOP, APPROACH, ASCEND, ON_SLAB, DESCEND, DONE }
    private Stage stage = Stage.READY;
    private long since;
    private final StringBuilder rows = new StringBuilder("ms\tevent\tstage\tx\ty\tz\tyaw\theight\tpace\tprone\tsprint\n");

    private void row(PeerProtocol.Update v, String event) {
        rows.append(v.ms()).append('\t').append(event).append('\t').append(stage).append('\t')
                .append(v.x()).append('\t').append(v.y()).append('\t').append(v.z()).append('\t')
                .append(v.yaw()).append('\t').append(v.height()).append('\t').append(v.gauges().pace()).append('\t')
                .append(v.gauges().prone()).append('\t').append(v.gauges().sprint()).append('\n');
    }

    void record(PeerProtocol.Update v) {
        if (stage != Stage.READY) row(v, "receive");
    }

    private void next(PeerProtocol.Update v, Stage target) {
        stage = target;
        since = v.ms();
        row(v, "input");
    }

    boolean advance(Minecraft mc, PeerProtocol.Update v) {
        long elapsed = v.ms() - since;
        if (stage != Stage.READY && elapsed > 6_000) {
            com.mojang.logging.LogUtils.getLogger().warn("Sound route stalled at {} x={} z={}", stage, v.x(), v.z());
            return true; // Save a partial trace for the failed check.
        }
        switch (stage) {
            case READY -> {
                key(GLFW_KEY_W, GLFW_PRESS);
                next(v, Stage.DOOR);
            }
            case DOOR -> {
                if (v.x() < 4.5) break;
                key(GLFW_KEY_W, GLFW_RELEASE);
                key(GLFW_KEY_D, GLFW_PRESS);
                next(v, Stage.LANE);
            }
            case LANE -> {
                // Keep a full 0.9-block prone turn radius even with a late release near the z=11 boundary.
                if (v.z() < 9.4) break;
                key(GLFW_KEY_D, GLFW_RELEASE);
                next(v, Stage.QUIET);
            }
            case QUIET -> {
                if (elapsed < 700) break;
                mc.player.turn(100, 0);
                next(v, Stage.SMALL);
            }
            case SMALL -> {
                if (elapsed < 600) break;
                mc.player.turn(-100, 0);
                button(GLFW_MOUSE_BUTTON_MIDDLE, GLFW_PRESS, 0);
                check(ManualClient.turn(mc.player, 800, 0) && Math.abs(ManualClient.look().yaw()) > 10,
                        "middle look dispatch");
                next(v, Stage.LOOK);
            }
            case LOOK -> {
                if (elapsed < 700) break;
                button(GLFW_MOUSE_BUTTON_MIDDLE, GLFW_RELEASE, 0);
                next(v, Stage.RESET);
            }
            case RESET -> {
                if (elapsed < 650) break;
                tap(GLFW_KEY_CAPS_LOCK);
                key(GLFW_KEY_W, GLFW_PRESS);
                next(v, Stage.SLOW);
            }
            case SLOW -> {
                if (v.x() < 6.65) break;
                tap(GLFW_KEY_CAPS_LOCK);
                next(v, Stage.WALK);
            }
            case WALK -> {
                if (v.x() < 9.25) break;
                key(GLFW_KEY_W, GLFW_RELEASE);
                key(GLFW_KEY_S, GLFW_PRESS);
                next(v, Stage.BACK);
            }
            case BACK -> {
                if (v.x() > 5.55) break;
                key(GLFW_KEY_S, GLFW_RELEASE);
                tap(GLFW_KEY_C);
                next(v, Stage.LOWER);
            }
            case LOWER -> {
                if (elapsed < 650 || v.height() > .1) break;
                key(GLFW_KEY_W, GLFW_PRESS);
                next(v, Stage.CROUCH);
            }
            case CROUCH -> {
                if (v.x() < 7.85) break;
                key(GLFW_KEY_W, GLFW_RELEASE);
                next(v, Stage.WAIT);
            }
            case WAIT -> {
                if (elapsed < 650) break;
                mc.player.turn(600, 0);
                next(v, Stage.TURN);
            }
            case TURN -> {
                if (elapsed < 700) break;
                mc.player.turn(-1000, 0);
                next(v, Stage.REVERSE);
            }
            case REVERSE -> {
                if (elapsed < 700) break;
                mc.player.turn(400, 0);
                next(v, Stage.CENTRE);
            }
            case CENTRE -> {
                if (elapsed < 700) break;
                tap(GLFW_KEY_X);
                next(v, Stage.LIE);
            }
            case LIE -> {
                if (!v.gauges().prone() || elapsed < 650) break;
                mc.player.turn(600, 0);
                next(v, Stage.LOW_TURN);
            }
            case LOW_TURN -> {
                if (elapsed < 650) break;
                mc.player.turn(-600, 0);
                key(GLFW_KEY_S, GLFW_PRESS);
                next(v, Stage.CRAWL);
            }
            case CRAWL -> {
                if (v.x() > 6.1) break;
                key(GLFW_KEY_S, GLFW_RELEASE);
                tap(GLFW_KEY_X);
                next(v, Stage.RISE);
            }
            case RISE -> {
                if (v.gauges().prone() || elapsed < 650) break;
                if (v.height() < .95) tap(GLFW_KEY_C);
                next(v, Stage.STAND);
            }
            case STAND -> {
                if (elapsed < 600 || v.height() < .95) break;
                key(GLFW_KEY_S, GLFW_PRESS);
                next(v, Stage.RETURN);
            }
            case RETURN, REWIND -> {
                if (v.x() > 4.9) break;
                key(GLFW_KEY_S, GLFW_RELEASE);
                next(v, stage == Stage.RETURN ? Stage.REST : Stage.PAUSE);
            }
            case REST, PAUSE -> {
                if (elapsed < 800) break;
                key(GLFW_KEY_W, GLFW_PRESS);
                tap(GLFW_KEY_LEFT_SHIFT);
                next(v, stage == Stage.REST ? Stage.RUN : Stage.SPRINT);
            }
            case RUN, SPRINT -> {
                if (!v.gauges().sprint() || v.x() < 7.9) break;
                if (stage == Stage.RUN) tap(GLFW_KEY_X);
                key(GLFW_KEY_W, GLFW_RELEASE);
                next(v, stage == Stage.RUN ? Stage.DROP : Stage.STOP);
            }
            case DROP -> {
                if (!v.gauges().prone() || elapsed < 800) break;
                tap(GLFW_KEY_X);
                next(v, Stage.UP);
            }
            case UP -> {
                if (v.gauges().prone() || v.height() < .95 || elapsed < 600) break;
                key(GLFW_KEY_S, GLFW_PRESS);
                next(v, Stage.REWIND);
            }
            case STOP -> {
                if (elapsed < 1250) break;
                key(GLFW_KEY_W, GLFW_PRESS);
                next(v, Stage.APPROACH);
            }
            case APPROACH -> {
                if (v.x() < 10.4) break;
                key(GLFW_KEY_W, GLFW_RELEASE);
                key(GLFW_KEY_A, GLFW_PRESS);
                next(v, Stage.ASCEND);
            }
            case ASCEND -> {
                if (v.z() > 7.6 || v.y() < 64.49) break;
                key(GLFW_KEY_A, GLFW_RELEASE);
                next(v, Stage.ON_SLAB);
            }
            case ON_SLAB -> {
                if (elapsed < 750) break;
                key(GLFW_KEY_D, GLFW_PRESS);
                next(v, Stage.DESCEND);
            }
            case DESCEND -> {
                if (v.z() < 9.45 || v.y() > 64.001) break;
                key(GLFW_KEY_D, GLFW_RELEASE);
                next(v, Stage.DONE);
            }
            case DONE -> { return elapsed >= 550; }
        }
        return false;
    }

    void save(Path dir) throws IOException {
        Files.writeString(dir.resolve("manual-sound.tsv"), rows);
    }
}
