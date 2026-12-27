package io.github.nanamimanatsu.mceft.motion;

import io.github.nanamimanatsu.mceft.MotionGround;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.EntityEvent;

/** One authoritative body. The solo client and the field server supply only an input sample and the current load. */
public final class MotionDriver {
    public record Frame(int tick, Vec3 feet, boolean ground, double distance, double horizontalSpeed,
                 double eye, double collider,
                 boolean inWall, float baseYaw, float bodyYaw, boolean turnBlocked, Carry carry, MotionInput input, MotionBody.State body, Traversal.State traversal,
                 Lateral.State lateral) {}

    private final ServerPlayer player;
    private final MotionBody body;
    private final Avatar avatar;
    private double distance;
    private final Lateral lateral = new Lateral();
    private Vec3 toSide = Vec3.ZERO, toFront = Vec3.ZERO;
    private final Traversal traversal = new Traversal();
    private Vec3 crossingHeading = Vec3.ZERO, momentum = Vec3.ZERO, previous = Vec3.ZERO;
    private float bodyYaw;
    private int tick;

    public MotionDriver(ServerPlayer player, Carry initial, double stamina) {
        this(player, new MotionBody(initial, stamina), player.getYRot());
    }

    private MotionDriver(ServerPlayer player, MotionBody body, float bodyYaw) {
        this.player = player;
        this.body = body;
        this.bodyYaw = bodyYaw;
        avatar = new Avatar(player);
    }

    /** Only the body survives a disconnect. No reference back to a player, input queue or old level. */
    public static final class Rest {
        private MotionBody body;
        private final float yaw, pitch, heading;

        private Rest(MotionDriver driver) {
            body = driver.body;
            yaw = driver.player.getYRot();
            pitch = driver.player.getXRot();
            heading = driver.bodyYaw;
        }

        public MotionDriver resume(ServerPlayer player, Carry carry, int idleTicks) {
            if (body == null) throw new IllegalStateException("Body already taken");
            body.rest(carry, idleTicks);
            player.setYRot(yaw);
            player.setXRot(pitch);
            var driver = new MotionDriver(player, body, heading);
            body = null;
            return driver;
        }
    }

    public Rest suspend() {
        var suspended = new Rest(this);
        release();
        return suspended;
    }

    public void resize(EntityEvent.Size event) { avatar.resize(event); }

    public void resetInput() { traversal.resetInput(); }

    public boolean needsClearance() { return body.prone() && !avatar.fits(1); }

    public void release() { avatar.release(); }

    public Frame advance(MotionMailbox.Sample sample, Carry carry) {
        float aim = body.prone() ? avatar.turn(player.getYRot(), sample.yaw()) : sample.yaw();
        boolean turnBlocked = Math.abs(HeadLook.shortest(aim - sample.yaw())) > .001;
        var health = Traversal.Health.NORMAL;
        var obstacle = new DepotObstacle(player, bodyYaw);
        var before = traversal.state();
        boolean floor = MotionGround.grounded(player);
        if (!lateral.active()) {
            toSide = Avatar.shift(body.prone() ? aim : bodyYaw, 1).normalize();
            toFront = new Vec3(previous.x, 0, previous.z).normalize();
        }
        var side = lateral.advance(sample.keys(), body, floor, previous.horizontalDistance(),
                before.phase() != Traversal.Phase.FREE, (step, prone) -> avatar.lateral(toSide, step, prone, aim));
        var action = traversal.advance(side.owns() ? MotionInput.STOP : sample.keys(), body, carry, health, floor,
                previous.horizontalDistance() * 20, obstacle);
        if (before.phase() != action.phase()) {
            if (action.crossing()) crossingHeading = obstacle.heading;
            if (action.phase() == Traversal.Phase.JUMP) momentum = new Vec3(previous.x, 0, previous.z);
        }
        var access = action.controls().actions().contains(MotionInput.Action.PRONE)
                ? avatar.entry(aim, MotionGround.grounded(player)) : Prone.Access.OPEN;
        var move = body.advance(carry, side.owns() ? MotionInput.IDLE : action.controls(), avatar::fits, access);
        bodyYaw = move.prone() ? aim : (float) HeadLook.follow(bodyYaw, aim,
                Math.hypot(move.right(), move.forward()) > 1e-5, .05);
        player.yBodyRot = bodyYaw;
        player.setYRot(aim);
        player.setXRot(sample.pitch());
        avatar.apply(move.height(), move.sprint(), move.prone());

        var start = player.position();
        var impulse = player.getDeltaMovement();
        var local = new Vec3(-move.right(), 0, move.forward()).yRot((float) -Math.toRadians(bodyYaw));
        // Keep external velocity and gravity independent of the gate on voluntary movement.
        boolean jumping = action.phase() == Traversal.Phase.JUMP;
        var step = local.scale(action.speedFactor()).add(impulse.x, impulse.y - .08, impulse.z);
        if (side.owns()) step = toSide.scale(side.side()).add(toFront.scale(side.forward()))
                .add(impulse.x, impulse.y - .08, impulse.z);
        if (jumping) step = momentum.add(impulse.x, action.up(), impulse.z);
        if (action.crossing()) {
            // A small downward probe on descending segments lets vanilla register exact support.
            step = crossingHeading.scale(action.forward()).add(0, action.up(), 0);
        }
        if (move.prone()) step = avatar.crawl(step, aim);
        var requested = step;
        if (action.crossing() && action.up() < 0) step = step.add(0, -1e-7, 0);
        player.move(MoverType.SELF, step);
        if (jumping && player.horizontalCollision) momentum = Vec3.ZERO;
        player.setDeltaMovement(player.horizontalCollision ? 0 : impulse.x * .7,
                player.verticalCollision || jumping || action.crossing() ? 0 : step.y * .98, player.horizontalCollision ? 0 : impulse.z * .7);
        var delta = player.position().subtract(start);
        previous = delta;
        lateral.contact(side, side.side() == 0 ? 0 : delta.dot(toSide),
                player.horizontalCollision, MotionGround.grounded(player));
        boolean ceiling = step.y > 0 && player.verticalCollision;
        boolean stillSupported = ceiling && !player.level().noCollision(player,
                player.getBoundingBox().deflate(1e-6).move(0, -1e-4, 0));
        traversal.contact(MotionGround.grounded(player) || stillSupported, ceiling,
                action.crossing() && delta.distanceToSqr(requested) > 1e-8, health);
        player.setKnownMovement(delta);
        player.connection.resetPosition();
        player.serverLevel().getChunkSource().move(player);
        double travelled = delta.horizontalDistance();
        distance += travelled;
        double lean = avatar.lean(move.lean(), player.getYRot());
        var state = body.finish(carry, travelled, lean, action.crossing() || jumping);
        return new Frame(++tick, player.position(), MotionGround.grounded(player), distance, travelled * 20,
                player.getEyeHeight(), player.getBoundingBox().getYsize(),
                !player.level().noCollision(player, player.getBoundingBox().deflate(1e-6)), aim, bodyYaw, turnBlocked, carry, sample.keys(), state, traversal.state(), lateral.state());
    }
}
