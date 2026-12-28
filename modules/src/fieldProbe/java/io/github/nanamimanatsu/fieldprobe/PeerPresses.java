package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.motion.MotionInput;
import io.github.nanamimanatsu.mceft.motion.MotionInput.Space;
import io.github.nanamimanatsu.mceft.motion.MotionMailbox;
import io.github.nanamimanatsu.mceft.motion.Traversal;

import java.util.ArrayList;
import java.util.List;

import static io.github.nanamimanatsu.mceft.motion.MotionInput.Phase.*;

/** One connection's Space history. Only the field simulation clock can extend a remote hold. */
final class PeerPresses {
    static final int LONG = Traversal.JUMP_RELEASE_MS + 1;
    private long seen, down, start;

    // The client can veto a jump with a long hold, never shorten one observed by the server.
    static MotionInput onWire(MotionInput keys) {
        if (keys.space().isEmpty()) return keys;
        return replace(keys, keys.space().stream().map(e -> new Space(e.id(), e.phase(),
                e.phase() == UP ? Math.min(LONG, e.millis()) : 0)).toList());
    }

    private static MotionInput replace(MotionInput keys, List<Space> edges) {
        return new MotionInput(keys.forward(), keys.right(), keys.fineLean(), keys.blocked(), keys.actions(), edges);
    }

    MotionMailbox.Sample sample(MotionMailbox.Sample raw, long timeMs) {
        var keys = raw.keys();
        if (keys.blocked()) down = 0;
        if (keys.space().isEmpty()) return raw;
        var result = new ArrayList<Space>();
        for (var edge : keys.space()) {
            long id = edge.id();
            switch (edge.phase()) {
                case DOWN -> {
                    if (id > seen && down == 0) {
                        down = id;
                        start = timeMs;
                        result.add(edge);
                    }
                }
                case CANCEL -> {
                    // A local queue overflow cancels the outstanding press, even with a later id.
                    if (down != 0 && id >= down) {
                        result.add(edge);
                        down = 0;
                    }
                }
                case UP -> {
                    if (id == down) {
                        if (timeMs < start) throw new IllegalStateException("Field time moved backwards");
                        long elapsed = Math.max(timeMs - start, edge.millis());
                        result.add(new Space(id, UP, Math.min(LONG, elapsed)));
                        down = 0;
                    }
                }
            }
            seen = Math.max(seen, id);
        }
        return new MotionMailbox.Sample(replace(keys, result), raw.yaw(), raw.pitch());
    }
}
