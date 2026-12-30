package io.github.nanamimanatsu.fieldprobe;

import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.JumpStage;

/** Downward-only first-person displacement. One sample per confirmed 50 ms position. */
final class JumpView {
    private JumpStage previous = JumpStage.NONE;
    private double peak, depth, lastY = Double.NaN;
    private int windup, recovery;

    void clear() {
        previous = JumpStage.NONE;
        peak = depth = 0;
        lastY = Double.NaN;
        windup = recovery = 0;
    }

    double advance(JumpStage stage, double y) {
        double dip = 0;
        if (stage == JumpStage.WINDUP) {
            recovery = 0;
            dip = -.06 * ease(Math.min(1, ++windup / 6.0));
        } else if (stage == JumpStage.AIR) {
            peak = previous == JumpStage.AIR ? Math.max(peak, y) : y;
            recovery = 0;
        } else if (stage == JumpStage.FALL) {
            if (previous != JumpStage.FALL) peak = Double.isNaN(lastY) ? y : lastY;
            peak = Math.max(peak, y);
            recovery = 0;
        } else if ((stage == JumpStage.LAND && previous == JumpStage.AIR)
                || (stage == JumpStage.NONE && previous == JumpStage.FALL && peak - y + 1e-6 >= .30)) {
            // Reach maximum knee compression one tick after contact, then damp over 300 ms.
            depth = impact(Math.max(0, peak - y));
            recovery = 6;
        } else if (recovery > 0) {
            dip = -depth * ease(recovery-- / 6.0);
        }
        if (stage != JumpStage.WINDUP) windup = 0;
        lastY = y;
        previous = stage;
        return dip;
    }

    private static double ease(double t) { return t * t * (3 - 2 * t); }

    private static double impact(double fall) {
        // The fall-distance curve is in posture units. Limit the visual share of the
        // 0.45 block stance range, especially on clipped jumps and long drops.
        double t = Math.clamp((fall - .2) / 2.8, 0, 1);
        double pose = .3 + 1.7 * ease(t) + 2.8 * t * (1 - t) * (.05041 * (1 - t) - .03863 * t);
        return Math.min(.10, .45 * .30 * pose) * Math.min(1, fall / .2);
    }
}
