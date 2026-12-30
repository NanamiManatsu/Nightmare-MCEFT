package io.github.nanamimanatsu.mceft.motion;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.function.Predicate;

/** A server snapshot fixes the approach vector, while support and clearance are always queried live. */
final class DepotObstacle implements Crossing.Space {
    private record Interval(double enter, double exit, double height) {}
    private static final double EPS = .00001;
    private Entity player;
    final Vec3 heading;
    private final Vec3 feet;
    private BlockPos contact;

    BlockPos contact() { return contact; }
    private final AABB bounds;

    private Predicate<AABB> occupied;

    void bind(Entity actor, Predicate<AABB> occupied) {
        player = actor;
        this.occupied = occupied;
    }

    private boolean vacant(AABB box) {
        return player.level().noCollision(player, box) && !occupied.test(box);
    }

    DepotObstacle(Entity player, float yaw) {
        this.player = player;
        heading = new Vec3(0, 0, 1).yRot((float) -Math.toRadians(yaw));
        feet = player.position();
        bounds = player.getBoundingBox().deflate(EPS);
    }

    private static double[] slab(double start, double direction, double min, double max) {
        if (Math.abs(direction) < EPS)
            return start < min || start > max ? null : new double[]{-20, 20};
        double a = (min - start) / direction, b = (max - start) / direction;
        return new double[]{Math.min(a, b), Math.max(a, b)};
    }

    @Override public Crossing.Face obstacle() {
        var ray = new AABB(feet, feet.add(heading.scale(11.1)).add(0, 1.32, 0))
                .inflate(.001, 0, .001).move(0, EPS, 0);
        var hits = new ArrayList<Interval>();
        for (var shape : player.level().getBlockCollisions(player, ray)) {
            for (AABB box : shape.toAabbs()) {
                var x = slab(feet.x, heading.x, box.minX, box.maxX);
                var z = slab(feet.z, heading.z, box.minZ, box.maxZ);
                if (x == null || z == null || box.maxY <= feet.y + EPS) continue;
                double enter = Math.max(x[0], z[0]), exit = Math.min(x[1], z[1]);
                if (exit > Math.max(0, enter) + EPS)
                    hits.add(new Interval(enter, exit, box.maxY - feet.y));
            }
        }
        if (hits.isEmpty()) return null;
        hits.sort(Comparator.comparingDouble(Interval::enter));
        var first = hits.getFirst();
        double radius = .3 * (Math.abs(heading.x) + Math.abs(heading.z));
        if (first.enter > radius + .50) return null;
        double back = first.exit;
        double height = first.height;
        for (var h : hits) {
            if (h.enter > back + EPS) break;
            if (h.enter <= first.enter + EPS) height = Math.max(height, h.height);
            if (Math.abs(h.height - height) < EPS) back = Math.max(back, h.exit);
        }
        // Probe just inside the leading lip, including panes and open trapdoors.
        contact = BlockPos.containing(feet.add(heading.scale(first.enter + EPS)).add(0, height - EPS, 0));
        return new Crossing.Face(Math.max(0, first.enter - radius), radius, height, back - first.enter);
    }

    private Vec3 offset(Crossing.Point p) {
        return heading.scale(p.forward()).add(0, p.up(), 0);
    }

    @Override public boolean clear(Crossing.Point from, Crossing.Point to) {
        Vec3 start = offset(from);
        return vacant(bounds.move(start).expandTowards(offset(to).subtract(start)));
    }

    @Override public boolean supported(Crossing.Point end) {
        Vec3 centre = feet.add(offset(end));
        AABB pad = new AABB(centre.x - .03, centre.y - .01, centre.z - .03,
                centre.x + .03, centre.y + EPS, centre.z + .03);
        return player.level().getBlockCollisions(player, pad).iterator().hasNext()
                && vacant(bounds.move(offset(end)));
    }
}
