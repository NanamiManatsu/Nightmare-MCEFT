package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.storage.QuickSlots;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class QuickBarTest {
    @Test void twelvePositionsHaveGapsReservedKeysAndZeroAtTheRightEdge() {
        int[] expected = {10,11,1,2,3,4,5,6,7,8,9,0};
        for (int height : new int[]{1080,1200}) {
            int y = QuickBar.top(height);
            assertEquals(-1,QuickBar.slotAt(557,y,height));
            for (int j=0; j<expected.length; j++) {
                int x = 558+j*70;
                int key = expected[j];
                assertEquals(key,QuickBar.slotAt(x,y,height));
                assertEquals(key,QuickBar.slotAt(x+64,y+64,height));
                assertEquals(-1,QuickBar.slotAt(x+65,y,height));
                assertEquals(-1,QuickBar.slotAt(x,y-1,height));
                assertEquals(-1,QuickBar.slotAt(x,y+65,height));
                assertEquals(j>=5,QuickSlots.assignable(key));
                if (j>=5) assertEquals(Integer.toString(key),QuickBar.caption(QuickBar.DEFAULT,key));
            }
        }
    }

    @Test void neitherDuplicateReferencesNorReservedIdsCanEnterASnapshot() {
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class,() -> new QuickSlots(Map.of(4,a,6,a)));
        assertThrows(IllegalArgumentException.class,() -> new QuickSlots(Map.of(10,a)));
        var original = QuickSlots.EMPTY.put(4,a).put(6,b);
        var changed = original.put(6,a);
        assertEquals(Map.of(6,a),changed.items());
        assertEquals(Map.of(4,a,6,b),original.items());
        assertThrows(IllegalArgumentException.class,() -> changed.remove(6,b));
        assertEquals(QuickSlots.EMPTY,changed.remove(6,a));
        assertThrows(UnsupportedOperationException.class,() -> changed.items().put(5,b));
    }
}
