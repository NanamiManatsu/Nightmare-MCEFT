package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Box;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Marker;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.Shapes;
import net.neoforged.neoforge.common.Tags;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;

import static io.github.nanamimanatsu.mceft.audio.step.Surface.*;
import static org.junit.jupiter.api.Assertions.*;

class StepSurfaceTest {
    @Test void groundProbeChecksHeightAndFootprintOnSlabsCarpetsAndLedges() {
        var block = new BlockPos(-1, 64, 3);
        var body = new AABB(-.25, 65, 3.1, .35, 66.8, 3.7);
        assertTrue(StepSurface.touches(body, block, Shapes.block()));
        assertFalse(StepSurface.touches(body, block, Shapes.empty()));
        assertFalse(StepSurface.touches(body.move(.3, 0, 0), block, Shapes.block()));
        assertFalse(StepSurface.touches(body.move(0, .01, 0), block, Shapes.block()));
        var slab = Shapes.box(0, 0, 0, 1, .5, 1);
        assertFalse(StepSurface.touches(body, block, slab));
        assertTrue(StepSurface.touches(body.move(0, -.5, 0), block, slab));
        var carpet = Shapes.box(0, 0, 0, 1, .0625, 1);
        assertTrue(StepSurface.touches(body.move(0, .0625, 0), block.above(), carpet));
    }

    @Test void markersIncludeFeetAndSupportWithSmallestBoxThenDeclarationOrder() {
        var support = new BlockPos(1, 3, -1);
        var feet = new BlockPos(2, 4, -1);
        var road = new Marker("road", new Box(0, 3, -1, 4, 5, 0), "asphalt");
        var trash = new Marker("pile", new Box(2, 4, -1, 3, 5, 0), "garbage");
        var scrap = new Marker("scrap", new Box(1, 3, -1, 2, 4, 0), "garbage_metal");
        assertEquals(ASPHALT, StepSurface.marked(List.of(road), support, feet));
        assertEquals(GARBAGE, StepSurface.marked(List.of(road, trash, scrap), support, feet));
        assertEquals(GARBAGE_METAL, StepSurface.marked(List.of(scrap, trash, road), support, feet));
        assertNull(StepSurface.marked(List.of(trash), support, feet.east()));
    }

    @Test void everySurfaceCanBeSelectedByItsDataPackTag() {
        for (var s : Surface.values()) {
            var key = ResourceLocation.fromNamespaceAndPath("mceft", "steps/" + s.key());
            assertEquals(s, StepSurface.tagged(tag -> key.equals(tag.location())));
        }
        assertNull(StepSurface.tagged(tag -> false));
        assertEquals(CONCRETE, StepSurface.tagged(tag -> true));
    }

    @Test void distinguishesThicknessAndOpenStateAndHonoursVanillaTags() {
        var oak = ResourceLocation.withDefaultNamespace("oak_trapdoor");
        var iron = ResourceLocation.withDefaultNamespace("iron_trapdoor");
        assertEquals(WOOD_THIN, StepSurface.material(oak, false, BlockTags.WOODEN_TRAPDOORS::equals));
        assertEquals(WOOD, StepSurface.material(oak, true, BlockTags.WOODEN_TRAPDOORS::equals));
        assertEquals(METAL_THIN, StepSurface.material(iron, false, tag -> false));
        assertEquals(METAL, StepSurface.material(iron, true, tag -> false));
        var unknown = ResourceLocation.fromNamespaceAndPath("fixture", "grass_block");
        assertNull(StepSurface.material(unknown, false, tag -> false));
        assertEquals(WOOD_THICK, StepSurface.material(unknown, false, BlockTags.LOGS::equals));
        assertEquals(SNOW, StepSurface.material(unknown, false, BlockTags.SNOW::equals));
        assertEquals(GENERIC, StepSurface.material(unknown, false, BlockTags.WOOL_CARPETS::equals));
        assertEquals(GLASS, StepSurface.material(unknown, false, Tags.Blocks.GLASS_PANES::equals));
        assertEquals(WHOLE_GLASS, StepSurface.material(unknown, false, Tags.Blocks.GLASS_BLOCKS::equals));
        var grass = ResourceLocation.withDefaultNamespace("grass_block");
        assertEquals(GRASS, StepSurface.material(grass, false, BlockTags.DIRT::equals));
        var mud = ResourceLocation.withDefaultNamespace("mud");
        assertEquals(SWAMP, StepSurface.material(mud, false, BlockTags.DIRT::equals));
    }

    @Test void gapReportsAreDeduplicatedAndBounded() {
        var seen = new HashSet<ResourceLocation>();
        for (int i = 0; i < 70; i++) {
            var id = ResourceLocation.fromNamespaceAndPath("fixture", "floor_" + i);
            assertEquals(i < 64, StepSurface.firstGap(seen, id));
            assertFalse(StepSurface.firstGap(seen, id));
        }
        assertEquals(64, seen.size());
    }
}
