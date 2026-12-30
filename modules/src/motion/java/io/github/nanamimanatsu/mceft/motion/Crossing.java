package io.github.nanamimanatsu.mceft.motion;

import java.util.ArrayList;
import java.util.List;

/** Distances are in the vertical plane fixed at confirmation. The world owns all geometry. */
public final class Crossing {
    public record Face(double gap, double radius, double height, double depth) {
        public Face {
            if (!Double.isFinite(gap + radius + height + depth) || gap < 0 || radius <= 0 || depth < 0)
                throw new IllegalArgumentException("Invalid obstacle");
        }

        // A full-height broad step can be jumped. Keep thin obstacles on the vault path.
        boolean ledge() {
            return gap <= .50 && Math.abs(height - 1) < 1e-5 && depth > .41;
        }
    }
    public record Point(double forward, double up) {}
    public interface Space {
        Face obstacle();
        boolean supported(Point end);
        boolean clear(Point from, Point to);
    }
    public static final Space EMPTY = new Space() {
        public Face obstacle() { return null; }
        public boolean supported(Point end) { return false; }
        public boolean clear(Point from, Point to) { return false; }
    };

    public record Plan(boolean climb, int hands, double legsCost, double handsCost,
                       double speed, List<Point> path) {
        public Plan { path = List.copyOf(path); }
    }

    private Crossing() {}

    public static Plan choose(Space space, Carry carry, boolean crouched, boolean sprint,
                              int handsFree, double handsStamina) {
        return choose(space, carry, crouched, sprint, handsFree, handsStamina, false);
    }

    static Plan choose(Space space, Carry carry, boolean crouched, boolean sprint,
                       int handsFree, double handsStamina, boolean allowTap) {
        Face face = space.obstacle();
        if (allowTap && face != null && face.ledge()) return null;
        if (face == null || face.gap > .50 || face.height < .25 || face.height > 1.31 || face.depth > 10)
            return null;
        double load = crouched ? carry.load() : carry.walkLoad();
        if (face.height <= 1.10 && face.depth <= .41) {
            var vault = attempt(space, face, false, load, crouched, handsFree, handsStamina);
            if (vault != null) return vault;
        }
        return sprint ? null : attempt(space, face, true, load, crouched, handsFree, handsStamina);
    }

    private static Plan attempt(Space space, Face f, boolean climb, double load, boolean crouched,
                                int handsFree, double handsStamina) {
        int hands = f.height <= .65 ? 0 : climb && f.height > 1.20 ? 2 : 1;
        if (hands > handsFree || hands > 0 && handsStamina <= 15) return null;
        // For a climb place the centre on top. For a vault leave room for the trailing edge.
        double distance = f.radius + f.gap + (climb ? Math.min(f.depth / 2, f.radius + .06) :
                f.depth + f.radius + .06);
        var end = new Point(distance, climb ? f.height : 0);
        if (!space.supported(end)) return null;
        double speed = climb ? 1.10 - .30 * load : 1.25 - .35 * load;
        var points = new ArrayList<Point>();
        points.add(new Point(0, 0));
        // Lab trajectory, not an animation clip. Keep each leg axial to avoid cutting the corner.
        double top = f.height + .06;
        double stride = .20 * speed;
        if (!leg(space, points, new Point(0, top), stride)
                || !leg(space, points, new Point(distance, top), stride)
                || !leg(space, points, end, stride)) return null;
        double legs = climb ? 20 * load : !crouched && load == 0 ? 0 : 5 + 15 * load;
        double arms = hands == 0 ? 0 : !climb ? 5 + 11 * load :
                hands == 1 ? 8 + 12 * load : 12 + 13 * load;
        return new Plan(climb, hands, legs, arms, speed, points);
    }

    private static boolean leg(Space space, List<Point> points, Point end, double stride) {
        Point start = points.getLast();
        double dx = end.forward - start.forward, dy = end.up - start.up;
        int n = (int) Math.ceil(Math.hypot(dx, dy) / stride);
        for (int i = 1; i <= n; i++) {
            var next = new Point(start.forward + i * dx / n, start.up + i * dy / n);
            if (!space.clear(points.getLast(), next)) return false;
            points.add(next);
        }
        return true;
    }
}
