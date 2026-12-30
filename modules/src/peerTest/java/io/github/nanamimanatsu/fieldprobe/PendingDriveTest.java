package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.storage.Admission;
import io.github.nanamimanatsu.mceft.storage.FieldRun;
import io.github.nanamimanatsu.mceft.storage.FieldRun.Key;
import io.github.nanamimanatsu.mceft.storage.FieldRun.Stamp;
import io.github.nanamimanatsu.mceft.storage.FieldTemplate;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.*;

class PendingDriveTest {
    private final PendingDrive gate = new PendingDrive();
    private final UUID route = UUID.randomUUID();
    private final Key key = new Key(FieldTemplate.WEST, 3, UUID.randomUUID());
    private final Stamp source = new Stamp(key, 12);

    // Only keys and versions matter here. Real running snapshots are checked by the dedicated C37 probe.
    private FieldRun next(Stamp destination) {
        var plan = new Admission.Plan(UUID.randomUUID(), FieldTemplate.DEPOT.map(), Admission.Shift.FIRST,
                new Admission.Member(UUID.randomUUID(), 0), new Admission.Member(UUID.randomUUID(), 0));
        return new FieldRun(destination, plan, FieldRun.Phase.RETIRED, null);
    }

    @Test void onlyOwnerCanPublishOnceAndNeverEnqueueBehindAnUnconsumedResult() {
        var submitted = new CompletableFuture<FieldRun>();
        assertTrue(gate.start(source, route, () -> submitted));
        assertFalse(gate.start(source, route, () -> fail("double submission")));
        assertTrue(gate.poll(source, route).isEmpty());
        var result = next(new Stamp(key, 13));
        CompletableFuture.runAsync(() -> {
            submitted.complete(result);
            assertThrows(IllegalStateException.class, () -> gate.poll(source, route));
        }).join();
        assertTrue(gate.ready());
        assertFalse(gate.start(source, route, () -> fail("unconsumed")));
        assertSame(result, gate.poll(source, route).orElseThrow());
        assertTrue(gate.poll(source, route).isEmpty());
    }

    @Test void changedVersionBatchRaidDimensionOrConnectionSuppressesPublication() {
        var signed = CompletableFuture.completedStage(next(new Stamp(key, 13)));
        for (var current : new Stamp[]{source, new Stamp(key, 13),
                new Stamp(new Key(FieldTemplate.WEST, 4, key.raid()), 12),
                new Stamp(new Key(FieldTemplate.WEST, 3, UUID.randomUUID()), 12),
                new Stamp(new Key(FieldTemplate.EAST, 3, key.raid()), 12)}) {
            assertTrue(gate.start(source, route, () -> signed));
            assertTrue(gate.poll(current, current == source ? UUID.randomUUID() : route).isEmpty());
            assertTrue(gate.poll(source, route).isEmpty());
        }
    }

    @Test void badOrFailedCompletionsCannotPublishOrReplay() {
        for (Stamp wrong : new Stamp[]{source, new Stamp(key, 14),
                new Stamp(new Key(FieldTemplate.WEST, 4, UUID.randomUUID()), 13)}) {
            gate.start(source, route, () -> CompletableFuture.completedStage(next(wrong)));
            assertThrows(IllegalStateException.class, () -> gate.poll(source, route));
            assertFalse(gate.ready());
        }
        var error = new IllegalStateException("write refused");
        gate.start(source, route, () -> CompletableFuture.failedStage(error));
        assertSame(error, assertThrows(CompletionException.class, () -> gate.poll(source, route)).getCause());
        assertTrue(gate.poll(source, route).isEmpty());
    }
}
