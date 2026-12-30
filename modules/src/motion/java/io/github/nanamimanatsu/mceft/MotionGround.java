package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.step.Surface;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Server-side bridge to the same support test used by the contact detector. */
public final class MotionGround {
    private MotionGround() {}

    public static Surface obstacle(Entity actor, BlockPos pos) {
        return StepSurface.obstacle(actor, pos);
    }

    public static boolean grounded(Entity actor) {
        if (actor instanceof ServerPlayer player) return StepSurface.grounded(player);
        if (!actor.onGround() || !(actor.level() instanceof ServerLevel level)) return false;
        var support = actor.getOnPos();
        var chunk = level.getChunkSource().getChunkNow(support.getX() >> 4, support.getZ() >> 4);
        return chunk != null && StepSurface.touches(actor.getBoundingBox(), support,
                chunk.getBlockState(support).getCollisionShape(chunk, support, CollisionContext.of(actor)));
    }
}
