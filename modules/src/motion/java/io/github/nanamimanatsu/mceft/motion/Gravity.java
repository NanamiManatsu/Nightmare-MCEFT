package io.github.nanamimanatsu.mceft.motion;

/** One 50 ms step. Velocity in blocks/tick so an uncontrolled fall can keep an entity's impulse. */
final class Gravity {
    private Gravity() {}

    static final double TICKS_PER_SECOND = 20;
    private static final double CHANGE = 9.81 / (TICKS_PER_SECOND * TICKS_PER_SECOND);

    static double displacement(double velocity) { return velocity - CHANGE * .5; }

    static double next(double velocity) { return velocity - CHANGE; }
}
