package io.github.nanamimanatsu.fieldprobe;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;

import java.util.List;

/** The trial owns this namespace, including removed dimensions. The primary project has no such hook. */
public final class WaitingArea {
    private WaitingArea() {}

    static final BlockPos FEET = new BlockPos(0, 80, 0);

    static void build(ServerLevel lobby) {
        if (lobby.dimension() != Level.OVERWORLD) throw new IllegalArgumentException("Wrong lobby");
        for (var p : BlockPos.betweenClosed(FEET.offset(-1, -1, -1), FEET.offset(1, -1, 1))) {
            lobby.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState());
        }
        if (!lobby.isEmptyBlock(FEET) || !lobby.isEmptyBlock(FEET.above())) {
            throw new IllegalStateException("Trial waiting point is obstructed");
        }
    }

    private static ListTag vector(double x, double y, double z) {
        var values = new ListTag();
        values.add(DoubleTag.valueOf(x));
        values.add(DoubleTag.valueOf(y));
        values.add(DoubleTag.valueOf(z));
        return values;
    }

    static ListTag position() {
        return vector(FEET.getX() + 0.5, FEET.getY(), FEET.getZ() + 0.5);
    }

    static void place(CompoundTag tag) {
        tag.put("Pos", position());
        tag.put("Motion", vector(0, 0, 0));
        tag.putFloat("FallDistance", 0);
        tag.putBoolean("FallFlying", false);
        tag.putBoolean("OnGround", true);
    }

    public static CompoundTag redirect(CompoundTag tag) {
        if (tag.getString("SpawnDimension").startsWith("mceft_fields:")) {
            List.of("SpawnDimension", "SpawnX", "SpawnY", "SpawnZ", "SpawnAngle", "SpawnForced").forEach(tag::remove);
        }
        if (tag.getString("Dimension").startsWith("mceft_fields:")) {
            tag.putString("Dimension", Level.OVERWORLD.location().toString());
            place(tag);
            List.of("RootVehicle", "enteredNetherPosition", "SleepingX", "SleepingY", "SleepingZ").forEach(tag::remove);
        }
        return tag;
    }
}
