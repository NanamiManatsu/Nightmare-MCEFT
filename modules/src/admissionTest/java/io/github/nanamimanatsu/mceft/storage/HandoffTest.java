package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.domain.*;
import io.github.nanamimanatsu.mceft.storage.Admission.Member;
import io.github.nanamimanatsu.mceft.storage.Admission.Plan;
import io.github.nanamimanatsu.mceft.storage.Admission.Shift;
import io.github.nanamimanatsu.mceft.storage.Scav.*;
import org.junit.jupiter.api.Test;

import java.util.*;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Scav.Action.*;
import static org.junit.jupiter.api.Assertions.*;

class HandoffTest extends ScavFixture {
    @Test void forcedTrayPrecedesSaleOrAnotherRaidAcrossReconnectAndFieldReuse() throws Exception {
        handoff(true);
        var left = atGrid(panel().remaining(), "left");
        var select = command(TRANSFER, left, BAG);
        var first = await(scavs.apply(a, select, null));
        assertEquals(0, first.moved());
        assertEquals(2, first.overflow());
        assertFalse(first.done());
        assertEquals(first, await(scavs.apply(a, select, null)));
        time(END);
        var cleaning = await(fields.beginCleanup(run.stamp()));
        await(fields.finishCleanup(cleaning.stamp(), true));
        restart();
        assertEquals(6, panel().tray().entries().size());
        assertEquals(3, panel().remaining().entries().size());
        assertEquals(72, find(panel().tray(), CELL).item().chargePercent().orElseThrow());
        rejects(SORT_REQUIRED, scavs.preview(a, command(SELL_REST)));
        rejects(SORT_REQUIRED, scavs.apply(a, command(TRANSFER, atGrid(panel().remaining(), "right")), null));
        rejects(TRANSFER_REQUIRED, store.view(a));
        rejects(TRANSFER_REQUIRED, store.ready(a, new Plan(id(521), MAP, Shift.FIRST, new Member(A, 9), new Member(B, 9))));
        rejects(NO_ROOM, scavs.apply(a, command(STORE_TRAY, left), null));
        assertEquals(1, panel().revision());

        apply(MAKE_ROOM, HOME);
        assertTrue(panel().stash().entries().isEmpty());
        var two = command(STORE_TRAY, left, BAG);
        rejects(NO_ROOM, scavs.apply(a, two, null)); // The first would fit, but the whole request rolls back.
        assertTrue(panel().stash().entries().isEmpty());
        assertNotNull(find(panel().tray(), left));
        apply(STORE_TRAY, left);
        assertEquals(1, panel().stash().entries().size());
        assertNotNull(find(panel().stash(), left));
        confirm(DESTROY_TRAY, HOME, BAG);
        assertFalse(panel().sorting());
        var sell = command(SELL_REST);
        var quote = await(scavs.preview(a, sell));
        assertEquals(3, quote.instances());
        assertEquals(3, quote.proceeds());
        var result = await(scavs.apply(a, sell, quote.token()));
        assertTrue(result.done());
        assertEquals(3, result.proceeds());
        assertEquals(result, await(scavs.apply(a, sell, null)));
        assertFalse(await(scavs.pending(a)).isPresent());
        assertEquals(0, await(scavs.balance(a)));
        assertEquals(1, home(a).stash().entries().size());
        assertNotNull(find(home(a).stash(), left));
        assertEquals(2, home(a).equipment().entries().size());
        assertTrue(await(scavs.payment(a, guest)).isPresent());
        assertEquals(72 * 3600, await(scavs.payment(a, guest)).orElseThrow().expiresSeconds() - NOW);
        now += 72 * 3600 - 1;
        var money = await(scavs.claim(a, guest));
        assertEquals(3, await(scavs.balance(a)));
        now += 2;
        restart();
        assertEquals(money, await(scavs.claim(a, guest)));
        assertEquals(3, await(scavs.balance(a)));
        assertEquals(0, await(scavs.balance(b)));
        rejects(FORBIDDEN, scavs.claim(b, guest));
        assertEquals(first, await(scavs.apply(a, select, null)));
    }

    @Test void oneFreeCellDistributesABatchAndOnlyTheRemainingSubtreeCanBeSold() throws Exception {
        var profile = alice.profile;
        var stash = alice.inventory.root(profile.stashId());
        var inventory = new InventorySnapshot(List.of(profile), List.of(), List.of(stash),
                alice.inventory.items().values().stream().filter(i -> !i.id().equals(HOME)).toList(),
                alice.inventory.placements().values().stream().filter(p -> !p.item().equals(HOME)).toList());
        var path = dir.resolve("free-cell");
        try (var db = RaidStore.create(path, inventory)) {
            assertEquals(7, db.snapshot().items().size());
        }
        alice = PreparationCopy.read(path, A, Set.of());
        handoff(false);
        var first = atGrid(panel().remaining(), "left");
        var second = atGrid(panel().remaining(), "right");
        var mixed = apply(TRANSFER, first, second);
        assertEquals(1, mixed.moved());
        assertEquals(1, mixed.overflow());
        restart();
        assertEquals(1, panel().tray().entries().size());
        assertNotNull(find(panel().stash(), first));
        assertNotNull(find(panel().tray(), second));
        confirm(DESTROY_TRAY, second);
        assertEquals(2, confirm(SELL_REST).proceeds());
        assertEquals(1, home(a).stash().entries().size());
        assertNotNull(find(home(a).stash(), first));
        now += 72 * 3600;
        rejects(EXPIRED, scavs.claim(a, guest));
        assertEquals(0, await(scavs.balance(a)));
    }

    @Test void cancellingAnOfferOrLosingTheConnectionCannotDestroyAnything() throws Exception {
        handoff(false);
        var whole = command(DESTROY_REST);
        var offer = await(scavs.preview(a, whole));
        assertEquals(4, offer.instances());
        await(scavs.cancel(a, offer.token()));
        rejects(CONFIRM_REQUIRED, scavs.apply(a, whole, offer.token()));
        assertEquals(4, panel().remaining().entries().size());
        offer = await(scavs.preview(a, whole));
        var old = a;
        a = await(store.connect(A));
        rejects(STALE_CONNECTION, scavs.apply(old, whole, offer.token()));
        rejects(CONFIRM_REQUIRED, scavs.apply(a, whole, offer.token()));
        offer = await(scavs.preview(a, whole));
        restart();
        rejects(CONFIRM_REQUIRED, scavs.apply(a, whole, offer.token()));
        rejects(FORBIDDEN, scavs.preview(b, whole));
        var right = atGrid(panel().remaining(), "right");
        var sell = command(SELL_REST);
        var quote = await(scavs.preview(a, sell));
        rejects(CONFIRM_REQUIRED, scavs.apply(a, whole, quote.token()));
        var moved = apply(TRANSFER, right);
        assertEquals(1, moved.overflow());
        rejects(CONFIRM_REQUIRED, scavs.apply(a, sell, quote.token()));
        confirm(DESTROY_TRAY, right);
        rejects(VERSION_CHANGED, scavs.preview(a, whole));
        var answer = confirm(DESTROY_REST);
        assertTrue(answer.done());
        assertEquals(0, answer.proceeds());
        assertTrue(await(scavs.pending(a)).isEmpty());
        assertTrue(await(scavs.payment(a, guest)).isEmpty());
        assertEquals(1, home(a).stash().entries().size());
    }

    @Test void overlappingSelectionsForgedOwnersAndRequestReuseCannotDuplicateItems() throws Exception {
        handoff(true);
        var left = atGrid(panel().remaining(), "left");
        var right = atGrid(panel().remaining(), "right");
        rejects(FORBIDDEN, scavs.apply(a, command(TRANSFER, BAG, CELL), null));
        var c = command(TRANSFER, left);
        rejects(FORBIDDEN, scavs.apply(b, c, null));
        rejects(FORBIDDEN, scavs.apply(a, command(TRANSFER, HOME), null));
        assertThrows(IllegalArgumentException.class, () -> command(TRANSFER, left, left));
        var other = command(TRANSFER, right);
        var result = await(scavs.apply(a, c, null));
        rejects(VERSION_CHANGED, scavs.apply(a, other, null));
        rejects(REQUEST_CONFLICT, scavs.apply(a, new Command(c.request(), guest, 0, TRANSFER, List.of(right)), null));
        rejects(FORBIDDEN, scavs.apply(b, c, null));
        assertEquals(1, panel().tray().entries().size());
        assertEquals(8, panel().remaining().entries().size());
        assertEquals(result, await(scavs.apply(a, c, null)));
        var preview = await(scavs.preview(a, command(DESTROY_TRAY, left)));
        assertEquals(1, preview.instances());
        await(scavs.cancel(a, preview.token()));
        assertTrue(panel().sorting());
    }

    @Test void aSaleAndAnOverlappingTransferHaveOneDecision() throws Exception {
        handoff(false);
        var sell = command(SELL_REST);
        var select = command(TRANSFER, atGrid(panel().remaining(), "left"));
        var offer = await(scavs.preview(a, sell));
        var sold = scavs.apply(a, sell, offer.token());
        var late = scavs.apply(a, select, null);
        assertEquals(4, await(sold).proceeds());
        rejects(VERSION_CHANGED, late);
        assertTrue(await(scavs.pending(a)).isEmpty());
        var first = scavs.claim(a, guest);
        var second = scavs.claim(a, guest);
        assertEquals(await(first), await(second));
        assertEquals(4, await(scavs.balance(a)));
    }
}
