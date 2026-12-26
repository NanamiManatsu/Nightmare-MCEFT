package io.github.nanamimanatsu.mceft.motion;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class CarryTest {
    @Test void strengthCrossesTwoSeparateBoundaries() {
        var a = new Carry(28000, 12, 10);
        var b = new Carry(28000, 13, 10);
        assertEquals(27872, a.threshold(26));
        assertEquals(28028, b.threshold(26));
        assertTrue(a.heavy());
        assertFalse(b.heavy());
        assertEquals(0, a.walkingCost(1));
        var c = new Carry(49000, 14, 10);
        var d = new Carry(49000, 15, 10);
        assertEquals(48780, c.threshold(45));
        assertEquals(49050, d.threshold(45));
        assertEquals(.201485, c.walkingCost(1), 1e-5);
        assertEquals(0, d.walkingCost(1));
        assertEquals(4.95, d.recovery(1), 1e-6);
        assertEquals(0, new Carry(48780, 14, 10).walkingCost(1));
        assertTrue(new Carry(48781, 14, 10).walkingCost(1) > 0);
    }

    @Test void enduranceIsIndependentAndEliteIsNotAnExtraPointOfStrength() {
        assertEquals(115, new Carry(0, 0, 0).capacity());
        assertEquals(143.75, new Carry(0, 0, 25).capacity());
        assertEquals(172.5, new Carry(0, 0, 50).capacity());
        var elite = new Carry(0, 51, 51);
        assertEquals(195.5, elite.capacity(), 1e-6);
        assertEquals(7.875, elite.recovery(1), 1e-6);
        assertEquals(100100, elite.threshold(77));
        assertEquals(100100, new Carry(0, 60, 0).threshold(77));
        assertThrows(IllegalArgumentException.class, () -> new Carry(-1, 14, 10));
    }

    @Test void independentSpeedAndInertiaCurves() {
        assertEquals(.671, new Carry(0, 30, 0).walkLimit(), 1e-7);
        assertEquals(.75, new Carry(0, 30, 0).sprintBonus(), 1e-7);
        var cargo = new Carry(49000, 0, 0);
        assertEquals(.625 * 31 / 45, cargo.walkLimit(), 1e-7);
        assertEquals(.275, cargo.sprintBonus(), 1e-7);
        assertEquals(.3125, new Carry(38000, 60, 0).inertia(), 1e-7);
        assertEquals(1, new Carry(73000, 0, 0).inertia());
        assertTrue(new Carry(77000, 0, 0).overloaded());
        assertTrue(new Carry(77000, 0, 0).walkLimit() > 0);
        assertEquals(0, new Carry(80000, 0, 0).walkLimit());
    }
}
