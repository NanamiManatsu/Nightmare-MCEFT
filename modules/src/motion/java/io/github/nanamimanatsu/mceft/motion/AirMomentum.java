package io.github.nanamimanatsu.mceft.motion;

import net.minecraft.world.phys.Vec3;

/** A jump can change speed along its launch axis, never steer into a different world direction. */
final class AirMomentum {
    private Vec3 direction = Vec3.ZERO, axis = Vec3.ZERO;
    private double launch, speed;

    static Vec3 afterLanding(Vec3 previous, double groundSpeed) {
        double limit = groundSpeed * Traversal.LANDING_FACTOR * MotionBody.DT;
        double distance = previous.horizontalDistance();
        return distance <= limit ? previous : previous.scale(limit / distance);
    }

    void begin(Vec3 previous) {
        launch = speed = previous.horizontalDistance() / MotionBody.DT;
        axis = direction = launch < .1 ? Vec3.ZERO : new Vec3(previous.x, 0, previous.z).normalize();
    }

    Vec3 step(MotionInput input, float yaw) {
        if (direction == Vec3.ZERO) return Vec3.ZERO;
        var wish = new Vec3(-input.right(), 0, input.forward()).normalize().yRot((float) -Math.toRadians(yaw));
        double dot = axis.dot(wish);
        double target = dot > .966 ? Math.max(2, 1.2 * launch) : dot < -.966 ? .6 * launch : .9 * launch;
        speed += (target - speed) * (5 * MotionBody.DT);
        return direction.scale(speed * MotionBody.DT);
    }

    void clip(boolean blockedX, boolean blockedZ) {
        // Project once. Re-normalizing here would convert momentum into a lateral boost.
        direction = new Vec3(blockedX ? 0 : direction.x, 0, blockedZ ? 0 : direction.z);
        if (direction.horizontalDistanceSqr() < 1e-12) direction = Vec3.ZERO;
    }
}
