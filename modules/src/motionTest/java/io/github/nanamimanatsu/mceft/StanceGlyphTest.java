package io.github.nanamimanatsu.mceft;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StanceGlyphTest {
    @Test void standingFigureReadsAsBalancedBetweenBothBoots() {
        var atlas = StanceGlyph.atlas();
        int size = StanceGlyph.SIZE, upright = 6;
        int left = size, right = 0, count = 0, sum = 0;
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
            // Ignore the offset shadow. This checks visual balance, not a physics model.
            if ((atlas.getRGB(size * upright + x, y) >>> 24) < 185) continue;
            count++;
            sum += x;
            if (y >= size - 10) {
                left = Math.min(left, x);
                right = Math.max(right, x);
            }
        }
        assertTrue(right - left > size / 3, "stance is too narrow");
        double center = (sum / (double) count - left) / (right - left);
        assertTrue(center > .25 && center < .75, "visual center " + center);
    }

    @Test void eachHeightRaisesTheHeadWhileTheBootsStayOnTheSameGround() {
        var poses = StanceGlyph.atlas();
        int size = StanceGlyph.SIZE;
        assertEquals(8 * size, poses.getWidth());
        assertEquals(size, poses.getHeight());
        int previous = size;
        for (int i = 0; i < 8; i++) {
            int top = size, bottom = -1, left = size, right = -1;
            for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) {
                if ((poses.getRGB(size * i + x, y) >>> 24) < 185) continue;
                left = Math.min(left,x);
                right = Math.max(right,x);
                top = Math.min(top,y);
                bottom = Math.max(bottom,y);
            }
            assertTrue(left > 0 && right < size-1 && top > 0, "clipped pose " + i);
            assertTrue(bottom >= size-10 && bottom < size-2, "footing " + i);
            if (i == 7) {
                assertTrue(right-left > 3 * (bottom-top), "prone");
            } else {
                assertTrue(previous >= top+3, "indistinguishable level " + i);
                previous = top;
            }
        }
    }
}
