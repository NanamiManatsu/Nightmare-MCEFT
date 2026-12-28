package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.motion.MotionDriver;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import java.util.HashMap;
import java.util.Map;

/** Authored support faces, never a blanket material or step-height exemption. Trial world only. */
final class DepotSlope implements MotionDriver.GroundStep {
    private static final double EPS = 1e-6;
    private record Face(BlockPos pos, BlockState state) {}
    private final Map<Long, Face> faces = new HashMap<>();

    void mark(ServerLevel level, int x, int top, int z) {
        var pos = new BlockPos(x, top - 1, z);
        var face = new Face(pos, level.getBlockState(pos));
        if (faces.putIfAbsent(BlockPos.asLong(x, 0, z), face) != null)
            throw new IllegalStateException("Ambiguous surface at " + pos);
    }

    private int support(ServerLevel level, AABB box) {
        int y = Integer.MIN_VALUE;
        for (int x = (int) Math.floor(box.minX + EPS); x <= Math.floor(box.maxX - EPS); x++) {
            for (int z = (int) Math.floor(box.minZ + EPS); z <= Math.floor(box.maxZ - EPS); z++) {
                var face = faces.get(BlockPos.asLong(x, 0, z));
                if (face == null || !level.hasChunkAt(face.pos) || level.getBlockState(face.pos) != face.state
                        || !face.state.isCollisionShapeFullBlock(level, face.pos)) return Integer.MIN_VALUE;
                y = Math.max(y, face.pos.getY() + 1);
            }
        }
        return y;
    }

    int change(Entity actor, AABB from, Vec3 along) {
        if (!(actor.level() instanceof ServerLevel level) || along.horizontalDistanceSqr() > .25) return 0;
        var to = from.move(along);
        int start = support(level, from), end = support(level, to);
        if (end == Integer.MIN_VALUE || Math.abs(start - from.minY) > EPS || Math.abs(end - start) != 1) return 0;
        // Check the entire L-shaped sweep, including headroom. A wall placed on a marked floor still blocks.
        int dy = end - start;
        var vertical = (dy > 0 ? from : to).expandTowards(0, dy, 0);
        var horizontal = from.move(0, Math.max(0, dy), 0).expandTowards(along);
        return level.noCollision(actor, vertical.deflate(EPS)) && level.noCollision(actor, horizontal.deflate(EPS))
                ? dy : 0;
    }

    @Override public boolean move(Entity actor, Vec3 along) {
        int dy = change(actor, actor.getBoundingBox(), along);
        if (dy == 0) return false;
        if (dy > 0) actor.move(MoverType.SELF, new Vec3(0, 1, 0));
        actor.move(MoverType.SELF, along);
        // Resolve support via Minecraft, not a teleport or a synthetic grounded flag.
        actor.move(MoverType.SELF, new Vec3(0, Math.min(0, dy) - .01, 0));
        return true;
    }
}
