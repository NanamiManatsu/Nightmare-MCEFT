package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.environment.MapLibrary;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.WallSide;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;

import static io.github.nanamimanatsu.depot.DepotRoute.Y;
import static net.minecraft.world.level.block.Blocks.*;

/** A fresh superflat save only. Coordinates are inclusive here, half-open in the map file. */
final class DepotGround {
    private final ServerLevel level;

    DepotGround(ServerLevel level) { this.level = level; }

    DepotSlope prepare(String name, DepotRoute route) throws IOException {
        boolean hall = route.hall();
        var root = level.getServer().getWorldPath(LevelResource.ROOT);
        var maps = new MapLibrary(root.resolve("mceft/maps"));
        maps.save(name, DepotRoute.layout(), null);
        if (!maps.load(name).equals(DepotRoute.layout())) throw new IOException("Depot map round trip failed");
        for (int x = -4; x <= 18; x++) {
            for (int z = -4; z <= 4; z++) {
                for (int h = 0; h <= 4; h++) put(x, h, z, AIR);
                boolean gate = (x >= 12 && x <= 14 || x >= -1 && x <= 1) && Math.abs(z) <= 1;
                boolean wood = (hall || route == DepotRoute.WEST) && x >= 3 && x <= 10;
                put(x, -1, z, wood ? OAK_PLANKS : gate ? GREEN_CONCRETE : STONE);
                if (Math.abs(z) == 4 || x == -4 || x == 18) {
                    var wall = STONE_BRICK_WALL.defaultBlockState();
                    if (Math.abs(z) == 4) wall = wall.setValue(WallBlock.EAST_WALL, WallSide.LOW)
                            .setValue(WallBlock.WEST_WALL, WallSide.LOW);
                    if (x == -4 || x == 18) wall = wall.setValue(WallBlock.NORTH_WALL, WallSide.LOW)
                            .setValue(WallBlock.SOUTH_WALL, WallSide.LOW);
                    put(x, 0, z, wall);
                }
                if (Math.abs(z) == 1 && (x == 12 || x == 14 || x == -1 || x == 1)) put(x, -1, z, SEA_LANTERN);
            }
        }
        for (int x : new int[]{-2, 15}) {
            for (int z : new int[]{-2, 2}) {
                put(x, 0, z, POLISHED_DEEPSLATE);
                put(x, 1, z, LIME_CONCRETE);
                put(x, 2, z, SEA_LANTERN);
            }
        }
        if (Depot.POSE_RATE > 0) {
            put(0, 0, -1, STONE_BRICKS);
            put(0, 1, -1, STONE_BRICKS);
        }
        if (route == DepotRoute.SIDE) {
            for (int x = 4; x <= 8; x++) {
                put(x, 0, -1, STONE_BRICKS);
                if (x >= 7) put(x, 1, 0, SMOOTH_STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP));
            }
        }
        if (route == DepotRoute.AIR) {
            for (int z = -1; z <= 1; z++) {
                put(5, 0, z, IRON_BARS);
                put(8, 0, z, POLISHED_DEEPSLATE);
                put(9, 0, z, POLISHED_DEEPSLATE);
            }
        }
        if (route == DepotRoute.CRAWL) {
            for (int x = 4; x < 9; x++) {
                put(x, 1, 0, x < 7 ? SMOOTH_STONE.defaultBlockState()
                        : SMOOTH_STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP));
                put(x, 0, -1, STONE_BRICKS);
                put(x, 0, 1, STONE_BRICKS);
            }
        }
        if (route.slope()) return hill(route);
        if (!hall) return null;

        for (int x = 3; x <= 10; x++) {
            for (int z = -2; z <= 2; z++) {
                put(x, 3, z, x % 3 == 1 && z == 0 ? SEA_LANTERN : SMOOTH_STONE);
                for (int h = 0; h < 3; h++) {
                    if (Math.abs(z) == 2 || (x == 3 || x == 10) && z == 1) {
                        boolean window = z == -2 && (x == 7 || x == 8) && h >= 1;
                        put(x, h, z, window ? GLASS : h == 0 ? POLISHED_DEEPSLATE : STONE_BRICKS);
                    }
                }
                if (z > -2 && z < 2) {
                    if (x == 6 || x == 7) {
                        put(x, 1, z, SMOOTH_STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP));
                        put(x, 2, z, YELLOW_CONCRETE);
                    }
                    if (x == 10 && z <= 0) put(x, 0, z, OAK_SLAB);
                }
            }
        }
        for (int z = -1; z <= 0; z++) {
            var door = OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.EAST)
                    .setValue(DoorBlock.HINGE, z == 0 ? DoorHingeSide.RIGHT : DoorHingeSide.LEFT)
                    .setValue(DoorBlock.OPEN, true);
            put(3, 0, z, door);
            put(3, 1, z, door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
            put(3, 2, z, DARK_OAK_PLANKS);
        }
        return null;
    }

    private DepotSlope hill(DepotRoute route) {
        var slope = new DepotSlope();
        for (int z = -1; z <= 1; z++) {
            if (route == DepotRoute.STAIRS) {
                for (int x = 2; x <= 6; x++) {
                    int halves = 3 - Math.abs(x - 4);
                    if (halves >= 2) put(x, 0, z, DIRT);
                    if (halves % 2 == 1) put(x, halves / 2, z, SMOOTH_STONE_SLAB);
                }
                for (int x = 7; x <= 12; x++) slope.mark(level, x, Y, z);
                // This obstacle is on a marked, level stretch, not part of its walkable surface.
                put(9, 0, z, DIRT);
                put(10, 0, z, DIRT);
            } else {
                for (int x = 0; x <= 14; x++) {
                    int height = Math.max(0, Math.min(x, 13 - x) / 2);
                    for (int h = 0; h < height; h++) put(x, h, z, DIRT);
                    if (route == DepotRoute.GRADE) slope.mark(level, x, Y + height, z);
                }
            }
        }
        return route == DepotRoute.RAW ? null : slope;
    }

    void checkSlope(ServerPlayer player, DepotSlope slope) {
        var box = new AABB(1.35, Y, .2, 1.95, Y + 1.8, .8);
        var step = new Vec3(.1, 0, 0);
        if (slope.change(player, box, step) != 1
                || slope.change(player, box.move(.1, 1, 0), step.scale(-1)) != -1
                || slope.change(player, box.move(0, 0, .5), step.add(0, 0, .1)) != 1
                || slope.change(player, box.move(0, 0, 1.3), step) != 0
                || slope.change(player, box.move(0, .5, 0), step) != 0)
            throw new IllegalStateException("Slope boundary, height or direction");
        try {
            put(1, 2, 0, STONE);
            if (slope.change(player, box, step) != 0) throw new IllegalStateException("Low ceiling");
            put(1, 2, 0, AIR);
            for (var block : new Block[]{STONE, AIR}) {
                put(2, 0, 0, block);
                if (slope.change(player, box, step) != 0) throw new IllegalStateException("Changed support " + block);
            }
        } finally {
            put(1, 2, 0, AIR);
            put(2, 0, 0, DIRT);
        }
        Depot.LOG.info("Depot verified reverse, diagonal, edge, height, ceiling, replaced and missing support");
    }

    private void put(int x, int y, int z, Block block) {
        put(x, y, z, block.defaultBlockState());
    }

    private void put(int x, int y, int z, BlockState state) {
        level.setBlock(new BlockPos(x, Y + y, z), state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }
}
