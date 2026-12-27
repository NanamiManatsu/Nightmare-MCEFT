package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.motion.MotionDriver;
import io.github.nanamimanatsu.mceft.motion.ControlRouter;
import io.github.nanamimanatsu.mceft.motion.MotionInput;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;

/** One monotonic clock within this integrated process. Never record chat, screen text or coordinates. */
final class DepotTrace {
    private final ArrayDeque<String> rows = new ArrayDeque<>();
    private final long start = System.nanoTime();
    private final String name;
    private int omitted;
    private String lastControl;
    private String discardTarget;

    void probe(long ms, String target) {
        discardTarget = target;
        record(ms, "discard-probe", target == null ? "none" : target);
    }

    boolean targeted(String expected) { return expected.equals(discardTarget); }
    boolean observed(String action) { return action.equals(lastControl); }

    DepotTrace(String name) { this.name = name; }

    long now() { return (System.nanoTime() - start) / 1_000_000; }

    synchronized void record(long ms, String type, String detail) {
        if (rows.size() == 16384) {
            rows.removeFirst();
            omitted++;
        }
        rows.addLast(ms + "\t" + type + "\t" + detail);
    }

    void signal(ControlRouter.Signal s) {
        lastControl = s.name();
        record(s.time(), "input", s.id() + " " + s.name() + " " + s.phase() + " held_ms=" + s.elapsed());
    }

    void server(MotionDriver.Frame frame) {
        MotionInput input = frame.input();
        var body = frame.body();
        record(now(), "tick", frame.tick() + " " + input.actions() + " blocked=" + input.blocked()
                + " fine=" + input.fineLean() + " lean=" + body.lean() + " targetLean=" + body.targetLean()
                + " aim=" + frame.baseYaw() + " prone=" + body.prone() + " denied=" + body.denied()
                + " turnBlocked=" + frame.turnBlocked() + " bodyYaw=" + frame.bodyYaw() + " pose=" + body.height() + " targetPose=" + body.targetHeight());
        var side = frame.lateral();
        if (side.steps() + side.rolls() + side.slides() != 0 || !input.actions().isEmpty())
            record(now(), "side", frame.tick() + " " + side + " feet=" + frame.feet()
                    + " ground=" + frame.ground() + " stamina=" + body.stamina());
        var air = frame.traversal();
        if (air.id() != 0 || !input.space().isEmpty() || air.phase() != io.github.nanamimanatsu.mceft.motion.Traversal.Phase.FREE)
            record(now(), "traversal", frame.tick() + " " + air + " " + input.space()
                    + " feet=" + frame.feet() + " floor=" + frame.ground() + " stamina=" + body.stamina());
    }

    synchronized void save() {
        try {
            Files.writeString(Depot.WORK.resolve(name + "-input.tsv"),
                    "ms\tevent\tvalue\n0\tomitted\t" + omitted + "\n" + String.join("\n", rows) + "\n",
                    StandardOpenOption.CREATE_NEW);
        } catch (IOException e) {
            Depot.LOG.warn("Cannot save input trace", e);
            if (Depot.CHECK) throw new IllegalStateException("Missing input trace", e);
        }
    }
}
