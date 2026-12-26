package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionLedger.Cut;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.*;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

class AdmissionConcurrencyTest extends AdmissionFixture {
    private static <T> CompletableFuture<T> race(Executor executor, CyclicBarrier start, Callable<T> command) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                start.await(5, TimeUnit.SECONDS);
                return command.call();
            } catch (Exception failure) {
                throw new CompletionException(failure);
            }
        }, executor);
    }

    private static Reason confirm(AdmissionStore store, AdmissionStore.Session session, Plan plan) {
        try {
            await(store.ready(session, plan));
            return null;
        } catch (CompletionException failure) {
            return assertInstanceOf(Rejected.class, failure.getCause()).reason();
        }
    }

    @Test void twoCaptainsContendForOnePartnerAndOnlyOneTeamCanStart() throws Exception {
        var other = plan(205, C, B);
        try (var store = open(); var threads = Executors.newFixedThreadPool(2)) {
            assertEquals(3, await(store.importCopies(List.of(alice, bob, createCopy(C, item(21), false)))));
            var a = await(store.connect(A));
            var b = await(store.connect(B));
            var c = await(store.connect(C));
            var start = new CyclicBarrier(2);
            var ac = race(threads, start, () -> confirm(store, a, PLAN));
            var cc = race(threads, start, () -> confirm(store, c, other));
            boolean aliceWon = await(ac) == null;
            assertEquals(aliceWon ? null : ALREADY_QUEUED, await(ac));
            assertEquals(aliceWon ? ALREADY_QUEUED : null, await(cc));
            var winner = aliceWon ? PLAN : other;
            var loser = aliceWon ? other : PLAN;
            var captain = aliceWon ? a : c;
            var outside = aliceWon ? c : a;
            await(store.ready(b, winner));
            rejects(ALREADY_QUEUED, store.ready(b, loser));
            var receipt = await(store.commit(captain, winner));
            assertEquals(receipt.raid(), await(store.result(b, winner)).orElseThrow().raid());
            rejects(ALREADY_ACTIVE, store.commit(outside, loser));
            assertInstanceOf(Preparation.class, await(store.view(outside)));
            assertTrue(await(store.result(outside, loser)).isEmpty());
        }
        try (var sql = new AdmissionSql(file)) {
            assertEquals(2, sql.integer("SELECT count(*) FROM participants"));
            assertEquals(1, sql.integer("SELECT count(*) FROM participants WHERE player=?", B));
            assertEquals(1, sql.integer("SELECT count(*) FROM admissions"));
            assertEquals(1, sql.integer("SELECT count(*) FROM items WHERE id=?", BAG.value()));
        }
    }

    @Test void sameCommitFromTwoThreadsReturnsOneReceipt() throws Exception {
        try (var store = open(); var threads = Executors.newFixedThreadPool(2)) {
            seed(store);
            var a = await(store.connect(A));
            var b = await(store.connect(B));
            ready(store, a, b, PLAN);
            var start = new CyclicBarrier(2);
            var first = race(threads, start, () -> await(store.commit(a, PLAN)));
            var second = race(threads, start, () -> await(store.commit(a, PLAN)));
            assertEquals(await(first), await(second));
            assertEquals(await(first), assertAdmitted(store, a, b));
        }
    }

    @Test void fullQueueRejectsImmediatelyAndAcceptedWorkDrainsInOrder() throws Exception {
        var firstMember = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var store = new AdmissionStore(file, catalog, 1, true, cut -> {
            if (cut != Cut.FIRST_MEMBER) return;
            firstMember.countDown();
            try {
                if (!release.await(10, TimeUnit.SECONDS)) throw new IllegalStateException("Unreleased writer");
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        });
        try (store) {
            seed(store);
            var a = await(store.connect(A));
            var b = await(store.connect(B));
            ready(store, a, b, PLAN);
            var first = store.commit(a, PLAN);
            try {
                assertTrue(firstMember.await(5, TimeUnit.SECONDS));
                var queued = store.commit(a, PLAN);
                assertFalse(first.toCompletableFuture().isDone());
                assertFalse(queued.toCompletableFuture().isDone());
                var overload = store.ready(a, plan(206, A, B));
                assertTrue(overload.toCompletableFuture().isDone());
                rejects(QUEUE_FULL, overload);
                release.countDown();
                assertEquals(await(first), await(queued));
            } finally {
                release.countDown();
            }
            assertAdmitted(store, a, b);
        }
        rejects(CLOSED, store.connect(A));
    }

    @Test void aSecondWriterCannotOpenTheSameFile() throws Exception {
        try (var original = open()) {
            seed(original);
            assertThrows(SQLException.class, () -> {
                try (var duplicate = open()) {
                    fail("Second writer was accepted");
                }
            });
            var a = await(original.connect(A));
            var b = await(original.connect(B));
            assertPrepared(original, a, b);
        }
    }

    @Test void disjointTeamsOnTheSameMapGetSeparateGroundAndPrivateResults() throws Exception {
        var dId = id(4);
        var second = plan(206, C, dId);
        try (var store = open()) {
            assertEquals(4, await(store.importCopies(List.of(alice, bob,
                    createCopy(C, item(21), false), createCopy(dId, item(22), false)))));
            var a = await(store.connect(A));
            var b = await(store.connect(B));
            var c = await(store.connect(C));
            var d = await(store.connect(dId));
            ready(store, a, b, PLAN);
            ready(store, c, d, second);
            var left = store.commit(a, PLAN);
            var right = store.commit(c, second);
            assertNotEquals(await(left).raid(), await(right).raid());
            assertNotEquals(await(left).ground(), await(right).ground());
            rejects(FORBIDDEN, store.result(d, PLAN));
            rejects(FORBIDDEN, store.result(a, second));
            assertEquals(await(left), assertAdmitted(store, a, b));
        }
        try (var store = open()) {
            var c = await(store.connect(C));
            var d = await(store.connect(dId));
            var third = assertInstanceOf(InRaid.class, await(store.view(c)));
            var fourth = assertInstanceOf(InRaid.class, await(store.view(d)));
            assertEquals(third.receipt().ground(), fourth.receipt().ground());
            assertTrue(third.carried().entries().isEmpty());
            assertTrue(fourth.carried().entries().isEmpty());
            assertAdmitted(store, await(store.connect(A)), await(store.connect(B)));
        }
    }

    @Test void shutdownDrainsAcceptedCommandsWithoutWaitingForTheReceiver() throws Exception {
        var stop = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        var delivered = new CountDownLatch(1);
        var resume = new CountDownLatch(1);
        var store = new AdmissionStore(file, catalog, 2, true, cut -> {
            if (cut == Cut.BEFORE_COMMIT) {
                stop.countDown();
                waitFor(release);
            }
        });
        CompletionStage<Receipt> replay;
        CompletionStage<Receipt> first;
        try (store) {
            seed(store);
            var a = await(store.connect(A));
            var b = await(store.connect(B));
            ready(store, a, b, PLAN);
            var submitted = store.commit(a, PLAN);
            assertTrue(stop.await(5, TimeUnit.SECONDS));
            first = submitted.thenApply(receipt -> {
                delivered.countDown();
                waitFor(resume);
                return receipt;
            });
            replay = store.commit(a, PLAN);
            release.countDown();
            assertTrue(delivered.await(5, TimeUnit.SECONDS));
        } finally {
            release.countDown();
            resume.countDown();
        }
        assertEquals(await(first), await(replay));
        try (var reopened = open()) {
            assertEquals(await(first), assertAdmitted(reopened, await(reopened.connect(A)), await(reopened.connect(B))));
        }
    }

    private static void waitFor(CountDownLatch signal) {
        try {
            if (!signal.await(8, TimeUnit.SECONDS)) throw new IllegalStateException("No release");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }
}
