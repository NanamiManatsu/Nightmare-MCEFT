package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.InventorySnapshot;
import io.github.nanamimanatsu.mceft.domain.ItemInstance;
import io.github.nanamimanatsu.mceft.domain.Placement;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.OptionalInt;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

class AdmissionStoreTest extends AdmissionFixture {
    @Test void twoPersonalFilesBecomeOneRaidWithoutCopyingTheTree() throws Exception {
        byte[] beforeA = bytes(A);
        byte[] beforeB = bytes(B);
        Session old;
        Receipt original;
        try (var store = open()) {
            seed(store);
            assertEquals(0, await(store.importCopies(List.of(alice, bob))));
            old = await(store.connect(A));
            var b = await(store.connect(B));
            assertPrepared(store, old, b);
            assertTrue(await(store.result(old, PLAN)).isEmpty());
            await(store.ready(old, PLAN));
            rejects(NOT_READY, store.commit(old, PLAN));
            assertPrepared(store, old, b);
            await(store.ready(b, PLAN));
            original = await(store.commit(old, PLAN));
            assertEquals(original, assertAdmitted(store, old, b));
            assertEquals(original, await(store.commit(old, PLAN)));
            rejects(ALREADY_ACTIVE, store.cancel(b, PLAN));
            rejects(ALREADY_ACTIVE, store.commit(old, plan(202, A, B)));
            rejects(REQUEST_CONFLICT, store.commit(old, new Plan(PLAN.request(), "test:other", PLAN.shift(),
                    PLAN.leader(), PLAN.partner())));
        }
        try (var store = open()) {
            assertEquals(0, await(store.importCopies(List.of(bob, alice))));
            var a = await(store.connect(A));
            var b = await(store.connect(B));
            rejects(STALE_CONNECTION, store.commit(old, PLAN));
            assertEquals(original, await(store.commit(a, PLAN)));
            assertEquals(original, assertAdmitted(store, a, b));
        }
        assertArrayEquals(beforeA, bytes(A));
        assertArrayEquals(beforeB, bytes(B));
    }

    @Test void cancellingOneMemberIsDurableAndASecondAttemptNeedsTwoNewConfirmations() throws Exception {
        var cancelled = plan(200, A, B);
        try (var store = open()) {
            seed(store);
            var a = await(store.connect(A));
            var b = await(store.connect(B));
            ready(store, a, b, cancelled);
            await(store.cancel(b, cancelled));
            await(store.cancel(a, cancelled));
            rejects(CANCELLED, store.commit(a, cancelled));
            assertPrepared(store, a, b);
        }
        try (var store = open()) {
            var a = await(store.connect(A));
            var b = await(store.connect(B));
            rejects(CANCELLED, store.ready(b, cancelled));
            rejects(REQUEST_CONFLICT, store.cancel(b, plan(200, B, A)));
            assertPrepared(store, a, b);
            await(store.ready(b, PLAN));
            rejects(NOT_READY, store.commit(a, PLAN));
            await(store.ready(a, PLAN));
            assertEquals(await(store.commit(a, PLAN)), assertAdmitted(store, a, b));
        }
    }

    @Test void disconnectAndReplacementInvalidatePriorControlButNeverUndoAnAdmission() throws Exception {
        try (var store = open()) {
            seed(store);
            var a = await(store.connect(A));
            var old = await(store.connect(B));
            ready(store, a, old, PLAN);
            await(store.disconnect(old));
            rejects(NOT_READY, store.commit(a, PLAN));
            var b = await(store.connect(B));
            rejects(STALE_CONNECTION, store.disconnect(old));
            rejects(STALE_CONNECTION, store.view(old));
            assertPrepared(store, a, b);
            await(store.ready(b, PLAN));
            rejects(NOT_READY, store.commit(a, PLAN));
            await(store.ready(a, PLAN));
            var replacement = await(store.connect(A));
            rejects(STALE_CONNECTION, store.commit(a, PLAN));
            rejects(NOT_READY, store.commit(replacement, PLAN));
            ready(store, replacement, b, PLAN);
            var receipt = await(store.commit(replacement, PLAN));
            await(store.disconnect(replacement));
            var next = await(store.connect(A));
            rejects(STALE_CONNECTION, store.result(replacement, PLAN));
            assertEquals(receipt, assertAdmitted(store, next, b));
        }
    }

    @Test void wrongActorOrReusedIdentifierCannotChangeTheRosterOrRevealTheResult() throws Exception {
        assertThrows(IllegalArgumentException.class, () -> plan(201, A, A));
        try (var store = open()) {
            seed(store);
            rejects(UNKNOWN_PLAYER, store.connect(C));
            var third = createCopy(C, item(21), false);
            assertEquals(1, await(store.importCopies(List.of(third))));
            var a = await(store.connect(A));
            var b = await(store.connect(B));
            var c = await(store.connect(C));
            await(store.ready(a, PLAN));
            rejects(FORBIDDEN, store.cancel(c, PLAN));
            rejects(FORBIDDEN, store.ready(c, PLAN));
            rejects(REQUEST_CONFLICT, store.ready(c, plan(201, A, C)));
            rejects(REQUEST_CONFLICT, store.ready(b, new Plan(PLAN.request(), PLAN.map(), Shift.SECOND,
                    PLAN.leader(), PLAN.partner())));
            await(store.ready(b, PLAN));
            rejects(FORBIDDEN, store.commit(b, PLAN));
            await(store.commit(a, PLAN));
            rejects(FORBIDDEN, store.result(c, PLAN));
            rejects(REQUEST_CONFLICT, store.result(c, plan(201, C, B)));
            rejects(ALREADY_ACTIVE, store.ready(c, plan(202, C, A)));
            rejects(ALREADY_ACTIVE, store.commit(c, plan(202, C, A)));
            var lobby = assertInstanceOf(Preparation.class, await(store.view(c)));
            assertTrue(lobby.equipment().entries().isEmpty());
            assertEquals(List.of(item(21)), lobby.stash().entries().stream().map(e -> e.item().id()).toList());
            assertAdmitted(store, a, b);
        }
    }

    @Test void stalePartnerVersionCannotSpendTheOtherPlayersGear() throws Exception {
        var stale = new Plan(id(203), PLAN.map(), Shift.FIRST, PLAN.leader(), new Member(B, 6));
        try (var store = open()) {
            seed(store);
            var a = await(store.connect(A));
            var b = await(store.connect(B));
            rejects(VERSION_CHANGED, store.ready(a, stale));
            rejects(VERSION_CHANGED, store.commit(a, stale));
            assertPrepared(store, a, b);
            ready(store, a, b, PLAN);
            await(store.commit(a, PLAN));
            assertAdmitted(store, a, b);
        }
    }

    @Test void admissionRechecksBothVersionsInsideTheTransaction() throws Exception {
        try (var sql = new AdmissionSql(file, true)) {
            var ledger = new AdmissionLedger(sql, catalog, ignored -> {});
            ledger.importCopies(List.of(alice, bob));
            ledger.requireAvailable(PLAN);
            // A server-side correction after both players loaded invalidates their old plan.
            assertEquals(1, sql.update("""
                    UPDATE roots SET version=8 WHERE id=(SELECT equipment FROM profiles WHERE player=?)
                    """, B));
            assertEquals(VERSION_CHANGED, assertThrows(Rejected.class, () -> ledger.admit(PLAN)).reason());
            assertEquals(0, sql.integer("SELECT count(*) FROM admissions"));
            assertEquals(0, sql.integer("SELECT count(*) FROM participants"));
            assertEquals(4, sql.integer("SELECT count(*) FROM roots"));
            assertEquals(6, sql.integer("SELECT sum(found) FROM items"));
            var changed = new Plan(id(204), PLAN.map(), Shift.FIRST, PLAN.leader(), new Member(B, 8));
            assertEquals(changed.request(), ledger.admit(changed).request());
        }
    }

    @Test void aWriteErrorAfterTheFirstMemberAllowsANewConfirmationInTheSameProcess() throws Exception {
        var first = new AtomicBoolean(true);
        try (var store = new AdmissionStore(file, catalog, 4, true, cut -> {
            if (cut == AdmissionLedger.Cut.FIRST_MEMBER && first.getAndSet(false)) {
                throw new IllegalStateException("Synthetic transaction failure");
            }
        })) {
            seed(store);
            var a = await(store.connect(A));
            var b = await(store.connect(B));
            rejects(NOT_READY, store.cancel(b, PLAN));
            ready(store, a, b, PLAN);
            assertInstanceOf(IllegalStateException.class, failure(store.commit(a, PLAN)));
            assertTrue(await(store.result(b, PLAN)).isEmpty());
            rejects(NOT_READY, store.commit(a, PLAN));
            assertPrepared(store, a, b);
            ready(store, a, b, PLAN);
            assertEquals(await(store.commit(a, PLAN)), assertAdmitted(store, a, b));
        }
    }

    @Test void aLateCancelCanNeverUndoTheCommitAheadOfIt() throws Exception {
        try (var store = open()) {
            seed(store);
            var a = await(store.connect(A));
            var b = await(store.connect(B));
            ready(store, a, b, PLAN);
            var submitted = store.commit(a, PLAN);
            var cancellation = store.cancel(b, PLAN);
            rejects(ALREADY_ACTIVE, cancellation);
            assertEquals(await(submitted), assertAdmitted(store, a, b));
        }
    }

    @Test void aQueuedCancelTakesPrecedenceOverTheCommitBehindIt() throws Exception {
        try (var store = open()) {
            seed(store);
            var a = await(store.connect(A));
            var b = await(store.connect(B));
            ready(store, a, b, PLAN);
            var cancellation = store.cancel(b, PLAN);
            var submitted = store.commit(a, PLAN);
            await(cancellation);
            rejects(CANCELLED, submitted);
            assertPrepared(store, a, b);
        }
    }

    @Test void sameTemplateDifferentBatteriesStayWithTheirOwnBackpacksEvenWithReversedOrder() throws Exception {
        var otherBag = item(41);
        var otherCell = item(42);
        var old = bob.inventory;
        var stash = old.placementOf(AWAY);
        var battery = new ItemInstance(otherCell,
                alice.inventory.item(CELL).template(), 1, OptionalInt.of(31), 8);
        var second = new InventorySnapshot(old.profiles(), List.of(),
                old.roots().values(), List.of(old.item(AWAY), instance(otherBag, "canvas_pack"), battery),
                List.of(stash, new Placement(otherBag, bob.profile.stashId(), new Placement.Slot("bag")),
                        new Placement(otherCell, otherBag, grid("side", 0))));
        new SnapshotFile(path(B), () -> {}).write(second, List.of());
        bob = PreparationCopy.read(path(B), B, Set.of(AWAY, otherCell));
        var reverse = plan(210, B, A);
        try (var store = open()) {
            seed(store);
            var a = await(store.connect(A));
            var b = await(store.connect(B));
            ready(store, a, b, reverse);
            assertEquals(await(store.commit(b, reverse)), await(store.result(b, reverse)).orElseThrow());
        }
        try (var store = open()) {
            var a = assertInstanceOf(InRaid.class, await(store.view(await(store.connect(A)))));
            var b = assertInstanceOf(InRaid.class, await(store.view(await(store.connect(B)))));
            assertEquals(a.receipt().raid(), b.receipt().raid());
            assertEquals(7, a.carried().entries().size());
            assertEquals(2, b.carried().entries().size());
            assertEquals(72, find(a.carried(), CELL).item().chargePercent().orElseThrow());
            assertEquals(31, find(b.carried(), otherCell).item().chargePercent().orElseThrow());
            assertEquals(otherBag, find(b.carried(), otherCell).placement().parent());
            assertEquals(9, find(b.carried(), otherCell).item().version());
            assertFalse(find(b.carried(), otherCell).foundInRaid());
            assertFalse(a.carried().entries().stream().anyMatch(e -> second.items().containsKey(e.item().id())));
            assertFalse(b.carried().entries().stream().anyMatch(e -> alice.inventory.items().containsKey(e.item().id())));
        }
    }
}
