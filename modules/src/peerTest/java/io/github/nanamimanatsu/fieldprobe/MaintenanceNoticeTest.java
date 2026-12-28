package io.github.nanamimanatsu.fieldprobe;

import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.*;
import static org.junit.jupiter.api.Assertions.*;

class MaintenanceNoticeTest {
    private static final UUID CONNECTION = new UUID(0, 1), TOKEN = new UUID(0, 2), RAID = new UUID(0, 3);
    private static final Bind BIND = new Bind(CONNECTION, TOKEN, UUID.randomUUID(), RAID, "mceft_fields:west");
    private static final MaintenanceNotice NOTICE = new MaintenanceNotice(CONNECTION, TOKEN, RAID, 1234, 601234);

    private static Update live(UUID token, Cue cue, long time) {
        return new Update(token, cue, time, 0, 64, 0, 0, 0, 1, 0, 60, 0, -1, 1,
                false, false, -1, Posture.NONE, CarriedNavigation.EMPTY, new Gauges(115, 80, 90, 0, false, false));
    }

    @Test void wireAndTenMinuteLimit() {
        var bytes = new FriendlyByteBuf(Unpooled.buffer());
        try {
            MaintenanceNotice.CODEC.encode(bytes, NOTICE);
            assertEquals(NOTICE, MaintenanceNotice.CODEC.decode(bytes));
            assertEquals(0, bytes.readableBytes());
        } finally { bytes.release(); }
        for (long[] pair : new long[][]{{0, 0}, {0, 600001}, {-1, 30}, {42, 41}, {1, Long.MAX_VALUE}}) {
            assertThrows(IllegalArgumentException.class,
                    () -> new MaintenanceNotice(CONNECTION, TOKEN, RAID, pair[0], pair[1]));
        }
    }

    @Test void theFirstValidNoticeOwnsOnlyItsBoundClock() {
        var clock = new MaintenanceNotice.Clock();
        var view = live(TOKEN, Cue.CROSS, 2500);
        clock.receive(NOTICE, null, view);
        clock.receive(NOTICE, BIND, null);
        clock.receive(NOTICE, BIND, live(TOKEN, Cue.CLOSED, 1000));
        clock.receive(new MaintenanceNotice(UUID.randomUUID(), TOKEN, RAID, 1, 5000), BIND, view);
        clock.receive(new MaintenanceNotice(CONNECTION, TOKEN, UUID.randomUUID(), 1, 5000), BIND, view);
        assertEquals(0, clock.remaining(BIND, view));
        var shortRun = new MaintenanceNotice(CONNECTION, TOKEN, RAID, 2000, 30000);
        clock.receive(shortRun, BIND, view);
        clock.receive(NOTICE, BIND, view);
        assertEquals(27500, clock.remaining(BIND, view));
        assertEquals(0, clock.remaining(BIND, live(UUID.randomUUID(), Cue.CROSS, 2700)));
        assertEquals(0, clock.remaining(BIND, live(TOKEN, Cue.CROSS, 2450)));
        assertEquals(1, clock.remaining(BIND, live(TOKEN, Cue.CROSS, 29999)));
        assertEquals(0, clock.remaining(BIND, live(TOKEN, Cue.CROSS, 30000)));
        assertEquals(0, clock.remaining(BIND, live(TOKEN, Cue.CROSS, 29999)));
    }

    @Test void resumedBodyUsesNewSubscriptionAtCurrentTime() {
        var clock = new MaintenanceNotice.Clock();
        var view = live(TOKEN, Cue.RUN, 1300);
        clock.receive(NOTICE, BIND, view);
        assertEquals(599934, clock.remaining(BIND, view));
        for (var cue : new Cue[]{Cue.BACK, Cue.RETURN, Cue.SWAP, Cue.HOME, Cue.DONE, Cue.HOST, Cue.LOBBY})
            assertEquals(0, clock.remaining(BIND, live(TOKEN, cue, 1350)));
        clock.clear();
        assertEquals(0, clock.remaining(BIND, view));
        var next = new Bind(UUID.randomUUID(), UUID.randomUUID(), BIND.actor(), RAID, BIND.dimension());
        var resume = live(next.token(), Cue.RESUME, 40234);
        clock.receive(NOTICE, next, resume);
        assertEquals(0, clock.remaining(next, resume));
        clock.receive(new MaintenanceNotice(next.connection(), next.token(), RAID, 1234, 601234), next, resume);
        assertEquals(561000, clock.remaining(next, resume));
        assertEquals(0, clock.remaining(BIND, view));
    }
}
