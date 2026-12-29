package io.github.nanamimanatsu.fieldprobe;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.JumpStage.*;
import static org.junit.jupiter.api.Assertions.*;

class JumpViewTest {
    @Test void confirmedWindupAndLandingNeverLiftTheViewOrMoveTheFeet() {
        var track = new ManualViewTrack();
        var feet = new Vec3(3, 64, 5);
        for (int i = 0; i <= 6; i++) {
            long now = i * 50_000_000L;
            track.accept(i * 50L, now, feet, i == 0 ? NONE : WINDUP);
            assertEquals(feet, track.sample(now + 50_000_000));
            assertTrue(track.dip() <= 0);
        }
        assertEquals(-.06, track.dip(), 1e-7);
        track.accept(350, 350_000_000, feet.add(0, .4, 0), AIR);
        track.accept(400, 400_000_000, feet, LAND);
        track.accept(450, 450_000_000, feet, NONE);
        assertEquals(feet, track.sample(450_000_000));
        assertEquals(0, track.dip());
        assertEquals(feet, track.sample(475_000_000));
        double middle = track.dip();
        assertTrue(middle < -.02);
        assertEquals(feet, track.sample(500_000_000));
        assertEquals(2 * middle, track.dip(), 1e-7);
        track.accept(650, 650_000_000, feet, NONE);
        assertEquals(feet, track.sample(650_000_000));
        assertEquals(0, track.dip());
    }

    @Test void shortHopsAndLongDropsHaveDifferentBoundedCompressionWithNoRebound() {
        var view = new JumpView();
        double last = 0;
        for (double drop : new double[]{.03, .37, .62, .81, 8}) {
            assertEquals(0, view.advance(AIR, 64 + drop));
            assertEquals(0, view.advance(AIR, 64.01));
            assertEquals(0, view.advance(LAND, 64));
            double dip = view.advance(NONE, 64);
            assertTrue(dip < last && dip >= -.1);
            last = dip;
            for (int i = 0; i < 6; i++) {
                double after = view.advance(NONE, 64);
                assertTrue(dip < after && after <= 0);
                dip = after;
            }
            assertEquals(0, dip);
        }
    }

    @Test void fallingOffAnEdgeIncludesTheLastSupportedPosition() {
        var view = new JumpView();
        view.advance(NONE, 65);
        view.advance(FALL, 64.98);
        view.advance(NONE, 64.75);
        assertEquals(0, view.advance(NONE, 64.75));
        view.advance(FALL, 64.73);
        view.advance(FALL, 64.6);
        assertEquals(0, view.advance(NONE, 64.45));
        assertTrue(view.advance(NONE, 64.45) < -.04);
        view.clear();
        assertEquals(0, view.advance(NONE, 60));
    }

    @Test void stairsCancelledWindupAndAnOldLandingDoNotStartARecoil() {
        var view = new JumpView();
        assertEquals(0, view.advance(NONE, 65));
        assertEquals(0, view.advance(NONE, 64));
        assertTrue(view.advance(WINDUP, 64) < 0);
        assertEquals(0, view.advance(NONE, 64));
        view.advance(AIR, 65);
        view.clear();
        assertEquals(0, view.advance(LAND, 64));
        assertEquals(0, view.advance(NONE, 64));
    }
}
