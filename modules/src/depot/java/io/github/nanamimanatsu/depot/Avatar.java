package io.github.nanamimanatsu.depot;

import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.EntityEvent;

/** One instance per side. No player or world reference is used by the other side. */
final class Avatar {
    private final Player player;
    private double height = 1;

    Avatar(Player player) { this.player = player; }

    static EntityDimensions dimensions(double height) {
        float h = (float) (1.35 + .45 * height);
        return EntityDimensions.scalable(.6f, h).withEyeHeight(h - .18f);
    }

    void resize(EntityEvent.Size event) {
        if (event.getEntity() == player) event.setNewSize(dimensions(height));
    }

    boolean fits(double target) {
        var box = dimensions(target).makeBoundingBox(player.position());
        return player.level().noCollision(player, box.deflate(1e-6));
    }

    void apply(double next, boolean sprint) {
        var pose = next < .6 ? Pose.CROUCHING : Pose.STANDING;
        boolean changed = height != next;
        height = next;
        player.setForcedPose(pose);
        if (player.getPose() != pose) player.setPose(pose);
        else if (changed) player.refreshDimensions();
        if (player.isSprinting() != sprint) player.setSprinting(sprint);
    }

    void release() {
        player.setForcedPose(null);
        player.setSprinting(false);
        player.setPose(fits(1) ? Pose.STANDING : Pose.CROUCHING);
        player.refreshDimensions();
    }

    static Vec3 shift(float yaw, double lean) {
        double angle = Math.toRadians(yaw);
        return new Vec3(-Math.cos(angle) * .32 * lean, 0, -Math.sin(angle) * .32 * lean);
    }

    /** Sweep the whole near-eye volume, including the path to the requested camera position. */
    static double limit(Player player, Vec3 eye, float yaw, double lean) {
        if (lean == 0) return 0;
        var near = new AABB(eye, eye).inflate(.12);
        for (int i = 8; i >= 1; i--) {
            double test = lean * i / 8;
            if (player.level().noCollision(player, near.expandTowards(shift(yaw, test)))) return test;
        }
        return 0;
    }
}
