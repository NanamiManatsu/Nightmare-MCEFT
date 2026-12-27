package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.motion.Carry;
import io.github.nanamimanatsu.mceft.motion.Traversal;
import io.github.nanamimanatsu.mceft.motion.Lateral;
import io.github.nanamimanatsu.mceft.motion.Loadout;
import io.github.nanamimanatsu.mceft.motion.MotionBody;
import io.github.nanamimanatsu.mceft.motion.MotionInput;
import io.github.nanamimanatsu.mceft.motion.MotionMailbox;
import net.minecraft.world.phys.Vec3;

import java.util.UUID;

/** New object for every visit. Only immutable data crosses the integrated client/server boundary. */
final class DepotSession {
    record Frame(int tick, Vec3 feet, boolean ground, double distance, double horizontalSpeed,
                 double eye, double collider,
                 boolean inWall, float baseYaw, float bodyYaw, boolean turnBlocked, Carry carry, MotionInput input, MotionBody.State body, Traversal.State traversal,
                 Lateral.State lateral) {}

    final UUID owner;
    final DepotRoute route;
    final String name;
    final Loadout expected;
    final MotionMailbox input;
    final DepotTrace trace;
    volatile boolean ready, active, cancelled, released;
    volatile Frame frame;
    volatile String error;

    DepotSession(UUID owner, DepotRoute route, int attempt, Loadout expected) {
        this.owner = owner;
        this.route = route;
        this.expected = expected;
        this.name = "depot_" + attempt;
        this.trace = new DepotTrace(name);
        this.input = new MotionMailbox(route == DepotRoute.WEST ? 90 : -90);
    }
}
