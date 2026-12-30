package io.github.nanamimanatsu.mceft.motion;

/**
 * Local walk velocity in blocks per full tick. Integrate only the available time slice.
 * Research 10 gives response parameters, not the animation. The exponential speed response
 * and finite direction blend below are our block-space approximation.
 */
final class WalkResponse {
    private static final double TICK = MotionBody.DT, TURN = .15;
    private double speed, headingF, headingR, turnLeft, factor = 1;
    double forward, right;

    void reset(double f, double r) {
        speed = Math.hypot(f, r);
        headingF = speed == 0 ? 0 : f / speed;
        headingR = speed == 0 ? 0 : r / speed;
        turnLeft = 0;
        factor = 1;
    }

    void advance(int f, int r, boolean changed, double limit, double inertia, double seconds) {
        boolean released = f == 0 && r == 0;
        double target = released ? 0 : limit;
        double dirF = headingF, dirR = headingR;
        if (released) {
            turnLeft = 0;
        } else {
            factor = r == 0 ? 1 : f == 0 ? 2 - inertia : 1.4 - .4 * inertia;
            double length = Math.hypot(f, r);
            double unitF = f / length, unitR = r / length;
            if (changed) turnLeft = speed == 0 ? 0 : TURN;
            if (turnLeft > 0) {
                // Quadratic ease-out. Average the direction over the slice, keep its end for the next.
                double u = Math.min(seconds / turnLeft, 1);
                double mean = u - u * u / 3;
                dirF += (unitF - headingF) * mean;
                dirR += (unitR - headingR) * mean;
                headingF += (unitF - headingF) * u * (2 - u);
                headingR += (unitR - headingR) * u * (2 - u);
                turnLeft = Math.max(0, turnLeft - seconds);
            } else {
                dirF = headingF = unitF;
                dirR = headingR = unitR;
            }
        }
        double tau = (.0025 + .1645 * inertia) * factor;
        if (released || target < speed) tau /= 1.2;
        double mix = -Math.expm1(-seconds / tau);
        double travel = (target * seconds + (speed - target) * tau * mix) / TICK;
        speed += (target - speed) * mix;
        if (target == 0 && speed < .01 * TICK) speed = 0;
        forward = dirF * travel;
        right = dirR * travel;
    }
}
