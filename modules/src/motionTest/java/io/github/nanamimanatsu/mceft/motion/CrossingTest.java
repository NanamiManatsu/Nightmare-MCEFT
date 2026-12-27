package io.github.nanamimanatsu.mceft.motion;

import org.junit.jupiter.api.Test;

import static io.github.nanamimanatsu.mceft.motion.Crossing.*;
import static org.junit.jupiter.api.Assertions.*;

class CrossingTest {
    static final class Scene implements Space {
        Face face;
        boolean free = true, beyond = true, top = true;
        Scene(double height, double depth) { face = new Face(.50, .30, height, depth); }
        public Face obstacle() { return face; }
        public boolean supported(Point p) { return p.up() == 0 ? beyond : top; }
        public boolean clear(Point a, Point b) { return free; }
    }

    private final Carry light = new Carry(0, 0, 0);
    private Plan tryFace(double height, double depth) {
        return choose(new Scene(height, depth), light, false, false, 2, 80);
    }

    @Test void manualGeometryAndSupport() {
        assertNull(tryFace(.2499, .4));
        assertFalse(tryFace(.25, .41).climb());
        assertFalse(tryFace(1.10, .41).climb());
        assertTrue(tryFace(1.1001, .41).climb());
        assertTrue(tryFace(.25, .4101).climb());
        assertTrue(tryFace(1.31, 10).climb());
        assertNull(tryFace(1.3101, 10));
        assertNull(tryFace(1, 10.001));
        var space = new Scene(.8, .3);
        space.beyond = false;
        assertTrue(choose(space, light, false, false, 1, 80).climb());
        assertNull(choose(space, light, false, true, 1, 80));
        space.top = false;
        assertNull(choose(space, light, false, false, 2, 80));
        space.beyond = true;
        assertFalse(choose(space, light, false, true, 2, 80).climb());
        space.free = false;
        assertNull(choose(space, light, false, false, 2, 80));
        space.free = true;
        space.face = new Face(.5001, .3, .8, .3);
        assertNull(choose(space, light, false, false, 2, 80));
    }

    @Test void supportUsesActualArmAvailabilityAndANonInclusiveThreshold() {
        assertEquals(0, choose(new Scene(.65, .3), light, false, false, 0, 0).hands());
        assertNull(choose(new Scene(.6501, .3), light, false, false, 0, 80));
        assertNull(choose(new Scene(.6501, .3), light, false, false, 1, 15));
        assertEquals(1, choose(new Scene(1.2, 1), light, false, false, 1, 15.01).hands());
        assertNull(choose(new Scene(1.2001, 1), light, false, false, 1, 80));
        assertEquals(2, tryFace(1.2001, 1).hands());
    }

    @Test void sittingAndStandingUseDifferentLoadRangesAndSeparateArms() {
        var space = new Scene(1, .20);
        var walk = choose(space, light, false, false, 2, 80);
        assertEquals(0, walk.legsCost());
        assertEquals(5, walk.handsCost());
        assertEquals(1.25, walk.speed());
        assertEquals(5, choose(space, light, true, false, 1, 80).legsCost());
        var heavy = new Carry(65_500, 0, 0);
        var vault = choose(space, heavy, false, false, 1, 80);
        assertEquals(12.5, vault.legsCost());
        assertEquals(10.5, vault.handsCost());
        assertEquals(1.075, vault.speed(), 1e-8);
        var climb = choose(new Scene(1.3, 1), heavy, false, false, 2, 80);
        assertEquals(10, climb.legsCost());
        assertEquals(18.5, climb.handsCost());
        assertEquals(.95, climb.speed(), 1e-8);
        assertEquals(1.3, climb.path().getLast().up(), 1e-8);
        assertEquals(5 + 15 * heavy.load(), choose(space, heavy, true, false, 2, 80).legsCost());
        assertTrue(choose(space, new Carry(65_500, 50, 0), false, false, 2, 80).legsCost() < 12.5);
    }

    @Test void sweepNeverCutsTheCornerOrOmitsARejectedSegment() {
        var s = new Scene(1, .4);
        var path = choose(s, light, false, false, 2, 80).path();
        assertEquals(new Point(0, 0), path.getFirst());
        assertEquals(0, path.getLast().up(), 1e-9);
        for (int i = 1; i < path.size(); i++) {
            Point a = path.get(i - 1), b = path.get(i);
            double dx = b.forward() - a.forward(), dy = b.up() - a.up();
            assertTrue(dx == 0 || dy == 0 && a.up() > 1);
            assertTrue(Math.hypot(dx, dy) <= .250001);
        }
        Space roof = new Space() {
            public Face obstacle() { return s.face; }
            public boolean supported(Point p) { return true; }
            public boolean clear(Point a, Point b) { return b.up() <= 1; }
        };
        assertNull(choose(roof, light, false, false, 2, 80));
    }
}
