package io.github.nanamimanatsu.fieldprobe;

import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;

/** Render the confirmed path in scene time. Never advance beyond the newest server position. */
final class ManualViewTrack {
    private record Point(long time, Vec3 feet, double dip) {}
    private final JumpView jump = new JumpView();
    private double dip;
    private static final long MS = 1_000_000L, STEP = 50 * MS;
    private final ArrayDeque<Point> path = new ArrayDeque<>(5);
    private long expected, received, drawn = Long.MIN_VALUE;
    private boolean together;

    void clear() {
        path.clear();
        jump.clear();
        dip = 0;
        together = false;
        drawn = Long.MIN_VALUE;
    }

    void accept(long sceneMs, long now, Vec3 feet) {
        accept(sceneMs, now, feet, PeerProtocol.JumpStage.NONE);
    }

    void accept(long sceneMs, long now, Vec3 feet, PeerProtocol.JumpStage stage) {
        long time = sceneMs * MS;
        var prior = path.peekLast();
        if (prior != null) {
            long interval = time - prior.time;
            if (interval <= 0) return;
            // Do not draw a chord across a missing corner, a correction or a stalled session.
            if (interval != STEP || now - received > 3 * STEP || feet.distanceToSqr(prior.feet) > 1)
                clear();
            else {
                // Track slow server drift, not the individual jitter of network/render dispatch.
                expected += interval;
                // Allow pairs that straddle a tick. Three rapid arrivals indicate a backlog;
                // don't carry its clock offset into the next several seconds of movement.
                boolean close = now - received < STEP / 2;
                if (close && together && expected > now) {
                    expected = now;
                } else {
                    // Estimate the latest arrival from a pair. Uneven spacing can use up to
                    // 4 ms of slack, with no fixed delay on a regularly arriving stream.
                    long skew = now - received - interval;
                    long paired = now - skew / 2 + Math.min(4 * MS, Math.abs(skew) / 4);
                    expected += Math.clamp((paired - expected) / 4, -MS, 2 * MS);
                }
                together = close;
            }
        }
        if (path.isEmpty()) expected = now;
        received = now;
        if (path.size() == 5) path.removeFirst();
        path.addLast(new Point(time, feet, jump.advance(stage, feet.y)));
    }

    Vec3 sample(long now) {
        var end = path.peekLast();
        if (end == null) return null;
        long target = end.time + (now - expected) - STEP;
        drawn = Math.clamp(target, Math.max(drawn, path.getFirst().time), end.time);
        var from = path.getFirst();
        for (var to : path) {
            if (to.time > drawn) {
                double fraction = (double) (drawn - from.time) / (to.time - from.time);
                dip = from.dip + (to.dip - from.dip) * fraction;
                return from.feet.lerp(to.feet, fraction);
            }
            from = to;
        }
        dip = end.dip;
        return end.feet;
    }

    double dip() { return dip; }
}
