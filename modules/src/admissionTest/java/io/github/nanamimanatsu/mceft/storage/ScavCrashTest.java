package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.storage.Scav.Action;
import io.github.nanamimanatsu.mceft.storage.Scav.Command;
import io.github.nanamimanatsu.mceft.storage.ScavStore.Cut;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ScavCrashTest extends ScavFixture {
    private static Command transfer(UUID actor) {
        return new Command(id(952), actor, 0, Action.TRANSFER, List.of(BAG));
    }

    public static void main(String[] args) throws Exception {
        var file = Path.of(args[0]);
        var catalog = ItemCatalog.load(file.getParent().resolve("templates"));
        var stop = Cut.valueOf(args[1]);
        try (var store = AdmissionStore.openScavs(file, catalog, 8)) {
            var service = store.scavs();
            service.instrument(() -> NOW, cut -> {
                if (stop == cut) Runtime.getRuntime().halt(AdmissionCrashTest.CRASH);
            });
            var fields = store.fields();
            var session = await(store.connect(A));
            var active = await(fields.inspect(FieldTemplate.WEST));
            await(fields.verify(active.stamp(), true));
            var tick = await(fields.advance(active.stamp(), active.scene().elapsedMs() + 1));
            var guest = tick.scene().bodies().getLast().participation();
            switch (stop) {
                case JOINED -> await(service.match(session, id(901), MAP));
                case FINISHED -> await(fields.advance(tick.stamp(), 16_000));
                case PAID -> await(service.claim(session, guest));
                default -> await(service.apply(session, transfer(guest), null));
            }
        }
        throw new AssertionError("Missed SCAV interruption");
    }

    private void cut(Cut point) throws Exception {
        closePool();
        AdmissionCrashTest.crashChild(getClass(), file, point);
        restart();
    }

    @Test void newLifeIsNotHalfCreated() throws Exception {
        death();
        cut(Cut.JOINED);
        assertEquals(2, run.scene().bodies().size());
        assertTrue(await(fields.presence(a)).isEmpty());
        assertEquals(2, home(a).equipment().entries().size());
        join();
        assertEquals(4, carried(a).entries().size());
        assertEquals(3, run.scene().bodies().size());
    }

    @Test void deathRecoveryAndHandoffAreNeverBothAccessible() throws Exception {
        death();
        join();
        take();
        at(a, EXIT);
        cut(Cut.FINISHED);
        assertTrue(await(scavs.result(a, guest)).isEmpty());
        assertTrue(await(scavs.pending(a)).isEmpty());
        assertEquals(72, find(carried(a), CELL).item().chargePercent().orElseThrow());
        time(16_000);
        assertEquals(72, find(panel().remaining(), CELL).item().chargePercent().orElseThrow());
        assertTrue(await(fields.presence(a)).isEmpty());
    }

    private void interrupted(Cut point) throws Exception {
        handoff(true);
        cut(point);
        boolean committed = point == Cut.COMMITTED;
        assertEquals(committed, panel().sorting());
        assertEquals(committed ? 1 : 0, panel().revision());
        assertEquals(72, find(committed ? panel().tray() : panel().remaining(), CELL).item().chargePercent().orElseThrow());
        var moved = await(scavs.apply(a, transfer(guest), null));
        assertEquals(1, moved.overflow());
        restart();
        assertEquals(moved, await(scavs.apply(a, transfer(guest), null)));
        assertEquals(1, panel().revision());
        assertEquals(5, panel().tray().entries().size());
        assertEquals(4, panel().remaining().entries().size());
        assertEquals(72, find(panel().tray(), CELL).item().chargePercent().orElseThrow());
    }

    @Test void beforeTrayReceipt() throws Exception { interrupted(Cut.MOVED); }
    @Test void beforeTrayCommit() throws Exception { interrupted(Cut.LOGGED); }
    @Test void afterTrayCommitBeforeReply() throws Exception { interrupted(Cut.COMMITTED); }

    @Test void anInterruptedPaymentLeavesExactlyOneClaimableAttachment() throws Exception {
        handoff(false);
        confirm(Action.SELL_REST);
        cut(Cut.PAID);
        assertEquals(0, await(scavs.balance(a)));
        assertNull(await(scavs.payment(a, guest)).orElseThrow().claimedSeconds());
        var paid = await(scavs.claim(a, guest));
        restart();
        assertEquals(paid, await(scavs.claim(a, guest)));
        assertEquals(4, await(scavs.balance(a)));
    }
}
