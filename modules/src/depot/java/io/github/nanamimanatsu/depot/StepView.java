package io.github.nanamimanatsu.depot;

/** Ease one marked riser over eight client ticks. Never feed this offset back into body or aim. */
final class StepView {
    static final double RATE = .125;
    private boolean onPath;
    private double lastY, previous, offset;

    void sample(double y, boolean walking) {
        double delta = y - lastY;
        if (walking && onPath && Math.abs(delta) <= 1.00001) {
            previous = offset;
            double gap = offset - delta;
            offset = Math.copySign(Math.min(1 - RATE, Math.max(0, Math.abs(gap) - RATE)), gap);
        } else {
            previous = offset = 0;
        }
        lastY = y;
        onPath = walking;
    }

    double correction(double partial) {
        return previous + (offset - previous) * partial;
    }
}
