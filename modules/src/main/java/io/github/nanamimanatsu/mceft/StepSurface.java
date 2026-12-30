package io.github.nanamimanatsu.mceft;

import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Marker;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import net.neoforged.neoforge.common.Tags;
import org.slf4j.Logger;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import static io.github.nanamimanatsu.mceft.audio.step.Surface.*;

/** Server-thread foot contact. Null means no solid contact, GENERIC means a real but unclassified floor. */
final class StepSurface {
    private static final Logger LOG = LogUtils.getLogger();
    private static final Set<ResourceLocation> missing = new HashSet<>();
    private record Label(Surface surface, TagKey<Block> tag) {}
    private static final List<Label> LABELS = Arrays.stream(Surface.values()).map(s -> new Label(s,
            TagKey.create(Registries.BLOCK, ResourceLocation.fromNamespaceAndPath(Mceft.ID, "steps/" + s.key())))).toList();

    // The server can report onGround a tick before the downward movement reaches the floor.
    // Do not spend the airborne-to-grounded transition until a collision actually supports the feet.
    static boolean grounded(ServerPlayer p) {
        if (!p.onGround() || p.isSwimming()) return false;
        var support = p.getOnPos();
        var chunk = p.serverLevel().getChunkSource().getChunkNow(support.getX() >> 4, support.getZ() >> 4);
        return chunk != null && touches(p.getBoundingBox(), support,
                chunk.getBlockState(support).getCollisionShape(chunk, support, CollisionContext.of(p)));
    }

    static Surface at(ServerPlayer p, List<Marker> overrides) {
        if (!p.onGround() || p.isSwimming()) return null;
        var level = p.serverLevel();
        var support = p.getOnPos();
        var chunk = level.getChunkSource().getChunkNow(support.getX() >> 4, support.getZ() >> 4);
        if (chunk == null) return null;
        var floor = chunk.getBlockState(support);
        if (floor.isAir()) return null;

        var feet = p.blockPosition();
        var override = marked(overrides, support, feet);
        if (override != null) return override;

        // Look in the column that bears weight. At a ledge the player's centre may be over empty space.
        var atFeet = support.atY(feet.getY());
        var layer = chunk.getBlockState(atFeet);
        if (!layer.isAir()) {
            var label = tagged(layer::is);
            if (label != null) return label;
            if (layer.is(BlockTags.SNOW)) return SNOW;
            var water = layer.getFluidState();
            if (water.is(FluidTags.WATER) && water.getOwnHeight() > p.getY() - atFeet.getY()
                    && !chunk.getFluidState(atFeet.above()).is(FluidTags.WATER)) return PUDDLE;
        }
        if (!support.equals(atFeet)) {
            var label = tagged(floor::is);
            if (label != null) return label;
        }

        return classify(p, support, floor);
    }

    // A hand on a ledge must not sample water, snow or flooring under the player's feet.
    static Surface obstacle(net.minecraft.world.entity.Entity p, BlockPos pos) {
        if (!(p.level() instanceof net.minecraft.server.level.ServerLevel level)) return GENERIC;
        var chunk = level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null) return GENERIC;
        var block = chunk.getBlockState(pos);
        var label = tagged(block::is);
        return label == null ? classify(p, pos, block) : label;
    }

    private static Surface classify(net.minecraft.world.entity.Entity p, BlockPos support,
                                    net.minecraft.world.level.block.state.BlockState floor) {
        var id = BuiltInRegistries.BLOCK.getKey(floor.getBlock());
        boolean open = floor.hasProperty(BlockStateProperties.OPEN) && floor.getValue(BlockStateProperties.OPEN);
        var surface = material(id, open, floor::is);
        if (surface != null) return surface;
        if (id.getNamespace().equals(ResourceLocation.DEFAULT_NAMESPACE)) {
            var type = floor.getSoundType(p.level(), support, p);
            if (type == SoundType.STONE || type == SoundType.TUFF || type == SoundType.BASALT) return CONCRETE;
            if (type == SoundType.METAL || type == SoundType.COPPER || type == SoundType.ANVIL) return METAL;
            if (type == SoundType.WOOD || type == SoundType.CHERRY_WOOD
                    || type == SoundType.NETHER_WOOD || type == SoundType.BAMBOO_WOOD) return WOOD;
        }
        if (firstGap(missing, id)) LOG.warn("MCEFT unmapped step surface {}, using generic", id);
        return GENERIC;
    }

    // A cached support may already be behind the player. Probe down slightly at the current footprint.
    static boolean touches(AABB player, BlockPos support, VoxelShape shape) {
        var local = player.move(-support.getX(), -support.getY(), -support.getZ());
        return shape.collide(Direction.Axis.Y, local, -1.0e-5) > -1.0e-5;
    }

    static Surface marked(List<Marker> overrides, BlockPos support, BlockPos feet) {
        Marker best = null;
        for (var marker : overrides) {
            var box = marker.box();
            if (best != null && box.volume() >= best.box().volume()) continue;
            if (box.contains(support.getX(), support.getY(), support.getZ())
                    || box.contains(feet.getX(), feet.getY(), feet.getZ())) best = marker;
        }
        return best == null ? null : Surface.parse(best.profile());
    }

    static Surface tagged(Predicate<TagKey<Block>> has) {
        for (var label : LABELS) if (has.test(label.tag())) return label.surface();
        return null;
    }

    static Surface material(ResourceLocation id, boolean open, Predicate<TagKey<Block>> has) {
        if (has.test(BlockTags.SNOW)) return SNOW;
        if (has.test(Tags.Blocks.GLASS_BLOCKS)) return WHOLE_GLASS;
        if (has.test(Tags.Blocks.GLASS_PANES)) return GLASS;
        if (has.test(Tags.Blocks.GLAZED_TERRACOTTAS) || has.test(BlockTags.TERRACOTTA)) return TILE;
        if (has.test(Tags.Blocks.CONCRETES)) return CONCRETE;
        if (has.test(Tags.Blocks.GRAVELS)) return GRAVEL;
        if (has.test(BlockTags.LOGS)) return WOOD_THICK;
        if (has.test(BlockTags.WOODEN_TRAPDOORS)) return open ? WOOD : WOOD_THIN;
        if (has.test(BlockTags.PLANKS) || has.test(BlockTags.WOODEN_SLABS) || has.test(BlockTags.WOODEN_STAIRS)) return WOOD;
        if (has.test(BlockTags.WOOL_CARPETS) || has.test(BlockTags.WOOL)) return GENERIC;
        if (has.test(BlockTags.LEAVES)) return GRASS;
        if (id.getNamespace().equals(ResourceLocation.DEFAULT_NAMESPACE)) {
            var path = id.getPath();
            if (path.contains("deepslate")) return SLATE;
            if (path.equals("iron_trapdoor") || path.endsWith("copper_trapdoor")) return open ? METAL : METAL_THIN;
            switch (path) {
                case "grass_block", "moss_block", "moss_carpet", "mycelium" -> { return GRASS; }
                case "mud", "muddy_mangrove_roots" -> { return SWAMP; }
                case "farmland", "dirt_path", "clay", "soul_sand", "soul_soil" -> { return SOIL; }
                case "iron_bars", "chain", "heavy_weighted_pressure_plate", "light_weighted_pressure_plate" -> { return METAL_THIN; }
            }
        }
        if (has.test(BlockTags.DIRT) || has.test(BlockTags.SAND) || has.test(BlockTags.CONCRETE_POWDER)) return SOIL;
        return null;
    }

    static boolean firstGap(Set<ResourceLocation> seen, ResourceLocation id) {
        return seen.size() < 64 && seen.add(id);
    }

    private StepSurface() {}
}
