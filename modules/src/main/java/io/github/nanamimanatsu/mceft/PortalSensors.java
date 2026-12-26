package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Kind;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Zone;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.common.Tags;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Server-thread observations scoped to a single route snapshot. Never changes blocks or requests chunks. */
final class PortalSensors {
    enum Cell { UNLOADED, EMPTY, OTHER, GLASS, CLOSED_DOOR, OPEN_DOOR }

    @FunctionalInterface
    interface Reader {
        Cell at(int x, int y, int z);
    }

    private final String dimension;
    private final List<Sensor> sensors = new ArrayList<>();
    private Map<String, Integer> snapshot;

    PortalSensors(MapLayout map) {
        dimension = map.dimension();
        var initial = new HashMap<String, Integer>();
        for (var zone : map.zones()) {
            if (zone.from() == null) continue;
            initial.put(zone.id(), zone.open() ? 100 : 0);
            if (zone.kind() != Kind.OPENING && zone.box().volume() <= Long.SIZE) sensors.add(new Sensor(zone));
        }
        snapshot = Map.copyOf(initial);
    }

    Map<String, Integer> sample(ServerLevel level) {
        if (level == null || sensors.isEmpty() || !dimension.equals(level.dimension().location().toString())) {
            return snapshot;
        }
        // Cache the current chunk only for this scan. getChunkNow never asks the server to load it.
        return sampleBlocks(new Reader() {
            private final BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
            private LevelChunk chunk;

            @Override public Cell at(int x, int y, int z) {
                int cx = x >> 4, cz = z >> 4;
                if (chunk == null || chunk.getPos().x != cx || chunk.getPos().z != cz) {
                    chunk = level.getChunkSource().getChunkNow(cx, cz);
                    if (chunk == null) return Cell.UNLOADED;
                }
                var state = chunk.getBlockState(pos.set(x, y, z));
                var block = state.getBlock();
                if (state.isAir() || block instanceof LiquidBlock) return Cell.EMPTY;
                if (block instanceof DoorBlock || block instanceof TrapDoorBlock || block instanceof FenceGateBlock) {
                    return state.getValue(BlockStateProperties.OPEN) ? Cell.OPEN_DOOR : Cell.CLOSED_DOOR;
                }
                if (state.is(Tags.Blocks.GLASS_BLOCKS) || state.is(Tags.Blocks.GLASS_PANES)) return Cell.GLASS;
                return Cell.OTHER;
            }
        });
    }

    Map<String, Integer> sampleBlocks(Reader blocks) {
        Map<String, Integer> changed = null;
        for (var sensor : sensors) {
            String id = sensor.zone.id();
            int previous = snapshot.get(id);
            int percent = sensor.read(blocks, previous);
            if (percent == previous) continue;
            if (changed == null) changed = new HashMap<>(snapshot);
            changed.put(id, percent);
        }
        if (changed != null) snapshot = Map.copyOf(changed);
        return snapshot;
    }

    private static final class Sensor {
        private final Zone zone;
        // One bit per block. Include a position only after observing the corresponding door or glass.
        private long observed;

        private Sensor(Zone zone) { this.zone = zone; }

        int read(Reader blocks, int previous) {
            var box = zone.box();
            long seen = observed;
            long bit = 1L;
            int open = 0;
            for (int x = box.x0(); x < box.x1(); x++) {
                for (int z = box.z0(); z < box.z1(); z++) {
                    for (int y = box.y0(); y < box.y1(); y++, bit <<= 1) {
                        Cell cell = blocks.at(x, y, z);
                        // Discard partial discoveries when a portal straddles a chunk boundary.
                        if (cell == Cell.UNLOADED) return previous;
                        if (zone.kind() == Kind.DOOR ? cell == Cell.OPEN_DOOR || cell == Cell.CLOSED_DOOR
                                : cell == Cell.GLASS) seen |= bit;
                        if ((seen & bit) != 0 && (cell == Cell.EMPTY || cell == Cell.OPEN_DOOR)) open++;
                    }
                }
            }
            observed = seen;
            int total = Long.bitCount(seen);
            return total == 0 ? previous : (open * 100 + total / 2) / total;
        }
    }
}
