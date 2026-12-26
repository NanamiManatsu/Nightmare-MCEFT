package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.step.Gait;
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
                    // Three recipient/round UUIDs, two short varints, two enums, gain and ownership.
                    assertEquals(57, buf.readableBytes());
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
                buf.setFloat(buf.writerIndex() - Float.BYTES - 1, gain);
                assertThrows(IllegalArgumentException.class, () -> StepChannel.CODEC.decode(buf));
            }
        } finally {
            buf.release();
        }
    }
}
