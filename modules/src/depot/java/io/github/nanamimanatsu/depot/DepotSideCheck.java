package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.motion.MotionDriver;
import io.github.nanamimanatsu.mceft.motion.Lateral;
import net.minecraft.client.Minecraft;

import static io.github.nanamimanatsu.depot.DepotCheck.*;
import static org.lwjgl.glfw.GLFW.*;

/** Test actual feet and the rendered view separately. Move along +X. Right is +Z. */
final class DepotSideCheck {
    private enum Stage { START, LEFT, BACK, PRONE, TILT, NEUTRAL, ROLL, CENTER, STAND,
        SPRINT, SLIDE, WALL, EXIT, RETURN }
    private final DepotSession run;
    private int since;
    private Stage stage = Stage.START;
    private double from;
    private boolean sawSlide, photographed;

    DepotSideCheck(DepotSession run) { this.run = run; }

    private void next(Stage value) {
        stage = value;
        photographed = false;
        run.demonstration = switch (value) {
            case TILT -> "Q    卧姿左倾";
            case NEUTRAL -> "Q    回正";
            case ROLL -> "左 Alt + E    卧姿向右侧滚";
            case CENTER -> "空格    结束侧滚";
            default -> "";
        };
        since = run.frame.tick();
        run.trace.record(run.trace.now(), "lane", stage.name());
    }

    private void check(boolean ok, String problem) {
        if (!ok) throw new IllegalStateException(stage + " " + problem);
    }

    private static void hold(int code) {
        key(GLFW_KEY_LEFT_ALT, GLFW_PRESS);
        key(code, GLFW_PRESS);
    }

    private static void release(int code) {
        key(GLFW_KEY_LEFT_ALT, GLFW_RELEASE);
        key(code, GLFW_RELEASE);
    }

    boolean step(Minecraft mc, MotionDriver.Frame frame) {
        int age = frame.tick() - since;
        var side = frame.lateral();
        var body = frame.body();
        double x = frame.feet().x, z = frame.feet().z;
        var camera = mc.gameRenderer.getMainCamera();
        check(age < 96, "stalled " + side + " at " + frame.feet());
        check(frame.ground(), "lost floor");
        if (!photographed && age >= 16) {
            photographed = true;
            switch (stage) {
                case TILT -> picture("proneLean");
                case NEUTRAL -> picture("proneCenter");
                case ROLL -> picture("proneRoll");
                default -> {}
            }
        }
        switch (stage) {
            case START -> {
                hold(GLFW_KEY_Q);
                next(Stage.LEFT);
            }
            case LEFT -> {
                if (age < 9) break;
                check(side.steps() == 1 && side.phase() == Lateral.Phase.STEP
                        && Math.abs(z - .20) < .001 && body.lean() == 0, "left step " + side);
                release(GLFW_KEY_Q);
                next(Stage.BACK);
            }
            case BACK -> {
                if (age < 8) break;
                check(Math.abs(z - .5) < .001 && !body.prone() && body.lean() == 0, "step drift");
                tap(GLFW_KEY_X);
                next(Stage.PRONE);
            }
            case PRONE -> {
                if (!body.prone()) break;
                tap(GLFW_KEY_Q);
                next(Stage.TILT);
            }
            case TILT -> {
                if (age < 24) break;
                check(body.lean() < -.95 && Math.abs(z - .5) < .001 && side.rolls() == 0
                        && Math.abs(camera.getRoll() + 8) < .25, "stationary prone lean");
                tap(GLFW_KEY_Q);
                next(Stage.NEUTRAL);
            }
            case NEUTRAL -> {
                if (age < 20) break;
                check(body.lean() == 0 && Math.abs(z - .5) < .001 && side.rolls() == 0
                        && Math.abs(camera.getRoll()) < .25, "prone lean did not recenter");
                hold(GLFW_KEY_E);
                next(Stage.ROLL);
            }
            case ROLL -> {
                if (age < 26) break;
                check(side.rolls() == 1 && side.phase() == Lateral.Phase.ROLL && body.prone()
                        && Math.abs(z - 1) < .001 && body.lean() == 0, "roll after centering " + side);
                check(Math.abs(camera.getRoll() - 45) < .25, "roll camera " + camera.getRoll());
                tap(GLFW_KEY_SPACE);
                next(Stage.CENTER);
            }
            case CENTER -> {
                if (age < 11) break;
                check(side.phase() == Lateral.Phase.FREE && body.prone() && frame.traversal().prepared() == 0
                        && Math.abs(z - .5) < .001 && Math.abs(camera.getRoll()) < .25, "roll did not return");
                release(GLFW_KEY_E);
                tap(GLFW_KEY_X);
                next(Stage.STAND);
            }
            case STAND -> {
                if (body.prone() || body.height() < .999) break;
                key(GLFW_KEY_W, GLFW_PRESS);
                tap(GLFW_KEY_LEFT_SHIFT);
                next(Stage.SPRINT);
            }
            case SPRINT -> {
                if (x < 3.3) break;
                check(body.sprint(), "no initial sprint");
                from = x;
                tap(GLFW_KEY_C);
                key(GLFW_KEY_W, GLFW_RELEASE);
                next(Stage.SLIDE);
            }
            case SLIDE -> {
                sawSlide |= side.phase() == Lateral.Phase.SLIDE;
                if (age < 13) break;
                check(sawSlide && side.slides() == 1 && !body.sprint() && body.height() < .01
                        && x > from + 1.2 && x < 6.6 && body.stopped(), "slide endpoint " + frame.feet());
                hold(GLFW_KEY_Q);
                next(Stage.WALL);
            }
            case WALL -> {
                if (age < 6) break;
                check(side.steps() == 1 && side.reason() == Lateral.Reason.NO_ROOM
                        && Math.abs(z - .5) < .001 && body.lean() == 0, "wall allowed a step");
                release(GLFW_KEY_Q);
                key(GLFW_KEY_W, GLFW_PRESS);
                next(Stage.EXIT);
            }
            case EXIT -> {
                if (x < 9.5) break;
                check(body.height() < .01 && Math.abs(z - .5) < .001, "crouch corridor");
                tap(GLFW_KEY_C);
                next(Stage.RETURN);
            }
            case RETURN -> {
                if (body.height() > .999) return true;
            }
        }
        return false;
    }
}
