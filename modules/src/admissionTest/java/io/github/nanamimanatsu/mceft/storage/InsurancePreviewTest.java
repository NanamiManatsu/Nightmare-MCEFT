package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.ItemInstance;
import io.github.nanamimanatsu.mceft.storage.Insurance.*;
import org.junit.jupiter.api.Test;

import java.util.List;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Scav.Action.*;
import static org.junit.jupiter.api.Assertions.*;

class InsurancePreviewTest extends InsuranceFixture {
    private Letter letter() {
        var box = await(insurance.mailbox(a));
        assertEquals(now, box.now());
        assertEquals(1, box.letters().size());
        return box.letters().getFirst();
    }

    @Test void onlyDeliveredUnclaimedOriginalsAreDescribedToTheirOwner() throws Exception {
        var batch = returned();
        var command = claim(batch, CELL);
        assertTrue(await(insurance.mailbox(a)).letters().isEmpty());
        rejects(NOT_READY, insurance.preview(a, command));
        now = batch.due();
        assertEquals(1, await(insurance.deliver()));
        var before = letter();
        assertEquals(now, before.delivered());
        assertEquals(0, before.claimed() + before.expired());
        assertEquals(List.of(BAG, CELL), before.ready().stream().map(ItemInstance::id).toList());
        assertEquals(72, before.ready().getLast().chargePercent().orElseThrow());
        assertTrue(await(insurance.mailbox(b)).letters().isEmpty());
        rejects(FORBIDDEN, insurance.preview(b, command));
        rejects(VERSION_CHANGED, insurance.preview(a, claim(batch, CELL, RIG)));
        var estimate = await(insurance.preview(a, command));
        assertEquals(0, estimate.stored());
        assertEquals(1, estimate.overflow());
        assertEquals(before, letter());
        assertTrue(await(scavs.pending(a)).isEmpty());
        rejects(FORBIDDEN, insurance.confirm(b, estimate));
        rejects(VERSION_CHANGED, insurance.confirm(a,
                new Estimate(command, estimate.stashVersion() + 1, 0, 1)));
        rejects(VERSION_CHANGED, insurance.confirm(a,
                new Estimate(command, estimate.stashVersion(), 1, 0)));
        assertEquals(before, letter());
    }

    @Test void claimRevalidatesTimeAndTheWholeSelectionWithoutExtendingTheDeadline() throws Exception {
        var batch = ready();
        now = batch.expires() - 1;
        var offer = await(insurance.preview(a, claim(batch, BAG, CELL)));
        assertEquals(2, offer.overflow());
        now++;
        rejects(EXPIRED, insurance.confirm(a, offer));
        assertTrue(await(scavs.pending(a)).isEmpty());
        var after = letter();
        assertEquals(now, after.expires());
        assertEquals(2, after.expired());
        assertEquals(0, after.claimed());
        assertTrue(after.ready().isEmpty());
    }

    @Test void duplicateAndCompetingConfirmationsCannotMintOrExposeASecondCopy() throws Exception {
        var batch = ready();
        var first = await(insurance.preview(a, claim(batch, CELL)));
        var second = await(insurance.preview(a, claim(batch, BAG, CELL)));
        var success = insurance.confirm(a, first);
        var competing = insurance.confirm(a, second);
        var receipt = await(success);
        assertEquals(receipt, await(insurance.confirm(a, first)));
        rejects(TRANSFER_REQUIRED, competing);
        rejects(TRANSFER_REQUIRED, insurance.mailbox(a));
        assertTrue(panel().fromMail());
        assertTrue(panel().remaining().entries().isEmpty());
        now = batch.expires() - 1;
        restart();
        assertTrue(panel().fromMail());
        guest = first.claim().request();
        confirm(DESTROY_TRAY, CELL);
        assertEquals(1, letter().claimed());
        assertEquals(List.of(BAG), letter().ready().stream().map(ItemInstance::id).toList());
        rejects(VERSION_CHANGED, insurance.confirm(a, second));
        assertTrue(await(scavs.pending(a)).isEmpty());
        now++;
        assertEquals(receipt, await(insurance.confirm(a, first)));
        assertEquals(1, letter().expired());
        assertEquals(1, letter().claimed());
    }

    @Test void previewUsesFreedGridAndDoesNotCountTheSameSlotTwice() throws Exception {
        insure = List.of(BAG, CELL, NESTED);
        var batch = ready();
        var offer = await(insurance.preview(a, claim(batch, NESTED, BAG)));
        assertEquals(2, offer.overflow());
        var first = await(insurance.preview(a, claim(batch, CELL)));
        guest = first.claim().request();
        await(insurance.confirm(a, first));
        apply(MAKE_ROOM, HOME);
        confirm(DESTROY_TRAY, HOME, CELL);
        rejects(VERSION_CHANGED, insurance.confirm(a, offer));
        var refreshed = await(insurance.preview(a, offer.claim()));
        assertEquals(1, refreshed.stored());
        assertEquals(1, refreshed.overflow());
        var result = await(insurance.confirm(a, refreshed));
        assertEquals(1, result.moved());
        assertEquals(1, result.overflow());
        assertEquals(NESTED, panel().stash().entries().getFirst().item().id());
        assertEquals(BAG, panel().tray().entries().getFirst().item().id());
    }

    @Test void twoTradersInOneRaidKeepTheirOwnDeadlines() throws Exception {
        prepare();
        cover(Trader.THERAPIST, List.of(BAG));
        cover(Trader.JAEGER, List.of(CELL));
        launch();
        run = await(fields.sample(run.stamp(), actor(0), HALL, 20));
        time(END);
        now += 86400;
        assertEquals(2, await(insurance.deliver()));
        var list = await(insurance.mailbox(a)).letters();
        assertEquals(List.of(Trader.JAEGER, Trader.THERAPIST), list.stream().map(Letter::trader).toList());
        assertEquals(CELL, list.getFirst().ready().getFirst().id());
        assertEquals(BAG, list.getLast().ready().getFirst().id());
        now = list.getFirst().expires();
        var later = await(insurance.mailbox(a)).letters();
        assertEquals(1, later.getFirst().expired());
        assertEquals(list.getLast(), later.getLast());
    }
}
