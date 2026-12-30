package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.SoundBank;
import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.StepMix;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.DURATION_MS;
import static org.junit.jupiter.api.Assertions.*;

class StepChannelTest {
    private final UUID session = UUID.randomUUID(), subscription = UUID.randomUUID(), raid = UUID.randomUUID();

    private StepChannel packet(long ms, long sequence, float gain, boolean own) {
        return new StepChannel(session, subscription, raid, ms, sequence, Surface.WOOD, Gait.WALK, gain, own);
    }

    @Test void allMaterialAndGaitPairsRoundTripWithoutSourceIdentityOrCoordinates() {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (var surface : Surface.values()) {
                for (var gait : Gait.values()) {
                    var packet = new StepChannel(session, subscription, raid, 0, 1, surface, gait, .625f, false);
                    StepChannel.CODEC.encode(buf, packet);
                    // Three recipient/round UUIDs, two short varints, two enums, gain, ownership and three levels.
                    assertEquals(60, buf.readableBytes());
                    assertEquals(packet, StepChannel.CODEC.decode(buf));
                    assertFalse(buf.isReadable());
                }
            }
            var last = packet(DURATION_MS, Long.MAX_VALUE, 1, true);
            StepChannel.CODEC.encode(buf, last);
            assertEquals(last, StepChannel.CODEC.decode(buf));
            assertFalse(buf.isReadable());
        } finally {
            buf.release();
        }
    }

    @Test void onlyStandingStepsMayCrossfadeAndLayerLevelsAreBounded() {
        var mix = new StepMix(94, 6, 47);
        var packet = new StepChannel(session, subscription, raid, 50, 1, Surface.WOOD, Gait.WALK, 1, true, mix);
        assertThrows(IllegalArgumentException.class, () ->
                new StepChannel(session, subscription, raid, 50, 1, Surface.WOOD, Gait.LAND, 1, true, mix));
        assertThrows(IllegalArgumentException.class, () ->
                new StepChannel(session, subscription, raid, 50, 1, Surface.SWAMP, Gait.WALK, 1, true, mix));
        assertThrows(IllegalArgumentException.class, () ->
                new StepChannel(session, subscription, raid, 50, 1, Surface.WOOD, Gait.JUMP, 1, true,
                        new StepMix(100, 0, 20)));
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            StepChannel.CODEC.encode(buf, packet);
            assertEquals(packet, StepChannel.CODEC.decode(buf));
            for (int i = 1; i <= 3; i++) {
                buf.clear();
                StepChannel.CODEC.encode(buf, packet);
                buf.setByte(buf.writerIndex() - i, i == 2 ? 7 : 101);
                assertThrows(IllegalArgumentException.class, () -> StepChannel.CODEC.decode(buf));
            }
        } finally {
            buf.release();
        }
    }

    @Test void mapStatusNamesOnlyRequestedLayersAndMarksMissingRecordingsSeparately() {
        var bank = SoundBank.of(java.util.Map.of("steps/wood/land_soft", new float[]{.5f},
                "steps/wood/walk", new float[]{.25f}, "gear/move", new float[]{.125f}));
        var fall = new StepChannel(session, subscription, raid, 100, 1, Surface.WOOD, Gait.LAND, 1, true,
                new StepMix(0, 81, 0));
        assertEquals("steps/wood/land_soft 81%", MapHud.contact(fall, bank));
        var walk = new StepChannel(session, subscription, raid, 300, 2, Surface.WOOD, Gait.WALK, 1, true,
                new StepMix(94, 6, 47));
        assertEquals("steps/wood/walk 94% + steps/wood/brisk 6%（缺少采样） + gear/move 47%", MapHud.contact(walk, bank));
    }

    @Test void invalidTimesSequencesAndWireGainsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> packet(-1, 1, 1, true));
        assertThrows(IllegalArgumentException.class, () -> packet(DURATION_MS + 1, 1, 1, true));
        assertThrows(IllegalArgumentException.class, () -> packet(0, 0, 1, true));
        assertThrows(IllegalArgumentException.class, () -> packet(0, -1, 1, true));
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (float gain : new float[]{0, -.1f, 1.01f, Float.NaN, Float.POSITIVE_INFINITY, .5f}) {
                buf.clear();
                StepChannel.CODEC.encode(buf, packet(20, 2, 1, gain == .5f));
                buf.setFloat(buf.writerIndex() - Float.BYTES - 4, gain);
                assertThrows(IllegalArgumentException.class, () -> StepChannel.CODEC.decode(buf));
            }
        } finally {
            buf.release();
        }
    }
}
