package io.github.nanamimanatsu.fieldprobe;

import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class LoopbackVolumeTest {
    @Test void directionsEmptySecondsBoundariesAndTailAreExactWithoutChangingBuffers() {
        var clock = new AtomicLong(10);
        var meter = new LoopbackVolume(clock::get);
        var link = new EmbeddedChannel(meter);
        var request = Unpooled.buffer(8).writeLong(0L).skipBytes(2);
        var response = Unpooled.buffer(4).writeInt(0);
        try {
            assertTrue(link.writeInbound(request));
            assertSame(request, link.readInbound());
            assertEquals(2, request.readerIndex());
            assertEquals(1, request.refCnt());
            clock.addAndGet(500_000_000);
            meter.mark("ENTER");
            clock.addAndGet(500_000_000);
            assertTrue(link.writeOutbound(response));
            assertSame(response, link.readOutbound());
            assertEquals(1, response.refCnt());
            clock.addAndGet(2_100_000_000L);
            meter.mark("DONE");
            assertEquals("""
                    phase\tbeginNs\tendNs\tinBytes\toutBytes
                    LOBBY\t0\t500000000\t6\t0
                    ENTER\t500000000\t3100000000\t0\t4
                    SECOND\t0\t1000000000\t6\t0
                    SECOND\t1000000000\t2000000000\t0\t4
                    SECOND\t2000000000\t3000000000\t0\t0
                    TAIL\t3000000000\t3100000000\t0\t0
                    """, meter.evidence());
        } finally {
            link.finishAndReleaseAll();
            request.release();
            response.release();
        }
    }

    @Test void refusesOtherChannelsNonBytesAndEarlyRemoval() {
        var meter = new LoopbackVolume();
        var link = new EmbeddedChannel(meter);
        try {
            assertThrows(IllegalStateException.class, () -> meter.attach(link, 256));
            assertThrows(IllegalStateException.class, meter::evidence);
            var message = new Object();
            link.writeInbound(message);
            assertSame(message, link.readInbound());
            assertThrows(IllegalStateException.class, () -> meter.mark("DONE"));
            var next = new LoopbackVolume();
            link.pipeline().addFirst(next);
            link.pipeline().remove(next);
            assertThrows(IllegalStateException.class, () -> next.mark("DONE"));
        } finally {
            link.finishAndReleaseAll();
        }
    }
}
