package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.motion.MotionInput;

import java.util.ArrayList;
import java.util.List;

import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.Intent.MAX_EDGES;

/** A burst of wheel events must not evict a release. Directions persist across packet boundaries. */
final class ManualFrames {
    private ManualFrames() {}

    static List<MotionInput> split(MotionInput keys) {
        var actions = keys.actions();
        var space = keys.space();
        if (actions.size() + space.size() <= MAX_EDGES) return List.of(keys);
        var frames = new ArrayList<MotionInput>();
        int i = 0, j = 0;
        while (i < actions.size() || j < space.size()) {
            int a = Math.min(actions.size(), i + MAX_EDGES);
            int b = Math.min(space.size(), j + MAX_EDGES - (a - i));
            frames.add(new MotionInput(keys.forward(), keys.right(), keys.fineLean(), false,
                    actions.subList(i, a), space.subList(j, b)));
            i = a;
            j = b;
        }
        return List.copyOf(frames);
    }
}
