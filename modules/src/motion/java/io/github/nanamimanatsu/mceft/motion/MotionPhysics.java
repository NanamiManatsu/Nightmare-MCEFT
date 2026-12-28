package io.github.nanamimanatsu.mceft.motion;

import io.github.nanamimanatsu.mceft.MotionGround;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/** Committed motion belongs to the body, independently of which entity currently represents it. */
final class MotionPhysics {
    final Traversal traversal = new Traversal();
    private Vec3 momentum = Vec3.ZERO;
    private DepotObstacle route;

    Traversal.Step advance(Entity actor, MotionInput keys, MotionBody body, Carry carry, Vec3 previous,
                           float heading, Predicate<AABB> occupied) {
        var before = traversal.state().phase();
        var obstacle = route == null ? new DepotObstacle(actor, heading) : route;
        // A crossing keeps its original geometry, but never a reference to an old player or world.
        obstacle.bind(actor, occupied);
        try {
            var action = traversal.advance(keys, body, carry, Traversal.Health.NORMAL, MotionGround.grounded(actor),
                    previous.horizontalDistance() * 20, obstacle);
            route = action.crossing() ? obstacle : null;
            if (before != action.phase() && action.phase() == Traversal.Phase.JUMP)
                momentum = new Vec3(previous.x, 0, previous.z);
            return action;
        } finally {
            obstacle.bind(null, null);
        }
    }

    Vec3 move(Entity actor, Traversal.Step action, Vec3 local, UnaryOperator<Vec3> adjust, MotionDriver.GroundStep terrain) {
        var start = actor.position();
        var bounds = actor.getBoundingBox();
        var impulse = actor.getDeltaMovement();
        boolean jumping = action.phase() == Traversal.Phase.JUMP;
        var step = local.add(impulse.x, Gravity.displacement(impulse.y), impulse.z);
        if (jumping) step = momentum.add(impulse.x, action.up(), impulse.z);
        if (action.crossing()) step = route.heading.scale(action.forward()).add(0, action.up(), 0);
        step = adjust.apply(step);
        var requested = step;
        if (action.crossing() && action.up() < 0) step = step.add(0, -1e-7, 0);
        if (terrain == null || impulse.lengthSqr() > 1e-10 || !terrain.move(actor, local))
            actor.move(MoverType.SELF, step);
        if (jumping && actor.horizontalCollision) momentum = Vec3.ZERO;
        actor.setDeltaMovement(actor.horizontalCollision ? 0 : impulse.x * .7,
                actor.verticalCollision || jumping || action.crossing() ? 0 : Gravity.next(impulse.y),
                actor.horizontalCollision ? 0 : impulse.z * .7);
        var delta = actor.position().subtract(start);
        // Moving a stand-in can restore its native height. Probe support with the actual character box.
        if (!(actor instanceof ServerPlayer)) actor.setBoundingBox(bounds.move(delta));
        boolean ceiling = step.y > 0 && actor.verticalCollision;
        boolean stillSupported = ceiling && !actor.level().noCollision(actor,
                actor.getBoundingBox().deflate(1e-6).move(0, -1e-4, 0));
        traversal.contact(MotionGround.grounded(actor) || stillSupported, ceiling,
                action.crossing() && delta.distanceToSqr(requested) > 1e-8, Traversal.Health.NORMAL);
        if (action.crossing() && traversal.state().phase() != action.phase()) route = null;
        return delta;
    }
}
