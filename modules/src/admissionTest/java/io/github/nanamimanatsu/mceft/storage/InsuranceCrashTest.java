package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.storage.Insurance.*;
import io.github.nanamimanatsu.mceft.storage.InsuranceStore.Cut;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class InsuranceCrashTest extends InsuranceFixture {
    private static Claim collect(Batch d) { return new Claim(id(941), d.batch(), List.of(CELL)); }

    public static void main(String[] args) throws Exception {
        var file = Path.of(args[0]);
        var catalog = ItemCatalog.load(file.getParent().resolve("templates"));
        var stop = Cut.valueOf(args[1]);
        try (var store = AdmissionStore.openInsured(file, catalog, 8)) {
            var service = store.insurance();
            // Commit another person's setup so even an interruption before the target commit leaves a real WAL.
            await(service.setup(B, FUNDING, 4, true));
            service.instrument(() -> NOW + 3600, new Random(4), cut -> {
                if (stop == cut) Runtime.getRuntime().halt(AdmissionCrashTest.CRASH);
            });
            var fields = store.fields();
            var a = await(store.connect(A));
            var active = await(fields.inspect(FieldTemplate.WEST));
            await(fields.verify(active.stamp(), true));
            switch (stop) {
                case CHARGED, COVERED -> await(service.buy(a, id(939),
                        await(service.quote(a, Trader.JAEGER, List.of(BAG)))));
                case BURIED -> await(service.completedTask(new Burial(id(940), active.stamp(),
                        active.scene().bodies().getFirst().participation(), BAG, 1, CONTENTS)));
                case ARCHIVED, SEALED -> await(fields.advance(active.stamp(), END));
                case SENT -> await(service.deliver());
                default -> await(service.claim(a, collect(await(service.inbox(a)).getFirst())));
            }
        }
        throw new AssertionError("Missed insurance interruption");
    }

    private void cut(Cut point) throws Exception {
        closePool();
        AdmissionCrashTest.crashChild(getClass(), file, point);
        if (key != null) restart();
        else {
            openPool();
            a = await(store.connect(A));
        }
    }

    private void premium(Cut point) throws Exception {
        prepare();
        cut(point);
        assertEquals(FUNDING, await(insurance.balance(a)));
        var q = await(insurance.quote(a, Trader.JAEGER, List.of(BAG)));
        assertEquals(8279L, q.total());
        await(insurance.buy(a, id(939), q));
        assertEquals(FUNDING - q.total(), await(insurance.balance(a)));
    }

    @Test void interruptedPremium() throws Exception { premium(Cut.CHARGED); }
    @Test void interruptedPolicyRegistration() throws Exception { premium(Cut.COVERED); }

    @Test void interruptedBurialLeavesOriginalGear() throws Exception {
        enter();
        cut(Cut.BURIED);
        assertEquals(72, find(carried(a), CELL).item().chargePercent().orElseThrow());
        await(insurance.completedTask(new Burial(id(940), run.stamp(), actor(0), BAG, 1, CONTENTS)));
        time(END);
        assertTrue(letters().isEmpty());
    }

    private void sealInterrupted(Cut point) throws Exception {
        death();
        cut(point);
        assertEquals(FieldRun.Phase.RUNNING, run.phase());
        assertTrue(letters().isEmpty());
        assertEquals(1, near(b).version());
        time(END);
        restart();
        assertEquals(1, letters().size());
        assertEquals(2, letters().getFirst().pieces().size());
        assertEquals(1, draws);
    }

    @Test void interruptedPhysicalArchive() throws Exception { sealInterrupted(Cut.ARCHIVED); }
    @Test void interruptedClosingTransaction() throws Exception { sealInterrupted(Cut.SEALED); }

    @Test void interruptedMailIsSentOnceFromRecoveryTime() throws Exception {
        var d = returned();
        cut(Cut.SENT);
        assertNull(letters().getFirst().delivered());
        now = d.due() + 900;
        assertEquals(1, await(insurance.deliver()));
        assertEquals(now, letters().getFirst().delivered());
        assertEquals(0, await(insurance.deliver()));
    }

    private void recover(Cut point) throws Exception {
        var ticket = collect(ready());
        cut(point);
        assertEquals(point == Cut.COMMITTED, await(scavs.pending(a)).isPresent());
        var receipt = await(insurance.claim(a, ticket));
        assertEquals(1, receipt.overflow());
        restart();
        assertEquals(receipt, await(insurance.claim(a, ticket)));
        assertEquals(1, panel().tray().entries().size());
        assertEquals(72, find(panel().tray(), CELL).item().chargePercent().orElseThrow());
    }

    @Test void interruptedTransfer() throws Exception { recover(Cut.MOVED); }
    @Test void beforeClaimCommit() throws Exception { recover(Cut.CLAIMED); }
    @Test void afterClaimCommit() throws Exception { recover(Cut.COMMITTED); }
}
