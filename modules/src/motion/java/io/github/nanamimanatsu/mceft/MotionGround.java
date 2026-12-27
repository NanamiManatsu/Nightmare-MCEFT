package io.github.nanamimanatsu.mceft;

import net.minecraft.server.level.ServerPlayer;

/** Server-side bridge to the same support test used by the contact detector. */
public final class MotionGround {
    private MotionGround() {}

    public static boolean grounded(ServerPlayer player) {
        return StepSurface.grounded(player);
    }
}
