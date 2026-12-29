package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.motion.MotionDriver;
import net.minecraft.client.Minecraft;

import static io.github.nanamimanatsu.depot.DepotCheck.*;
import static org.lwjgl.glfw.GLFW.*;

/** Separate, opt-in measurement. The game still samples keys on its normal tick and applies real collisions. */
final class DepotPoseCheck {
    private enum Phase { WAIT, TAP, LONG, WHEEL, RISE, NUDGE, CENTER, LEFT, REVERSE, RELEASE, RIGHT_CENTER,
        APPROACH, WALL, FINISH }
    private final DepotSession run;
    private Phase phase = Phase.WAIT;
    private int start, tick, sample;
    private long down = -1;
    private double eye;
    private float roll;
    private boolean clipped;

    DepotPoseCheck(DepotSession run) {
        this.run = run;
    }

    private void begin(Phase value) {
        phase = value;
        start = tick;
        run.trace.record(run.trace.now(), "phase", value.name());
    }

    void rendered() {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null || mc.getOverlay() != null || !DepotControls.owns(mc.player)) return;
        long now = run.trace.now();
        var camera = mc.gameRenderer.getMainCamera();
        eye = camera.getPosition().y - DepotRoute.Y;
        roll = camera.getRoll();
        if (phase == Phase.WALL && camera.getPosition().z < .12 - 1e-5) clipped = true;
        run.trace.record(now, "render", eye + " " + mc.player.getBbHeight() + " " + roll);
        // Release between game ticks, on the first rendered frame after the requested hold.
        if (down >= 0 && now - down >= (phase == Phase.LONG ? 500 : 40)) {
            down = -1;
            key(GLFW_KEY_C, GLFW_RELEASE);
        }
    }

    private void crouch() {
        begin(switch (sample % 3) {
            case 0 -> Phase.TAP;
            case 1 -> Phase.LONG;
            default -> Phase.WHEEL;
        });
        key(GLFW_KEY_C, GLFW_PRESS);
        if (phase == Phase.WHEEL) {
            wheel(-7);
            key(GLFW_KEY_C, GLFW_RELEASE);
        } else down = run.trace.now();
    }

    private void require(boolean condition, String what) {
        if (!condition) throw new IllegalStateException("Pose replay " + phase + " tick " + tick + " " + what);
    }

    boolean step(Minecraft mc, MotionDriver.Frame frame) {
        if (frame.tick() == tick) return false;
        tick = frame.tick();
        int age = tick - start;
        double lean = frame.body().lean();
        double height = frame.body().height();
        require(age < 200, "timeout");
        if (phase != Phase.WAIT) {
            require(!frame.inWall() && frame.ground() && !frame.input().blocked(), "lost motion");
            if (phase.ordinal() < Phase.APPROACH.ordinal()) require(frame.distance() < .0001, "strafe leaked");
        }
        switch (phase) {
            case WAIT -> {
                if (age < 35 || mc.screen != null || mc.getOverlay() != null || !frame.ground()
                        || frame.input().blocked() || Math.abs(eye - 1.62) > .001) break;
                require(DepotControls.label().equals("P"), "profile");
                require(frame.carry().grams() == run.route.targetKg * 1000, "load");
                run.trace.record(run.trace.now(), "trial", Depot.POSE_RATE + " " + frame.carry().grams());
                crouch();
            }
            case TAP, LONG, WHEEL -> {
                if (down >= 0) require(height == 1, "lowered before release");
                if (age > 16 && height == 0 && Math.abs(eye - 1.17) < .001) {
                    begin(Phase.RISE);
                    tap(GLFW_KEY_C);
                }
            }
            case RISE -> {
                if (age < 16 || height != 1 || Math.abs(eye - 1.62) > .001) break;
                if (++sample < 9) crouch();
                else {
                    begin(Phase.NUDGE);
                    key(GLFW_KEY_LEFT_ALT, GLFW_PRESS);
                    tap(GLFW_KEY_A);
                    key(GLFW_KEY_LEFT_ALT, GLFW_RELEASE);
                }
            }
            case NUDGE -> {
                if (age < 10) break;
                require(lean == -.02, "short press lost or repeated");
                begin(Phase.CENTER);
                tap(GLFW_KEY_Q);
            }
            case CENTER -> {
                if (age < 7) break;
                require(lean == 0, "left toggle did not center");
                begin(Phase.LEFT);
                key(GLFW_KEY_LEFT_ALT, GLFW_PRESS);
                key(GLFW_KEY_A, GLFW_PRESS);
            }
            case LEFT -> {
                if (lean > -1 || roll > -7.99) break;
                key(GLFW_KEY_A, GLFW_RELEASE);
                begin(Phase.REVERSE);
                key(GLFW_KEY_D, GLFW_PRESS);
            }
            case REVERSE -> {
                if (lean < 1 || roll < 7.99) break;
                key(GLFW_KEY_LEFT_ALT, GLFW_RELEASE);
                begin(Phase.RELEASE);
            }
            case RELEASE -> {
                if (age < 8) break;
                require(lean == 1, "lost held tilt");
                key(GLFW_KEY_D, GLFW_RELEASE);
                begin(Phase.RIGHT_CENTER);
                tap(GLFW_KEY_E);
            }
            case RIGHT_CENTER -> {
                if (age < 9) break;
                require(lean == 0, "right toggle did not center");
                begin(Phase.APPROACH);
                key(GLFW_KEY_A, GLFW_PRESS);
            }
            case APPROACH -> {
                if (age < 12) break;
                require(Math.abs(frame.feet().z - .30) < .001, "not flush with wall");
                key(GLFW_KEY_A, GLFW_RELEASE);
                begin(Phase.WALL);
                key(GLFW_KEY_LEFT_ALT, GLFW_PRESS);
                key(GLFW_KEY_A, GLFW_PRESS);
            }
            case WALL -> {
                if (age < 56) break;
                require(!clipped && lean < -.25 && lean > -.57 && roll < -2 && roll > -4.6, "wall clearance");
                key(GLFW_KEY_A, GLFW_RELEASE);
                key(GLFW_KEY_LEFT_ALT, GLFW_RELEASE);
                begin(Phase.FINISH);
                tap(GLFW_KEY_Q);
            }
            case FINISH -> {
                if (age < 9) break;
                require(lean == 0 && Math.abs(roll) < .01, "uncentered at exit");
                Depot.LOG.info("Depot pose checked {} · cap {} · {} crouches", run.route, Depot.POSE_RATE, sample);
                return true;
            }
        }
        return false;
    }
}
