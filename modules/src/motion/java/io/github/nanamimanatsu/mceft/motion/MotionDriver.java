package io.github.nanamimanatsu.mceft.motion;

import io.github.nanamimanatsu.mceft.MotionGround;
import io.github.nanamimanatsu.mceft.audio.step.StepCadence;
import io.github.nanamimanatsu.mceft.audio.step.StepCadence.Posture;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.EntityEvent;

import java.util.function.Predicate;

/** One authoritative body. The solo client and the field server supply only an input sample and the current load. */
public final class MotionDriver {
    /** Optional server-side test terrain. Return true only if the horizontal step was consumed. */
    @FunctionalInterface
    public interface GroundStep {
        boolean move(Entity actor, Vec3 horizontal);
    }

    public record Frame(int tick, Vec3 feet, boolean ground, double distance, double horizontalSpeed,
                 double eye, double collider,
                 boolean inWall, float baseYaw, float bodyYaw, boolean turnBlocked, Carry carry, MotionInput input, MotionBody.State body, Traversal.State traversal,
                 Lateral.State lateral, StepCadence.Crossing crossing) {
        /** Both the integrated trial and the dedicated host sample the committed body, never the camera. */
        public StepCadence.Sample contact() {
            Posture posture;
            if (lateral.phase() != Lateral.Phase.FREE) posture = Posture.EXCLUDED;
            else if (body.prone()) posture = Posture.PRONE;
            else posture = body.height() < .11 ? Posture.CROUCHED : Posture.UPRIGHT;
            var drive = input.forward() == 0 && input.right() == 0
                    ? StepCadence.Drive.RELEASED : StepCadence.Drive.HELD;
            return new StepCadence.Sample(feet.x, feet.y, feet.z, bodyYaw, ground, body.sprint(), posture,
                    drive, baseYaw, traversal.phase() == Traversal.Phase.JUMP,
                    Math.clamp(horizontalSpeed / MotionBody.PACE_SCALE, 0, body.sprint() ? 1 : body.walkSpeed()),
                    body.height(), crossing);
        }
    }

    private final ServerPlayer player;
    private final MotionBody body;
    private final Avatar avatar;
    private double distance;
    private final Lateral lateral = new Lateral();
    private Vec3 toSide = Vec3.ZERO, toFront = Vec3.ZERO;
    private final MotionPhysics physics;
    private Carry load;
    private Vec3 previous = Vec3.ZERO;
    private float bodyYaw;
    private int tick;
    private boolean detached;

    public MotionDriver(ServerPlayer player, Carry initial, double stamina) {
        this(player, new MotionBody(initial, stamina), player.getYRot(), new MotionPhysics(), initial);
    }

    private MotionDriver(ServerPlayer player, MotionBody body, float bodyYaw, MotionPhysics physics, Carry load) {
        this.player = player;
        this.body = body;
        this.bodyYaw = bodyYaw;
        this.physics = physics;
        this.load = load;
        avatar = new Avatar(player);
    }

    /** The simulation keeps the body, never the disconnected player, old inventory or input stream. */
    public static final class Rest {
        private MotionBody body;
        private MotionPhysics physics;
        private final Carry load;
        private final float yaw, pitch, heading;
        private Vec3 impulse;
        private int tick;

        private Rest(MotionDriver driver) {
            body = driver.body;
            load = driver.load;
            physics = driver.physics;
            physics.traversal.resetInput();
            body.rest(load, 0);
            yaw = driver.player.getYRot();
            pitch = driver.player.getXRot();
            heading = driver.bodyYaw;
            impulse = driver.player.getDeltaMovement();
            tick = driver.tick;
        }

        public void project(Entity proxy) {
            if (body == null) throw new IllegalStateException("Body already taken");
            proxy.setBoundingBox(Avatar.dimensions(body).makeBoundingBox(proxy.position()));
            proxy.setYRot(yaw);
            proxy.setXRot(pitch);
            proxy.setDeltaMovement(Vec3.ZERO);
        }

        /** The stand-in has no AI or native gravity. Advance exactly once per live field tick. */
        public Vec3 advance(Entity proxy, Predicate<AABB> occupied) {
            project(proxy);
            proxy.setDeltaMovement(impulse);
            var action = physics.advance(proxy, MotionInput.STOP, body, load, Vec3.ZERO, heading, occupied);
            body.advance(load, MotionInput.STOP, ignored -> false);
            var delta = physics.move(proxy, action, Vec3.ZERO, v -> v, null);
            impulse = proxy.getDeltaMovement();
            proxy.setDeltaMovement(Vec3.ZERO);
            body.finish(load, delta.horizontalDistance(), 0, action.crossing() || action.phase() == Traversal.Phase.JUMP);
            tick++;
            return proxy.position();
        }

        public MotionDriver resume(ServerPlayer player) {
            if (body == null) throw new IllegalStateException("Body already taken");
            player.setYRot(yaw);
            player.setXRot(pitch);
            player.setDeltaMovement(impulse);
            var driver = new MotionDriver(player, body, heading, physics, load);
            driver.tick = tick;
            body = null;
            physics = null;
            return driver;
        }
    }

    public Rest suspend() {
        if (detached) throw new IllegalStateException("Duplicate suspension");
        detached = true;
        var suspended = new Rest(this);
        release();
        return suspended;
    }

    public void resize(EntityEvent.Size event) { avatar.resize(event); }

    /** Size listeners are active only after the new player has become the sole controller. */
    public void restorePose() {
        player.yBodyRot = bodyYaw;
        avatar.apply(body.height(), false, body.prone());
    }

    public void resetInput() {
        if (detached) throw new IllegalStateException("Inactive controller");
        physics.traversal.resetInput();
    }

    public boolean needsClearance() { return body.prone() && !avatar.fits(1); }

    public void release() { avatar.release(); }

    public Frame advance(MotionMailbox.Sample sample, Carry carry) {
        return advance(sample, carry, ignored -> false);
    }

    public Frame advance(MotionMailbox.Sample sample, Carry carry, Predicate<AABB> occupied) {
        return advance(sample, carry, occupied, null);
    }

    public Frame advance(MotionMailbox.Sample sample, Carry carry, Predicate<AABB> occupied, GroundStep terrain) {
        if (detached) throw new IllegalStateException("Inactive controller");
        load = carry;
        float aim = body.prone() ? avatar.turn(player.getYRot(), sample.yaw()) : sample.yaw();
        boolean turnBlocked = Math.abs(HeadLook.shortest(aim - sample.yaw())) > .001;
        var before = physics.traversal.state();
        boolean floor = MotionGround.grounded(player);
        if (!lateral.active()) {
            toSide = Avatar.shift(body.prone() ? aim : bodyYaw, 1).normalize();
            toFront = new Vec3(previous.x, 0, previous.z).normalize();
        }
        var side = lateral.advance(sample.keys(), body, floor, previous.horizontalDistance(),
                before.phase() != Traversal.Phase.FREE, (step, prone) -> avatar.lateral(toSide, step, prone, aim));
        var action = physics.advance(player, side.owns() ? MotionInput.STOP : sample.keys(), body, carry,
                previous, bodyYaw, occupied);
        var access = action.controls().actions().contains(MotionInput.Action.PRONE)
                ? avatar.entry(aim, MotionGround.grounded(player)) : Prone.Access.OPEN;
        var move = body.advance(carry, side.owns() ? MotionInput.IDLE : action.controls(), avatar::fits, access);
        bodyYaw = move.prone() ? aim : (float) HeadLook.follow(bodyYaw, aim,
                Math.hypot(move.right(), move.forward()) > 1e-5, .05);
        player.yBodyRot = bodyYaw;
        player.setYRot(aim);
        player.setXRot(sample.pitch());
        avatar.apply(move.height(), move.sprint(), move.prone());

        var local = side.owns() ? toSide.scale(side.side()).add(toFront.scale(side.forward()))
                : new Vec3(-move.right(), 0, move.forward()).yRot((float) -Math.toRadians(bodyYaw)).scale(action.speedFactor());
        boolean walking = floor && !move.prone() && !side.owns() && !sample.keys().blocked()
                && action.phase() == Traversal.Phase.FREE && local.horizontalDistanceSqr() > 0;
        var delta = physics.move(player, action, local, v -> move.prone() ? avatar.crawl(v, aim) : v,
                walking ? terrain : null);
        previous = delta;
        lateral.contact(side, side.side() == 0 ? 0 : delta.dot(toSide),
                player.horizontalCollision, MotionGround.grounded(player));
        player.setKnownMovement(delta);
        player.connection.resetPosition();
        player.serverLevel().getChunkSource().move(player);
        double travelled = delta.horizontalDistance();
        distance += travelled;
        double lean = avatar.lean(move.lean(), player.getYRot());
        var state = body.finish(carry, travelled, lean, action.crossing() || action.phase() == Traversal.Phase.JUMP);
        var cue = physics.traversal.crossingCue();
        var contact = cue == null ? null : new StepCadence.Crossing(cue, physics.obstacleSurface);
        return new Frame(++tick, player.position(), MotionGround.grounded(player), distance, travelled * 20,
                player.getEyeHeight(), player.getBoundingBox().getYsize(),
                !player.level().noCollision(player, player.getBoundingBox().deflate(1e-6)), aim, bodyYaw, turnBlocked, carry, sample.keys(), state, physics.traversal.state(), lateral.state(), contact);
    }
}
