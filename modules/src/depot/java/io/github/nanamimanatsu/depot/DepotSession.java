package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.motion.MotionDriver;
import io.github.nanamimanatsu.mceft.motion.Loadout;
import io.github.nanamimanatsu.mceft.motion.MotionMailbox;

import java.util.UUID;

/** New object for every visit. Only immutable data crosses the integrated client/server boundary. */
final class DepotSession {
    final UUID owner;
    final DepotRoute route;
    final String name;
    final Loadout expected;
    final MotionMailbox input;
    final DepotTrace trace;
    final DepotPoseCheck pose;
    volatile boolean ready, active, cancelled, released;
    volatile MotionDriver.Frame frame;
    volatile String error;
    String demonstration = "";

    DepotSession(UUID owner, DepotRoute route, int attempt, Loadout expected) {
        this.owner = owner;
        this.route = route;
        this.expected = expected;
        this.name = "depot_" + attempt;
        this.trace = new DepotTrace(name);
        this.pose = Depot.POSE_RATE == 0 ? null : new DepotPoseCheck(this);
        this.input = new MotionMailbox(route == DepotRoute.WEST ? 90 : -90);
    }
}
