package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.motion.MotionDriver;
import io.github.nanamimanatsu.mceft.motion.HeadLook;
import net.minecraft.client.Minecraft;

import static org.lwjgl.glfw.GLFW.*;

/** One pass through the camera marks and the prone-only, crouch-only and open sections. */
final class DepotPostureCheck {
    private enum Stage { START, LOOK, HOLD, RETURN, TURN, ALIGN, DOWN, CRAWL, WALL, BLOCKED, REVERSE,
        LOW, RISE, LEAVE, STAND }
    private final DepotSession trial;
    private Stage stage = Stage.START;
    private int since;

    DepotPostureCheck(DepotSession trial) { this.trial = trial; }

    private void next(Stage step) {
        stage = step;
        since = trial.frame.tick();
        trial.trace.record(trial.trace.now(), "posture", stage.name());
    }

    private void check(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(stage + " " + message);
    }

    private static void middle(Minecraft mc, int action) {
        ((DepotWheel) mc.mouseHandler).depot$button(mc.getWindow().getWindow(), GLFW_MOUSE_BUTTON_MIDDLE, action, 0);
    }

    private static void forward(Minecraft mc, int action) {
        mc.keyboardHandler.keyPress(mc.getWindow().getWindow(), GLFW_KEY_W, 0, action, 0);
    }

    private static void turn(Minecraft mc, double yaw, double pitch) {
        var scale = DepotControls.mouseScale();
        DepotControls.turn(mc.player, yaw / scale, pitch / scale);
    }

    boolean step(Minecraft mc, MotionDriver.Frame frame) {
        double x = frame.feet().x;
        var body = frame.body();
        int age = frame.tick() - since;
        var camera = mc.gameRenderer.getMainCamera();
        double yaw = HeadLook.shortest(camera.getYRot() + 90);
        double pitch = camera.getXRot();
        check(Math.abs(frame.feet().z - .5) < .02, "look changed travel direction");
        switch (stage) {
            case START -> {
                middle(mc, GLFW_PRESS);
                turn(mc, 20, 20);
                forward(mc, GLFW_PRESS);
                next(Stage.LOOK);
            }
            case LOOK -> {
                if (x < 1.8 || age < 6) break;
                check(Math.abs(yaw - 20) < .2 && Math.abs(pitch - 15) < .2, "coupled pitch " + yaw + "/" + pitch);
                check(Math.abs(frame.baseYaw() + 90) < .01 && Math.abs(frame.bodyYaw() + 90) < .01, "aim drift");
                forward(mc, GLFW_RELEASE);
                turn(mc, 80, -120);
                next(Stage.HOLD);
            }
            case HOLD -> {
                if (age < 6) break;
                check(Math.abs(yaw - 40) < .2 && Math.abs(pitch + 50) < .2, "held offsets " + yaw + "/" + pitch);
                middle(mc, GLFW_RELEASE);
                next(Stage.RETURN);
            }
            case RETURN -> {
                if (age < 16) break;
                check(Math.abs(yaw) < .1 && Math.abs(pitch) < .1, "recenter");
                turn(mc, 60, 0);
                next(Stage.TURN);
            }
            case TURN -> {
                if (age < 5) break;
                check(Math.abs(frame.bodyYaw() + 75) < .1 && Math.abs(frame.baseYaw() + 30) < .1, "stationary torso");
                turn(mc, -60, 0);
                next(Stage.ALIGN);
            }
            case ALIGN -> {
                if (age < 4) break;
                DepotCheck.tap(GLFW_KEY_X);
                next(Stage.DOWN);
            }
            case DOWN -> {
                if (age < 5) break;
                check(body.prone() && !body.sprint(), "entry");
                forward(mc, GLFW_PRESS);
                next(Stage.CRAWL);
            }
            case CRAWL -> {
                if (x < 5.2) break;
                forward(mc, GLFW_RELEASE);
                next(Stage.WALL);
            }
            case WALL -> {
                if (age < 5) break;
                turn(mc, 90, 0);
                DepotCheck.tap(GLFW_KEY_SPACE);
                next(Stage.BLOCKED);
            }
            case BLOCKED -> {
                if (age < 4) break;
                check(body.prone() && frame.ground(), "jump escaped low roof");
                check(frame.baseYaw() > -90 && frame.baseYaw() < -69, "turn crossed a wall " + frame.baseYaw());
                turn(mc, -90 - frame.baseYaw(), 0);
                next(Stage.REVERSE);
            }
            case REVERSE -> {
                if (age < 4) break;
                check(Math.abs(frame.baseYaw() + 90) < .01, "cannot turn away from wall");
                forward(mc, GLFW_PRESS);
                next(Stage.LOW);
            }
            case LOW -> {
                if (x < 7.65) break;
                forward(mc, GLFW_RELEASE);
                DepotCheck.tap(GLFW_KEY_X);
                next(Stage.RISE);
            }
            case RISE -> {
                if (age < 6) break;
                check(!body.prone() && body.height() == 0, "must exit to crouch");
                forward(mc, GLFW_PRESS);
                next(Stage.LEAVE);
            }
            case LEAVE -> {
                if (x < 9.6) break;
                forward(mc, GLFW_RELEASE);
                DepotCheck.tap(GLFW_KEY_C);
                next(Stage.STAND);
            }
            case STAND -> {
                if (age < 10) break;
                check(body.height() == 1 && !body.prone(), "cannot stand in the clear");
                Depot.LOG.info("Depot posture checked: look, heading, return, prone, wall, low exit, standing");
                forward(mc, GLFW_PRESS);
                return true;
            }
        }
        return false;
    }
}
