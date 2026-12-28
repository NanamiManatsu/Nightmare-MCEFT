package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.motion.MotionDriver;
import io.github.nanamimanatsu.mceft.motion.Traversal;
import net.minecraft.client.Minecraft;

import static io.github.nanamimanatsu.depot.DepotRoute.Y;
import static org.lwjgl.glfw.GLFW.*;

/** Timings come from the integrated server. All commands go through the keyboard callback. */
final class DepotAirCheck {
    private enum Stage { START, CANCEL, BLOCKED, READY, PREPARE, REST, BAG, RESUME, APPROACH, RUN, FENCE, BEYOND, PLATFORM, TOP }
    private final DepotSession run;
    private Stage stage = Stage.START;
    private boolean delayed, launched, bagInAir, aboveBars, abovePlatform;
    private double restPeak, runningPeak;
    private int since;

    DepotAirCheck(DepotSession run) { this.run = run; }

    private void next(Stage value) {
        stage = value;
        run.demonstration = switch (value) {
            case PREPARE, REST, BAG -> "空格    原地跳跃";
            case APPROACH, RUN -> "W + 空格    助跑跳跃";
            case FENCE -> "按住空格    翻越";
            case PLATFORM -> "按住空格    攀爬";
            case TOP -> "W    走下平台";
            default -> "";
        };
        since = run.frame.tick();
        run.trace.record(run.trace.now(), "course", stage.name());
    }

    private void check(boolean success, String what) {
        if (!success) throw new IllegalStateException(stage + " " + what);
    }

    boolean step(Minecraft mc, MotionDriver.Frame frame) {
        var s = frame.traversal();
        double x = frame.feet().x, y = frame.feet().y - Y;
        check(frame.tick() - since < 90, "stalled at " + frame.feet() + " " + s);
        check(s.jumps() <= 2 && s.vaults() <= 1 && s.climbs() <= 1 && s.interrupted() <= 1, s.toString());
        switch (stage) {
            case START -> {
                DepotCheck.tap(GLFW_KEY_SPACE);
                next(Stage.CANCEL);
            }
            case CANCEL -> {
                if (s.phase() != Traversal.Phase.WINDUP) break;
                DepotCheck.tap(GLFW_KEY_TAB);
                next(Stage.BLOCKED);
            }
            case BLOCKED -> {
                if (!frame.input().blocked() || mc.screen == null || frame.tick() - since < 8) break;
                check(s.reject() == Traversal.Reject.CANCELLED && s.jumps() == 0 && frame.ground()
                        && s.interrupted() == 1 && frame.body().stamina() >= 60, "bag during windup");
                DepotCheck.tap(GLFW_KEY_TAB);
                next(Stage.READY);
            }
            case READY -> {
                if (frame.input().blocked() || mc.screen != null || frame.tick() - since < 4) break;
                check(s.jumps() == 0 && s.phase() == Traversal.Phase.FREE, "stale windup");
                DepotCheck.tap(GLFW_KEY_SPACE);
                next(Stage.PREPARE);
            }
            case PREPARE -> {
                if (s.phase() == Traversal.Phase.WINDUP) delayed = true;
                if (s.jumps() == 0) break;
                check(delayed && s.prepared() == 2 && !frame.ground() && y > 0, "stationary takeoff");
                next(Stage.REST);
            }
            case REST -> {
                restPeak = Math.max(restPeak, y);
                if (y < .16) break;
                DepotCheck.tap(GLFW_KEY_TAB);
                next(Stage.BAG);
            }
            case BAG -> {
                restPeak = Math.max(restPeak, y);
                if (frame.input().blocked() && mc.screen != null && y > 0) bagInAir = true;
                if (s.landings() == 0) break;
                check(bagInAir && frame.ground() && mc.screen != null && Math.abs(y) < .001,
                        "opening bag interrupted gravity");
                check(Math.abs(x - .5) < .001 && s.slowTicks() > 0, "stationary landing");
                DepotCheck.tap(GLFW_KEY_TAB);
                next(Stage.RESUME);
            }
            case RESUME -> {
                if (frame.input().blocked() || s.slowTicks() > 0) break;
                check(mc.screen == null && s.jumps() == 1, "closing bag replayed jump");
                DepotCheck.key(GLFW_KEY_W, GLFW_PRESS);
                next(Stage.APPROACH);
            }
            case APPROACH -> {
                if (x < 1.05) break;
                check(frame.horizontalSpeed() > 2, "missing run-up");
                DepotCheck.tap(GLFW_KEY_SPACE);
                next(Stage.RUN);
            }
            case RUN -> {
                check(s.phase() != Traversal.Phase.WINDUP, "delayed moving jump");
                runningPeak = Math.max(runningPeak, y);
                launched |= y > .5 && !frame.ground();
                if (s.landings() < 2) break;
                check(launched && runningPeak > restPeak && x > 3, "run-up lift or momentum");
                DepotCheck.key(GLFW_KEY_SPACE, GLFW_PRESS);
                next(Stage.FENCE);
            }
            case FENCE -> {
                aboveBars |= y >= 1 && x >= 5 && s.vaults() == 1;
                if (s.vaults() == 0 || s.phase() != Traversal.Phase.FREE) break;
                check(aboveBars && x > 5.8 && frame.ground(), "did not reach other side");
                DepotCheck.key(GLFW_KEY_SPACE, GLFW_RELEASE);
                next(Stage.BEYOND);
            }
            case BEYOND -> {
                if (x < 6.4) break;
                check(s.prepared() == 3, "jump after vault");
                DepotCheck.key(GLFW_KEY_SPACE, GLFW_PRESS);
                next(Stage.PLATFORM);
            }
            case PLATFORM -> {
                abovePlatform |= y >= 1 && s.climbs() == 1;
                if (s.climbs() == 0 || s.phase() != Traversal.Phase.FREE) break;
                check(abovePlatform && x >= 8 && Math.abs(y - 1) < .001 && frame.ground(),
                        "wrong climb destination");
                DepotCheck.key(GLFW_KEY_SPACE, GLFW_RELEASE);
                next(Stage.TOP);
            }
            case TOP -> {
                if (x < 10.5 || !frame.ground()) break;
                check(s.landings() == 2 && s.prepared() == 3 && Math.abs(y) < .001,
                        "walking off platform counted as another jump");
                return true;
            }
        }
        return false;
    }
}
