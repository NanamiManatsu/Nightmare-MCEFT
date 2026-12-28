package io.github.nanamimanatsu.mceft;

import org.junit.jupiter.api.Test;

import java.awt.Rectangle;
import java.util.ArrayList;

import static org.junit.jupiter.api.Assertions.*;

class GearDrawingTest {
    @Test void everyInventoryControlHasItsOwnVisibleMask() {
        var atlas = StashSymbols.raster();
        int size = StashSymbols.SIZE;
        for (var icon : StashSymbols.values()) {
            int left = icon.ordinal() % StashSymbols.COLS * size;
            int top = icon.ordinal() / StashSymbols.COLS * size;
            int opaque = 0;
            for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
                if ((atlas.getRGB(left + x, top + y) >>> 24) > 127) opaque++;
            }
            assertTrue(opaque > 110 && opaque < size * size * .9, icon + " coverage " + opaque);
        }
    }

    @Test void allPartsStayInsideTheAtlasWithoutSharingPixels() {
        var atlas = GearDrawing.atlas();
        var bounds = new Rectangle(atlas.getWidth(), atlas.getHeight());
        var previous = new ArrayList<Rectangle>();
        for (var mark : GearDrawing.Mark.values()) {
            var region = new Rectangle(mark.x, mark.y, mark.w, mark.h);
            assertTrue(bounds.contains(region), mark.name());
            assertTrue(previous.stream().noneMatch(region::intersects), mark.name());
            previous.add(region);
            int coverage = 0;
            for (int y = 0; y < mark.h; y++) for (int x = 0; x < mark.w; x++) {
                if ((atlas.getRGB(mark.x+x,mark.y+y) >>> 24) > 24) coverage++;
            }
            assertTrue(coverage > 50, mark.name());
        }
    }
}
