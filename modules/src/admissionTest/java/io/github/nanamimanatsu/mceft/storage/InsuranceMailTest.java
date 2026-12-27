package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.storage.Insurance.*;
import io.github.nanamimanatsu.mceft.storage.Scav.Action;
import org.junit.jupiter.api.Test;

import java.util.*;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Insurance.Trader.*;
import static org.junit.jupiter.api.Assertions.*;

class InsuranceMailTest extends InsuranceFixture {
    @Test void offlineRecipientGetsWholeTermFromActualSendAndOneDelivery() throws Exception {
        var d = returned();
        now = d.due() - 1;
        assertEquals(0, await(insurance.deliver()));
        rejects(NOT_READY, insurance.claim(a, claim(d, CELL)));
        await(store.disconnect(a));
        now += 5 * 86400;
        assertEquals(1, await(insurance.deliver()));
        assertEquals(0, await(insurance.deliver()));
        restart();
        var sent = letters().getFirst();
        assertEquals(now, sent.delivered());
        assertEquals(now + 24 * 3600, sent.expires());
        assertEquals(1, draws);
        assertEquals(d.due(), sent.due());
        now = sent.expires();
        assertEquals(State.EXPIRED, letters().getFirst().pieces().getFirst().state());
        rejects(EXPIRED, insurance.claim(a, claim(sent, CELL)));
        restart();
        assertEquals(0, await(insurance.deliver()));
        rejects(EXPIRED, insurance.claim(a, claim(sent, CELL)));
    }

    @Test void mailboxAndReceiptBelongOnlyToOriginalPlayer() throws Exception {
        var d = ready();
        assertTrue(await(insurance.inbox(b)).isEmpty());
        var one = claim(d, BAG);
        rejects(FORBIDDEN, insurance.claim(b, one));
        rejects(VERSION_CHANGED, insurance.claim(a, claim(d, BAG, NESTED)));
        assertTrue(await(scavs.pending(a)).isEmpty());
        var response = await(insurance.claim(a, one));
        rejects(FORBIDDEN, insurance.claim(b, one));
        rejects(REQUEST_CONFLICT, insurance.claim(a, new Claim(one.request(), d.batch(), List.of(CELL))));
        assertEquals(1, response.overflow());
        assertEquals(List.of(BAG), panel().tray().entries().stream().map(e -> e.item().id()).toList());
        assertTrue(panel().remaining().entries().isEmpty());
        assertTrue(await(scavs.pending(b)).isEmpty());
    }

    @Test void traySurvivesRestartExpiryAndOneConfirmedDiscard() throws Exception {
        var d = ready();
        now = d.expires() - 1;
        var ticket = claim(d, CELL);
        var first = insurance.claim(a, ticket);
        var second = insurance.claim(a, claim(d, CELL));
        var result = await(first);
        rejects(TRANSFER_REQUIRED, second);
        assertEquals(1, result.overflow());
        assertFalse(result.done());
        now += 100;
        restart();
        assertEquals(result, await(insurance.claim(a, ticket)));
        assertEquals(72, find(panel().tray(), CELL).item().chargePercent().orElseThrow());
        assertTrue(panel().sorting());
        rejects(TRANSFER_REQUIRED, store.view(a));
        rejects(TRANSFER_REQUIRED, scavs.match(a, id(784), MAP));
        guest = ticket.request();
        rejects(CONFIRM_REQUIRED, scavs.apply(a, command(Action.DESTROY_TRAY, CELL), null));
        assertTrue(confirm(Action.DESTROY_TRAY, CELL).done());
        assertEquals(List.of(new Piece(BAG, State.EXPIRED), new Piece(CELL, State.CLAIMED)), letters().getFirst().pieces());
        assertEquals(result, await(insurance.claim(a, ticket)));
        assertTrue(await(scavs.pending(a)).isEmpty());
        assertEquals(0, await(scavs.balance(a)));
    }

    @Test void partialCollectionSortingAndLateRetriesDoNotDuplicateTheCell() throws Exception {
        insure = List.of(BAG, CELL, NESTED);
        var d = ready();
        var ticket = claim(d, CELL, NESTED);
        var receipt = await(insurance.claim(a, ticket));
        guest = ticket.request();
        apply(Action.MAKE_ROOM, HOME);
        rejects(NO_ROOM, scavs.apply(a, command(Action.STORE_TRAY, CELL), null));
        apply(Action.STORE_TRAY, NESTED);
        confirm(Action.DESTROY_TRAY, HOME, CELL);
        restart();
        assertEquals(NESTED, find(home(a).stash(), NESTED).item().id());
        assertEquals(1, home(a).stash().entries().size());
        assertEquals(receipt, await(insurance.claim(a, ticket)));
        rejects(VERSION_CHANGED, insurance.claim(a, claim(d, CELL)));
        var next = claim(d, BAG);
        guest = next.request();
        assertEquals(1, await(insurance.claim(a, next)).overflow());
        assertEquals(1, panel().tray().entries().size());
        confirm(Action.DESTROY_TRAY, BAG);
        assertEquals(1, home(a).stash().entries().size());
        assertTrue(letters().getFirst().pieces().stream().allMatch(p -> p.state() == State.CLAIMED));
    }

    @Test void oneInsuredBatteryCanReturnWithoutItsBag() throws Exception {
        insure = List.of(CELL);
        trader = PRAPOR;
        var d = ready();
        assertEquals(12 * 3600, d.due() - d.sealed());
        assertEquals(168 * 3600, d.expires() - d.delivered());
        assertEquals(List.of(new Piece(CELL, State.READY)), d.pieces());
        await(insurance.claim(a, claim(d, CELL)));
        assertEquals(1, panel().tray().entries().size());
        assertEquals(72, find(panel().tray(), CELL).item().chargePercent().orElseThrow());
    }

    @Test void allInsuredPiecesAreIndependentOriginals() throws Exception {
        insure = List.of(BAG, CELL, RIG, FLASK, NESTED);
        trader = THERAPIST;
        var d = ready();
        assertEquals(6 * 3600, d.due() - d.sealed());
        assertEquals(240 * 3600, d.expires() - d.delivered());
        var ticket = new Claim(id(950), d.batch(), insure);
        assertEquals(5, await(insurance.claim(a, ticket)).overflow());
        restart();
        var tray = panel().tray();
        assertEquals(5, tray.entries().size());
        assertTrue(tray.entries().stream().allMatch(e -> e.placement().parent().equals(tray.id())));
        assertEquals(72, find(tray, CELL).item().chargePercent().orElseThrow());
        assertEquals(92, find(tray, FLASK).item().durability());
    }
}
