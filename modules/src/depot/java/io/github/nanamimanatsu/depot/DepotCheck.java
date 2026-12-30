package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.motion.MotionDriver;
import io.github.nanamimanatsu.mceft.DepotBridge;
import io.github.nanamimanatsu.mceft.DepotBridge.Visit;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Phase;
import io.github.nanamimanatsu.mceft.motion.Loadout;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.client.event.RenderFrameEvent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import static io.github.nanamimanatsu.depot.DepotRoute.*;
import static org.lwjgl.glfw.GLFW.*;

/** Exercises callbacks and real player collisions in the integrated world. No OS input is generated. */
final class DepotCheck {
    private enum Stage { READY, QUICK, DEFAULT_LEAN, DEFAULT_RETURN, POSTURE, AIRBORNE, LANE, WALK, FOCUS, RESUME, BAG, CLOSED, DOWN, LOW, DENIED, CLEAR, STAND,
        FINE_LEFT, FINE_HOLD, FINE_BACK, FINE_CENTER, LEFT, RIGHT, CENTER, RUN, WEST_RUN, BRAKE, HOLD }
    private static String shot;
    static void picture(String name) { shot = name; }
    private final DepotSession run;
    private final Set<String> surfaces = new HashSet<>();
    private final Set<String> gaits = new HashSet<>();
    private final StringBuilder trace = new StringBuilder(
            "tick\tstage\tforward\tright\tblocked\tactions\tx\ty\tz\tdistance\tposture\tcollider\teye\tlean\tpace\tsprint\tstamina\tgrams\tstrength\tphase\tremaining_ms\tdoor\tstep\tsurface\tcamera_y"
            + "\ttarget_h\tobstructed\ttarget_lean\tselected_pace\twalk_limit\tblocks_s\tground\tgait\tstep_ms\tmap_ms\tcamera_z\troll\tfine_axis\thands\thands_capacity\tstamina_capacity\n");
    private Stage stage = Stage.READY;
    private DepotPostureCheck posture;
    private DepotAirCheck air;
    private DepotSideCheck lane;
    private DepotSlopeCheck hill;
    private DepotQuickCheck quick;
    private int since, lastTick, bagStage, lastClick;
    private long lastPlayed;
    private int acceptedSteps, dispatches, stops;
    private long firstHold = -1, sequence;
    private boolean stepUp, sprint, openDoor, focusChecked, completed;
    private double stoppedAt, beforeWalk, afterWalk, heldLean;
    private boolean capturedHands, capturedProne;

    DepotCheck(DepotSession run) { this.run = run; }

    private void next(Stage target) {
        stage = target;
        since = run.frame.tick();
        Depot.message = target.name();
    }

    static void key(int code, int action) {
        var mc = Minecraft.getInstance();
        mc.keyboardHandler.keyPress(mc.getWindow().getWindow(), code, 0, action, 0);
    }

    void playback(long number, boolean accepted) {
        require(number > lastPlayed, "duplicate audio event " + number);
        lastPlayed = number;
        dispatches++;
        if (accepted) acceptedSteps++; // The preview was active. Device audibility is a separate check.
    }

    static void beforeEntry(Minecraft mc) {
        mc.options.setCameraType(CameraType.THIRD_PERSON_BACK);
        mc.player.getInventory().selected = 2;
    }

    // The first visit exercises an early exit while W is held, before the complete routes.
    void interruptWalk() {
        require(run.frame.tick() - since < 120, "first crouch or world startup stalled");
        if (stage == Stage.READY) {
            // A cold first render can outlast the five-tick input lease partway through a crouch.
            var mc = Minecraft.getInstance();
            if (run.frame.tick() < 22 || mc.getOverlay() != null || mc.screen != null
                    || !run.frame.ground() || run.frame.input().blocked()) return;
            key(GLFW_KEY_W, GLFW_PRESS);
            tap(GLFW_KEY_C);
            next(Stage.WALK);
        } else if (run.frame.body().height() == 0 && run.frame.distance() > .5) {
            tap(GLFW_KEY_F8);
            key(GLFW_KEY_W, GLFW_RELEASE);
            require(run.cancelled, "F8 did not release the route");
            completed = true;
            Depot.LOG.info("Depot interrupted a moving crouch with F8");
        }
    }

    static void tap(int code) {
        key(code, GLFW_PRESS);
        key(code, GLFW_RELEASE);
    }

    private static void controlRight() {
        var mc = Minecraft.getInstance();
        var mouse = (DepotWheel) mc.mouseHandler;
        long window = mc.getWindow().getWindow();
        key(GLFW_KEY_LEFT_CONTROL, GLFW_PRESS);
        mouse.depot$button(window, GLFW_MOUSE_BUTTON_RIGHT, GLFW_PRESS, GLFW_MOD_CONTROL);
        mouse.depot$button(window, GLFW_MOUSE_BUTTON_RIGHT, GLFW_RELEASE, GLFW_MOD_CONTROL);
        key(GLFW_KEY_LEFT_CONTROL, GLFW_RELEASE);
    }

    static void wheel(double delta) {
        var mc = Minecraft.getInstance();
        ((DepotWheel) mc.mouseHandler).depot$wheel(mc.getWindow().getWindow(), 0, delta);
    }

    void pose(Minecraft mc) {
        if (run.pose.step(mc, run.frame)) {
            require(run.expected.equals(Loadout.from(DepotBridge.view())), "timing changed equipment");
            completed = true;
            tap(GLFW_KEY_F8);
        }
    }

    private void require(boolean ok, String what) {
        if (!ok) throw new IllegalStateException(run.route + " " + stage + " " + what + " · " + run.frame);
    }

    private void record(Minecraft mc, Visit visit, MotionDriver.Frame frame) {
        var state = frame.body();
        if (mc.screen == null && shot == null) {
            if (!capturedProne && run.route == CRAWL && state.prone() && frame.feet().x > 5) {
                shot = "prone";
                capturedProne = true;
            }
            var traversal = frame.traversal();
            if (!capturedHands && run.route == AIR && traversal.climbs() > 0 && frame.feet().x > 8) {
                require(traversal.hands() + 5 < traversal.handsCapacity(), "missing hand cost after vault and climb");
                shot = "climb";
                capturedHands = true;
            }
        }
        stepUp |= frame.feet().y >= Y + .49;
        sprint |= state.sprint();
        openDoor |= visit.door() > 0;
        require(!frame.inWall(), "body intersects blocks");
        require(Math.abs(frame.collider() - (state.prone() ? .60 : 1.35 + .45 * state.height())) < 1e-5, "collider");
        require(Math.abs(frame.eye() - (frame.collider() - .18)) < 1e-5, "eye");
        if (visit.step() != null) {
            var step = visit.step();
            require(step.sequence() >= sequence, "stale step");
            if (step.sequence() > sequence && run.route == SIDE && stage == Stage.LANE
                    && step.gait().equals("CROUCH")) {
                require(frame.input().forward() != 0, "slide counted as crouch steps");
            }
            if (step.sequence() > sequence && run.route == WEST) {
                if (step.gait().equals("STOP")) {
                    require(stage == Stage.BRAKE && step.floor().equals("wood"), "unexpected stop");
                    stops++;
                }
                if (stage == Stage.BRAKE) require(!step.gait().equals("WALK"), "phantom walk while braking");
            }
            sequence = step.sequence();
            surfaces.add(step.floor());
            gaits.add(step.gait());
        }
        if (visit.phase() == Phase.COUNTDOWN) {
            if (firstHold < 0) {
                firstHold = visit.millis();
                require(visit.remaining() == run.route.holdMs(), "wrong route hold " + visit + ", expected " + run.route.holdMs());
            }
            require(visit.remaining() + visit.millis() - firstHold == run.route.holdMs(), "timer drift");
        }
        var pos = frame.feet();
        var input = frame.input();
        var camera = mc.gameRenderer.getMainCamera();
        var step = visit.step();
        trace.append(String.format(Locale.ROOT,
                "%d\t%s\t%d\t%d\t%b\t%s\t%.4f\t%.4f\t%.4f\t%.4f\t%.3f\t%.4f\t%.4f\t%.3f\t%.3f\t%b\t%.5f\t%d\t%d\t%s\t%d\t%d\t%d\t%s\t%.4f"
                        + "\t%.3f\t%b\t%.3f\t%.5f\t%.5f\t%.4f\t%b\t%s\t%d\t%d\t%.4f\t%.2f\t%d\t%.5f\t%.5f\t%.5f%n",
                frame.tick(), stage, input.forward(), input.right(), input.blocked(), input.actions(),
                pos.x, pos.y, pos.z, frame.distance(), state.height(), frame.collider(), frame.eye(), state.lean(),
                state.walkSpeed(), state.sprint(), state.stamina(), frame.carry().grams(), frame.carry().strength(),
                visit.phase(), visit.remaining(), visit.door(), sequence, step == null ? "-" : step.floor(),
                camera.getPosition().y, state.targetHeight(), state.obstructed(), state.targetLean(),
                state.selectedPace(), frame.carry().walkLimit(), frame.horizontalSpeed(), frame.ground(),
                step == null ? "-" : step.gait(), step == null ? -1 : step.millis(), visit.millis(),
                camera.getPosition().z, camera.getRoll(), input.fineLean(),
                frame.traversal().hands(), frame.traversal().handsCapacity(), state.capacity()));
    }

    void step(Minecraft mc, Visit visit) {
        var frame = run.frame;
        if (frame.tick() == lastTick) return;
        lastTick = frame.tick();
        record(mc, visit, frame);
        var body = frame.body();
        var route = run.route;
        int age = frame.tick() - since;
        double x = frame.feet().x;
        require(age < (stage == Stage.POSTURE || stage == Stage.AIRBORNE || stage == Stage.LANE ? 420 : 240) || stage == Stage.HOLD, "no progress");
        switch (stage) {
            case READY -> {
                if (age < 22 || mc.screen != null) return;
                require(frame.carry().grams() == (route.targetKg > 0 ? route.targetKg * 1000 : route == PACK ? 930 : 0),
                        "wrong equipped weight");
                require(mc.options.getCameraType() == CameraType.FIRST_PERSON
                        && mc.player.getInventory().selected == 2, "view or selected slot");
                require(route == ITEM ? mc.player.getMainHandItem().is(Items.STICK) : mc.player.getMainHandItem().isEmpty(),
                        "held item");
                require(visit.phase() == Phase.TRAVELLING, "spawn");
                mc.gui.getChat().clearMessages(false);
                require(frame.ground(), "feet not on a loaded support");
                require(DepotControls.label().equals("P"), "replay must start on P");
                if (route == ITEM && quick == null) {
                    quick = new DepotQuickCheck();
                    next(Stage.QUICK);
                    return;
                }
                if (route == FLAT) {
                    tap(GLFW_KEY_F10);
                    require(DepotControls.label().equals("B"), "restore B");
                    key(GLFW_KEY_Q, GLFW_PRESS);
                    next(Stage.DEFAULT_LEAN);
                    return;
                }
                if (route == SIDE) {
                    lane = new DepotSideCheck(run);
                    next(Stage.LANE);
                    return;
                }
                if (route == AIR) {
                    air = new DepotAirCheck(run);
                    next(Stage.AIRBORNE);
                    return;
                }
                if (route == CRAWL) {
                    posture = new DepotPostureCheck(run);
                    next(Stage.POSTURE);
                    return;
                }
                if (route == WEST) {
                    key(GLFW_KEY_W, GLFW_PRESS);
                    tap(GLFW_KEY_LEFT_SHIFT);
                    next(Stage.WEST_RUN);
                    return;
                }
                if (route.slope()) {
                    mc.player.setXRot(18);
                    hill = new DepotSlopeCheck(run);
                }
                if (route.hall()) wheel(-2);
                if (route == EMPTY) shot = "entrance";
                beforeWalk = body.stamina();
                key(GLFW_KEY_W, GLFW_PRESS);
                next(Stage.WALK);
            }
            case QUICK -> {
                if (shot == null && quick.step(mc, frame, name -> shot = name)) next(Stage.READY);
            }
            case LANE -> {
                if (lane.step(mc, frame)) next(Stage.WALK);
            }
            case AIRBORNE -> {
                if (air.step(mc, frame)) next(Stage.WALK);
            }
            case POSTURE -> {
                if (posture.step(mc, frame)) next(Stage.WALK);
            }
            case DEFAULT_LEAN -> {
                if (age < 8) return;
                require(body.lean() < -.9, "default Q hold");
                key(GLFW_KEY_Q, GLFW_RELEASE);
                next(Stage.DEFAULT_RETURN);
            }
            case DEFAULT_RETURN -> {
                if (age < 8) return;
                require(body.lean() == 0, "default Q release");
                tap(GLFW_KEY_F9);
                require(DepotControls.label().equals("P"), "restore P");
                controlRight();
                require(run.trace.observed("ChangeAimScope"), "field chord leaked to inventory");
                beforeWalk = body.stamina();
                key(GLFW_KEY_W, GLFW_PRESS);
                next(Stage.WALK);
            }
            case WEST_RUN -> {
                if (x < 8.45) {
                    require(body.sprint() && frame.ground(), "need a flat sprint");
                    key(GLFW_KEY_W, GLFW_RELEASE);
                    next(Stage.BRAKE);
                }
            }
            case BRAKE -> {
                require(frame.ground(), "lost ground while braking");
                if (age >= 16) {
                    require(body.stopped() && !body.sprint() && stops == 1, "sprint must stop once");
                    key(GLFW_KEY_W, GLFW_PRESS);
                    next(Stage.WALK);
                }
            }
            case WALK -> {
                if (hill != null) hill.step(frame, mc.gameRenderer.getMainCamera().getPosition().y);
                if (route == FLAT && !focusChecked && x > 2.1) {
                    key(GLFW_KEY_C, GLFW_PRESS);
                    DepotControls.focus(false);
                    next(Stage.FOCUS);
                } else if (!route.hall()) {
                    if (route == WEST ? x < 1.1 : x > 12.35) {
                        afterWalk = body.stamina();
                        key(GLFW_KEY_W, GLFW_RELEASE);
                        next(Stage.HOLD);
                    }
                } else if (x > 4.15) {
                    require(Math.abs(body.walkSpeed() - .525) < 1e-6, "wheel speed");
                    tap(GLFW_KEY_TAB);
                    next(Stage.BAG);
                }
            }
            case FOCUS -> {
                if (age < 5) return;
                require(body.stopped() && frame.input().blocked(), "focus loss did not stop the player");
                stoppedAt = x;
                DepotControls.focus(true);
                key(GLFW_KEY_C, GLFW_RELEASE);
                key(GLFW_KEY_W, GLFW_REPEAT);
                next(Stage.RESUME);
            }
            case RESUME -> {
                if (age < 5) return;
                require(x == stoppedAt && body.height() == 1 && !frame.input().blocked(), "stale input on refocus");
                focusChecked = true;
                key(GLFW_KEY_W, GLFW_RELEASE);
                key(GLFW_KEY_W, GLFW_PRESS);
                next(Stage.WALK);
            }
            case BAG -> {
                if (!frame.input().blocked()) return;
                require(mc.screen != null && body.stopped(), "open bag did not stop");
                if (stoppedAt == 0) {
                    stoppedAt = x;
                    key(GLFW_KEY_D, GLFW_PRESS);
                    if (route == EMPTY) {
                        var pos = DepotBridge.center(Loadout.item(DepotBridge.view(), "mceft:flask"));
                        var window = mc.getWindow();
                        ((DepotWheel) mc.mouseHandler).depot$move(window.getWindow(),
                                (pos[0] + .5) * window.getScreenWidth() / mc.screen.width,
                                (pos[1] + .5) * window.getScreenHeight() / mc.screen.height);
                    }
                    wheel(1);
                    if (route == PACK) shot = "bag";
                }
                require(x == stoppedAt, "sliding with bag");
                if (age >= 12 && exerciseBag(mc, frame)) {
                    tap(GLFW_KEY_TAB);
                    key(GLFW_KEY_W, GLFW_REPEAT);
                    next(Stage.CLOSED);
                }
            }
            case CLOSED -> {
                require(mc.screen == null && x == stoppedAt && frame.input().right() == 0, "held direction replay");
                require(Math.abs(body.walkSpeed() - .525) < 1e-6, "bag scroll leaked");
                if (age >= 8) {
                    key(GLFW_KEY_W, GLFW_RELEASE);
                    key(GLFW_KEY_D, GLFW_RELEASE);
                    key(GLFW_KEY_C, GLFW_PRESS);
                    wheel(-7);
                    key(GLFW_KEY_C, GLFW_RELEASE);
                    next(Stage.DOWN);
                }
            }
            case DOWN -> {
                if (body.height() > 0) return;
                require(body.icon() == 0 && Math.abs(body.walkSpeed() - .525) < 1e-6, "crouch chord");
                key(GLFW_KEY_W, GLFW_PRESS);
                next(Stage.LOW);
            }
            case LOW -> {
                if (x > 6.5) {
                    key(GLFW_KEY_W, GLFW_RELEASE);
                    tap(GLFW_KEY_C);
                    next(Stage.DENIED);
                }
            }
            case DENIED -> {
                require(body.height() == 0, "stood under ceiling");
                if (age >= 12) {
                    require(run.trace.rejectedRise(since, frame.tick()), "no server rejection for this C press");
                    require(mc.player.getEyeHeight() < 1.2 && mc.player.getBbHeight() < 1.5, "client height");
                    require(mc.gameRenderer.getMainCamera().getPosition().y < Y + 1.45, "camera crossed ceiling");
                    if (route == EMPTY) shot = "underpass";
                    key(GLFW_KEY_W, GLFW_PRESS);
                    next(Stage.CLEAR);
                }
            }
            case CLEAR -> {
                if (x > 8.52) {
                    require(body.height() == 0, "automatic stand after obstruction");
                    key(GLFW_KEY_W, GLFW_RELEASE);
                    tap(GLFW_KEY_C);
                    next(Stage.STAND);
                }
            }
            case STAND -> {
                if (age >= 10 && body.height() == 1) {
                    stoppedAt = x;
                    key(GLFW_KEY_LEFT_ALT, GLFW_PRESS);
                    key(GLFW_KEY_A, GLFW_PRESS);
                    next(Stage.FINE_LEFT);
                }
            }
            case FINE_LEFT -> {
                if (body.lean() <= -.2) {
                    key(GLFW_KEY_LEFT_ALT, GLFW_RELEASE);
                    next(Stage.FINE_HOLD);
                }
            }
            case FINE_HOLD -> {
                require(x == stoppedAt && frame.feet().z == .5, "strafe leaked from Alt+A");
                if (age >= 3 && heldLean == 0) heldLean = body.lean();
                if (age >= 8) {
                    require(heldLean == body.lean() && heldLean > -.5, "fine lean did not hold");
                    var camera = mc.gameRenderer.getMainCamera();
                    require(Math.abs(camera.getRoll() - heldLean * 8) < .1, "intermediate camera roll");
                    key(GLFW_KEY_A, GLFW_RELEASE);
                    key(GLFW_KEY_LEFT_ALT, GLFW_PRESS);
                    key(GLFW_KEY_D, GLFW_PRESS);
                    next(Stage.FINE_BACK);
                }
            }
            case FINE_BACK -> {
                require(x == stoppedAt && frame.feet().z == .5, "strafe leaked from Alt+D");
                if (body.lean() >= -.12) {
                    require(body.lean() < 0 && body.lean() > heldLean, "fine lean did not reverse");
                    key(GLFW_KEY_D, GLFW_RELEASE);
                    key(GLFW_KEY_LEFT_ALT, GLFW_RELEASE);
                    tap(GLFW_KEY_Q);
                    next(Stage.FINE_CENTER);
                }
            }
            case FINE_CENTER -> {
                if (age >= 6) {
                    require(body.lean() == 0 && frame.feet().z == .5, "fine lean did not reset");
                    tap(GLFW_KEY_Q);
                    next(Stage.LEFT);
                }
            }
            case LEFT -> {
                if (age >= 10) {
                    require(body.lean() < -.9, "left lean");
                    var camera = mc.gameRenderer.getMainCamera();
                    require(camera.getPosition().z < .32 && camera.getRoll() < -4, "camera did not lean left");
                    if (route == ITEM && shot == null) shot = "held-lean";
                    tap(GLFW_KEY_E);
                    next(Stage.RIGHT);
                }
            }
            case RIGHT -> {
                if (age >= 14) {
                    require(body.lean() > .9, "right lean");
                    var camera = mc.gameRenderer.getMainCamera();
                    require(camera.getPosition().z > .68 && camera.getRoll() > 4, "camera did not lean right");
                    tap(GLFW_KEY_E);
                    next(Stage.CENTER);
                }
            }
            case CENTER -> {
                if (age >= 9) {
                    var camera = mc.gameRenderer.getMainCamera();
                    require(body.lean() == 0 && Math.abs(camera.getPosition().z - .5) < .06
                            && Math.abs(camera.getRoll()) < .01, "recenter");
                    key(GLFW_KEY_W, GLFW_PRESS);
                    tap(GLFW_KEY_LEFT_SHIFT);
                    next(Stage.RUN);
                }
            }
            case RUN -> {
                if (x > 12.12) {
                    key(GLFW_KEY_W, GLFW_RELEASE);
                    next(Stage.HOLD);
                }
            }
            case HOLD -> {
                if (age >= 20) run.demonstration = "";
                if (age >= 12) require(body.stopped() && !body.sprint(), "did not stop in exit");
                if (age >= 30 && route == PACK && shot == null && age < 32) shot = "exit";
            }
        }
    }

    private boolean exerciseBag(Minecraft mc, MotionDriver.Frame frame) {
        if (DepotBridge.waiting() || frame.tick() - lastClick < 4) return false;
        var view = DepotBridge.view();
        var bag = Loadout.item(view, "mceft:canvas_pack");
        var cell = Loadout.item(view, "mceft:cell");
        if (run.route == EMPTY) {
            controlRight();
            require(run.trace.observed("ThrowItem") && run.trace.targeted("mceft:flask"), "bag target or chord");
            require(DepotBridge.view() == view && !DepotBridge.waiting(), "probe mutated the inventory");
            // A single click must leave Tab free to close the entire screen.
            DepotBridge.click(Loadout.item(view, "mceft:flask"), 0, false);
            return true;
        }
        lastClick = frame.tick();
        if (run.route == ITEM) {
            if (bagStage++ == 0) {
                DepotBridge.click(bag, 0, false);
                DepotBridge.click(bag, 0, false);
                shot = "container";
                return false;
            }
            tap(GLFW_KEY_TAB);
            require(mc.screen != null && frame.input().blocked(), "child window closed the bag");
            DepotBridge.click(bag, 1, false);
            tap(GLFW_KEY_TAB);
            require(mc.screen != null, "right-click menu lost bag");
            return true;
        }
        // Move the actual battery via the grid and back. The held W must stay quarantined throughout.
        if (bagStage == 0) {
            DepotBridge.click(cell, 0, true);
            bagStage++;
            return false;
        }
        if (bagStage == 1) {
            require(cell.container() == null && frame.carry().grams() == 750, "bag -> stash");
            DepotBridge.click(cell, 0, true);
            bagStage++;
            return false;
        }
        require(run.expected.equals(Loadout.from(view)) && frame.carry().grams() == 930, "stash -> bag");
        DepotBridge.click(cell, 0, false);
        Depot.LOG.info("Depot bag weight verified 930 -> 750 -> 930 g, original cell 72%");
        return true;
    }

    void finish(Visit visit) throws IOException {
        saveTrace();
        long held = visit.millis() - firstHold;
        if (hill != null) hill.finish();
        if (run.route == CRAWL) {
            require(capturedProne && Files.exists(Depot.WORK.resolve("prone.png")), "prone HUD");
            require(gaits.contains("CRAWL") && gaits.contains("CROUCH") && gaits.contains("WALK"),
                    "missing crawl, crouch or walk contact");
        }
        if (run.route == SIDE) require(!gaits.contains("CRAWL"), "side roll counted as crawling");
        if (run.route == WEST) require(stops == 1 && gaits.contains("RUN") && gaits.contains("WALK"),
                "expected sprint, brake and walk");
        if (run.route == AIR) require(capturedHands && Files.exists(Depot.WORK.resolve("climb.png")), "climb HUD");
        require(firstHold >= 0 && held >= run.route.holdMs() && visit.phase() == Phase.EXTRACTED, "exit");
        require(stage == Stage.HOLD && run.frame.distance() >= 11, "insufficient travel");
        // On RAW, three climbs and the downhill drops leave just one walk contact and the final landing.
        if (run.route == RAW) require(sequence >= 2 && gaits.contains("WALK") && gaits.contains("LAND"),
                "missing hill contact");
        else require(sequence > 2, "insufficient steps");
        if (run.route == GRADE || run.route == RAW)
            require(surfaces.contains("soil"), "no dirt contact");
        else require(surfaces.contains("concrete"), "no stone step");
        require(lastPlayed == sequence && dispatches == sequence, "missing local step dispatch");
        Depot.LOG.info("Depot audio {} · {} dispatched, {} accepted", run.route, lastPlayed, acceptedSteps);
        if (run.route.hall()) {
            require(openDoor && stepUp && sprint, "incomplete hall");
            require(surfaces.contains("wood") && gaits.contains("CROUCH"), "missing wood/crouch contact");
        }
        if (run.route == HEAVY_14) require(afterWalk < beforeWalk, "49 kg should drain");
        if (run.route == HEAVY_15) require(afterWalk > beforeWalk, "49 kg should recover");
        if (run.route == LIGHT_12 || run.route == LIGHT_13) {
            require(run.frame.carry().heavy() == (run.route == LIGHT_12), "28 kg threshold");
        }
        require(run.expected.equals(Loadout.from(DepotBridge.view())), "changed loadout");
        completed = true;
        Depot.LOG.info("Depot checked {} · {} ms · {} contacts · {} · {} · {} -> {}", run.route, held,
                sequence, surfaces, gaits, beforeWalk, run.route.hall() ? run.frame.body().stamina() : afterWalk);
    }

    void saveTrace() throws IOException {
        Files.writeString(Depot.WORK.resolve(run.route.name() + ".tsv"), trace);
    }

    private static final boolean FRAMES = Boolean.getBoolean("mceft.depot.frames");
    private static long lastFrame;

    static void capture(RenderFrameEvent.Post event) {
        var current = Depot.session;
        if (current != null && current.active && current.pose != null) current.pose.rendered();
        if (!FRAMES && shot == null) return;
        var run = Depot.session;
        long now = System.nanoTime() / 1_000_000;
        boolean film = FRAMES && run != null && run.frame != null && now - lastFrame >= 25
                && !run.demonstration.isEmpty();
        if (shot == null && !film) return;
        try (var image = Screenshot.takeScreenshot(Minecraft.getInstance().getMainRenderTarget())) {
            if (film) {
                lastFrame = now;
                var dir = Files.createDirectories(Depot.WORK.resolve("frames").resolve(run.route.name()));
                image.writeToFile(dir.resolve(now + ".png"));
            }
            if (shot != null) image.writeToFile(Depot.WORK.resolve(shot + ".png"));
            shot = null;
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    boolean restored(Minecraft mc) {
        require(completed && Depot.route == run.route, "replay interrupted");
        if (!run.released || DepotBridge.waiting() || !mc.player.getMainHandItem().isEmpty()) return false;
        require(mc.options.getCameraType() == CameraType.THIRD_PERSON_BACK
                && mc.player.getInventory().selected == 2, "camera or hotbar not restored");
        if (DepotControls.owns(mc.player) || Math.abs(mc.player.getBbHeight() - 1.8) > 1e-5) {
            throw new IllegalStateException("Vanilla dimensions not restored");
        }
        key(GLFW_KEY_W, GLFW_PRESS);
        if (!mc.options.keyUp.isDown()) throw new IllegalStateException("Vanilla input still masked");
        key(GLFW_KEY_W, GLFW_RELEASE);
        Depot.LOG.info("Depot restored {} · camera, slot, dimensions and vanilla W", run.name);
        return true;
    }
}
