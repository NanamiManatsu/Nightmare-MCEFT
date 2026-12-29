package io.github.nanamimanatsu.mceft.storage;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class AdmissionMetricsTest extends AdmissionFixture {
    @Test void measuresOnlyThisWriterAndResetsCompletedIntervals() throws Exception {
        try (var store = open()) {
            var meter = store.measureWriter();
            assertSame(meter, store.measureWriter());
            assertEquals(2, await(store.importCopies(List.of(alice, bob))));
            var counts = meter.drain();
            assertEquals(1, counts.started());
            assertTrue(counts.commits() > 0);
            assertTrue(counts.commitNanos() >= counts.maxCommitNanos() && counts.maxCommitNanos() > 0);
            assertEquals(new AdmissionMetrics.Window(0, 0, 0, 0, 0, 0, 0), meter.drain());
            var session = await(store.connect(A));
            await(store.view(session));
            assertEquals(0, meter.drain().commits());
        }
    }

    @Test void seesPendingWorkBeforeItStarts() throws Exception {
        var busy = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        try (var store = open()) {
            var meter = store.measureWriter();
            var first = store.submit(() -> {
                busy.countDown();
                try {
                    return release.await(5, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            });
            assertTrue(busy.await(5, TimeUnit.SECONDS));
            var second = store.submit(() -> 17);
            var pending = meter.drain();
            release.countDown();
            assertEquals(1, pending.started());
            assertEquals(1, pending.waiting());
            assertTrue(pending.oldestNanos() > 0);
            assertTrue(await(first));
            assertEquals(17, await(second));
            var done = meter.drain();
            assertEquals(1, done.started());
            assertTrue(done.maxWaitNanos() >= pending.oldestNanos());
            assertEquals(0, done.waiting());
            assertEquals(0, done.oldestNanos());
        } finally {
            release.countDown();
        }
    }
}
