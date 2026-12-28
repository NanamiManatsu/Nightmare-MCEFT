package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.motion.MotionDriver;
import io.github.nanamimanatsu.mceft.motion.Traversal;

import static io.github.nanamimanatsu.depot.DepotCheck.*;
import static io.github.nanamimanatsu.depot.DepotRoute.*;
import static org.lwjgl.glfw.GLFW.*;

/** W stays down across every route. Retry Space only after proving that the previous input stopped. */
final class DepotSlopeCheck {
    private final DepotSession run;
    private int rises, descents, presses, blockedSince;
    private double last, peak;
    private int upFrames, downFrames;
    private boolean space, upShot, downShot, wallShot;

    DepotSlopeCheck(DepotSession run) {
        this.run = run;
        run.demonstration = run.route.label + "    W";
    }

    private void check(boolean ok, String what) {
        if (!ok) throw new IllegalStateException(run.route + " " + what + " " + run.frame);
    }

    void step(MotionDriver.Frame frame, double eyeY) {
        var action = frame.traversal();
        double x = frame.feet().x, y = frame.feet().y - Y;
        peak = Math.max(y, peak);
        check(action.jumps() == 0 && action.vaults() == 0, "unexpected action");
        if (run.route == GRADE) {
            check(frame.ground() && action.phase() == Traversal.Phase.FREE && action.climbs() == 0
                    && action.hands() == action.handsCapacity(), "assisted step lost contact or used hands");
            check(Math.abs(y - Math.round(y)) < .001 && Math.abs(y - last) < 1.001, "skipped step");
            // Once the body is well past a riser, the rendered eye should still be easing through it.
            double view = eyeY - frame.eye() - Y;
            if (x > 2.2 && x < 3.6 && view > .05 && view < .95) upFrames++;
            if (x > 8.8 && x < 10.2 && view > 2.05 && view < 2.95) downFrames++;
            if (y > last) rises++;
            if (y < last) descents++;
            if (!upShot && x >= 2.5) { picture("gradeUp"); upShot = true; }
            if (!downShot && x >= 7) { picture("gradeDown"); downShot = true; }
            last = y;
            return;
        }

        boolean wall = run.route == STAIRS;
        int count = wall ? 1 : 3;
        if (action.climbs() == count && space) {
            key(GLFW_KEY_SPACE, GLFW_RELEASE);
            space = false;
            run.demonstration = run.route.label + "    W";
        }
        if (presses >= count || action.phase() != Traversal.Phase.FREE || !frame.ground()) return;
        double stop = wall ? 8.7 : 1.7 + 2 * presses;
        if (x < stop - .001) return;
        check(Math.abs(x - stop) < .001 && Math.abs(y - (wall ? 0 : presses)) < .001
                && action.climbs() == presses, "walked over unmarked obstacle");
        if (blockedSince == 0) blockedSince = frame.tick();
        if (frame.tick() - blockedSince < 7) return;
        if (presses == 0 && !wallShot) {
            if (wall) check(Math.abs(peak - 1.5) < .001, "slab ramp");
            picture(wall ? "dirtWall" : "plainSlope");
            wallShot = true;
            return;
        }
        if (space) key(GLFW_KEY_SPACE, GLFW_RELEASE);
        key(GLFW_KEY_SPACE, GLFW_PRESS);
        space = true;
        presses++;
        blockedSince = 0;
        run.demonstration = run.route.label + "    W + 空格    " + presses;
        run.trace.record(run.trace.now(), "obstacle", "climb " + presses);
    }

    void finish() {
        var frame = run.frame;
        int expected = run.route == GRADE ? 0 : run.route == RAW ? 3 : 1;
        check(presses == expected && frame.traversal().climbs() == expected && !space, "climb count");
        check(Math.abs(frame.feet().y - Y) < .001 && frame.ground(), "return to flat");
        if (run.route == GRADE) {
            check(rises == 3 && descents == 3 && peak == 3 && upShot && downShot, "hill");
            check(upFrames >= 2 && downFrames >= 2, "abrupt view change");
        } else check(wallShot && peak >= (run.route == RAW ? 3 : 1.5), "missing obstacle");
        Depot.LOG.info("Depot slope {} · peak {} · {} climbs · {} rises · {} descents",
                run.route, peak, presses, rises, descents);
    }
}
