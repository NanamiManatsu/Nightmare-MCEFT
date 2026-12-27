package io.github.nanamimanatsu.mceft.motion;

import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.EntityEvent;

/** One instance per side. No player or world reference is used by the other side. */
public final class Avatar {
    private final Player player;
    private double height = 1;
    private boolean prone;
    private static final EntityDimensions LOW = EntityDimensions.scalable(.6f, (float) Prone.HEIGHT)
            .withEyeHeight((float) (Prone.HEIGHT - .18));

    public Avatar(Player player) { this.player = player; }

    static EntityDimensions dimensions(MotionBody body) {
        return body.prone() ? LOW : dimensions(body.height());
    }

    public static EntityDimensions dimensions(double height) {
        float h = (float) (1.35 + .45 * height);
        return EntityDimensions.scalable(.6f, h).withEyeHeight(h - .18f);
    }

    public void resize(EntityEvent.Size event) {
        if (event.getEntity() == player) event.setNewSize(prone ? LOW : dimensions(height));
    }

    boolean fits(double target) {
        var box = dimensions(target).makeBoundingBox(player.position());
        return player.level().noCollision(player, box.deflate(1e-6));
    }

    private boolean clear(double x, double z) {
        var box = LOW.makeBoundingBox(player.position().add(x, 0, z)).deflate(1e-6);
        return player.level().noCollision(player, box);
    }

    private double floor(double x, double z) {
        var point = player.position().add(x, 0, z);
        var hit = player.level().clip(new ClipContext(point.add(0, .51, 0), point.add(0, -.55, 0),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        return hit.getType() == HitResult.Type.MISS ? Double.NaN : hit.getLocation().y;
    }

    Lateral.Reason lateral(Vec3 right, double delta, boolean lying, float yaw) {
        var step = right.scale(delta);
        if (!player.level().noCollision(player, player.getBoundingBox().deflate(1e-6).expandTowards(step)))
            return Lateral.Reason.NO_ROOM;
        if (lying && Prone.fraction(this::clear, step.x, step.z, yaw) < 1)
            return Lateral.Reason.NO_ROOM;
        var along = new Vec3(0, 0, 1).yRot((float) -Math.toRadians(yaw));
        for (int i = lying ? -1 : 0; i <= (lying ? 1 : 0); i++) {
            var foot = step.add(along.scale(i * Prone.END));
            double support = floor(foot.x, foot.z);
            if (!Double.isFinite(support) || Math.abs(support - player.getY()) > .5)
                return Lateral.Reason.NO_SUPPORT;
        }
        return Lateral.Reason.NONE;
    }

    double lean(double amount, float yaw) {
        double permitted = limit(player, player.getEyePosition(), yaw, amount);
        if (prone && permitted != 0) {
            Vec3 right = shift(yaw, 1).normalize();
            if (lateral(right, permitted * .20, true, yaw) != Lateral.Reason.NONE) return 0;
        }
        return permitted;
    }

    Prone.Access entry(float yaw, boolean grounded) {
        double rad = Math.toRadians(yaw);
        double x = -Math.sin(rad) * Prone.END, z = Math.cos(rad) * Prone.END;
        double front = floor(x, z), rear = floor(-x, -z);
        boolean support = grounded && Double.isFinite(front) && Double.isFinite(rear);
        return new Prone.Access(Prone.Health.CLEAR, support, Math.toDegrees(Math.atan2(front - rear, 2 * Prone.END)),
                Prone.fits(this::clear, 0, 0, yaw));
    }

    public float turn(float from, float to) {
        return (float) Prone.turn(this::clear, from, to);
    }

    Vec3 crawl(Vec3 step, float yaw) {
        double fraction = Prone.fraction(this::clear, step.x, step.z, yaw);
        return new Vec3(step.x * fraction, step.y, step.z * fraction);
    }

    public void apply(double next, boolean sprint, boolean lying) {
        var pose = lying ? Pose.SWIMMING : next < .6 ? Pose.CROUCHING : Pose.STANDING;
        boolean changed = height != next || prone != lying;
        prone = lying;
        height = next;
        player.setForcedPose(pose);
        if (player.getPose() != pose) player.setPose(pose);
        else if (changed) player.refreshDimensions();
        if (player.isSprinting() != sprint) player.setSprinting(sprint);
    }

    public void release() {
        prone = false;
        height = 1;
        player.setForcedPose(null);
        player.setSprinting(false);
        player.setPose(fits(1) ? Pose.STANDING : Pose.CROUCHING);
        player.refreshDimensions();
    }

    public static Vec3 shift(float yaw, double lean) {
        double angle = Math.toRadians(yaw);
        return new Vec3(-Math.cos(angle) * .32 * lean, 0, -Math.sin(angle) * .32 * lean);
    }

    /** Sweep the whole near-eye volume, including the path to the requested camera position. */
    public static double limit(Player player, Vec3 eye, float yaw, double lean) {
        if (lean == 0) return 0;
        var near = new AABB(eye, eye).inflate(.12);
        for (int i = 8; i >= 1; i--) {
            double test = lean * i / 8;
            if (player.level().noCollision(player, near.expandTowards(shift(yaw, test)))) return test;
        }
        return 0;
    }
}
