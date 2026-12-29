package io.github.nanamimanatsu.mceft.motion;

/** One 50 ms step. Velocity in blocks/tick so an uncontrolled fall can keep an entity's impulse. */
final class Gravity {
    private Gravity() {}

    // One simulation tick advances the vertical arc by 60 ms. Scaling both launch and
    // acceleration keeps the continuous apex (including strength and load) unchanged.
    private static final double ARC_STEP = 1.20 / 20;
    private static final double CHANGE = 9.81 * ARC_STEP * ARC_STEP;

    static double launch(double blocksPerSecond) { return blocksPerSecond * ARC_STEP; }

    static double displacement(double velocity) { return velocity - CHANGE * .5; }

    static double next(double velocity) { return velocity - CHANGE; }
}
