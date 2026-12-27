package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.storage.Insurance.*;
import io.github.nanamimanatsu.mceft.storage.Scav.Action;
import org.junit.jupiter.api.Test;

import java.util.*;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Insurance.Trader.*;
import static org.junit.jupiter.api.Assertions.*;

class InsuranceFateTest extends InsuranceFixture {
    @Test void deathWaitsForEndAndOnlySelectedPiecesEnterOneBatch() throws Exception {
        insure = List.of(BAG, CELL, SAFE, IN_SAFE);
        death();
        now += 900;
        assertTrue(letters().isEmpty());
        assertEquals(0, draws);
        restart();
        time(END);
        var d = letters().getFirst();
        assertEquals(List.of(new Piece(BAG, State.SEARCHING), new Piece(CELL, State.SEARCHING)), d.pieces());
        assertEquals(now, d.sealed());
        assertEquals(now + 3600, d.due());
        assertEquals(1, draws);
        assertFalse(find(home(a).equipment(), IN_SAFE).foundInRaid());
        restart();
        assertEquals(List.of(d), letters());
        assertEquals(1, draws);
    }

    @Test void noReturnMapExcludesCorpseAndShowsRuleBeforeCharging() throws Exception {
        allowed = false;
        death();
        time(END);
        restart();
        assertTrue(letters().isEmpty());
        assertEquals(0, draws);
    }

    @Test void deliberatelyDroppedBeforeMissingReturnsAndSecurityDoesNot() throws Exception {
        insure = List.of(BAG, SAFE, IN_SAFE);
        drop();
        time(END);
        assertEquals(List.of(new Piece(BAG, State.SEARCHING)), letters().getFirst().pieces());
        assertEquals(2, home(a).equipment().entries().size());
        assertEquals(Settlement.Grade.MISSING, read(a, actor(0)).grade());
    }

    @Test void missingWithBagAndLateDropGiveNoReturn() throws Exception {
        enter();
        var late = dropA();
        time(END);
        assertInstanceOf(Admission.Rejected.class, failure(loot.move(a, actor(0), late)));
        assertTrue(letters().isEmpty());
    }

    @Test void droppedAndPickedUpAgainBeforeMissingRemainsLost() throws Exception {
        drop();
        await(loot.move(a, actor(0), takeA()));
        time(END);
        restart();
        assertTrue(letters().isEmpty());
    }

    @Test void differentPmcLeavingWithTheActualPackCancelsEveryReturn() throws Exception {
        death();
        recoverB();
        at(b, EXIT);
        time(16_000);
        assertEquals(72, find(home(b).equipment(), CELL).item().chargePercent().orElseThrow());
        time(END);
        restart();
        assertTrue(letters().isEmpty());
        assertTrue(await(insurance.inbox(b)).isEmpty());
        assertEquals(72, find(home(b).equipment(), CELL).item().chargePercent().orElseThrow());
    }

    @Test void theNextPmcMayReinsureThePackEvenBeforeTheFirstFieldHasSealed() throws Exception {
        death();
        recoverB();
        at(b, EXIT);
        time(16_000);
        var old = run;
        await(insurance.setup(B, FUNDING, 4, true));
        var fresh = await(insurance.quote(b, PRAPOR, List.of(BAG)));
        assertEquals(3312, fresh.total());
        await(insurance.buy(b, id(991), fresh));
        var plan = new Admission.Plan(id(1111), MAP, Admission.Shift.FIRST,
                new Admission.Member(A, 9), new Admission.Member(B, 9));
        ready(store, a, b, plan);
        run = start(new Team(a, b, plan));
        key = run.key();
        assertNotEquals(old.key().dimension(), key.dimension());
        at(b, HALL);
        run = await(fields.sample(run.stamp(), actor(1), HALL, 20));
        time(END);
        await(fields.advance(old.stamp(), END));
        restart();
        assertTrue(letters().isEmpty());
        var batch = await(insurance.inbox(b)).getFirst();
        assertEquals(key.raid(), batch.raid());
        assertEquals(List.of(new Piece(BAG, State.SEARCHING)), batch.pieces());
        assertEquals(1, draws);
    }

    @Test void secondDropByOtherPlayerReturnsToOriginalOnly() throws Exception {
        death();
        recoverB();
        await(loot.move(b, actor(1), new Loot.Move(id(954), key, Loot.Direction.DROP, BAG, 3, 2, 2)));
        time(END);
        assertEquals(2, letters().getFirst().pieces().size());
        assertTrue(await(insurance.inbox(b)).isEmpty());
    }

    @Test void scavTransferAndEvenLaterSaleCannotProduceSecondPack() throws Exception {
        handoff(true);
        time(END);
        restart();
        rejects(TRANSFER_REQUIRED, insurance.inbox(a));
        assertEquals(72, find(panel().remaining(), CELL).item().chargePercent().orElseThrow());
        confirm(Action.SELL_REST);
        assertTrue(letters().isEmpty());
        assertEquals(0, draws);
    }

    @Test void ownScavDropsInsteadAndOriginIsStillCovered() throws Exception {
        death();
        join();
        take();
        await(loot.move(a, guest, new Loot.Move(id(954), key, Loot.Direction.DROP, BAG, 3, 2, 2)));
        extract();
        confirm(Action.DESTROY_REST);
        time(END);
        assertEquals(2, letters().getFirst().pieces().size());
        assertEquals(1, draws);
    }

    @Test void completedBurialByOwnerWinsOverLaterDeathAndSurvivesRetry() throws Exception {
        enter();
        var task = new Burial(id(656), run.stamp(), actor(0), BAG, 1, CONTENTS);
        assertEquals(task.event(), await(insurance.completedTask(task)));
        assertEquals(2, carried(a).entries().size());
        run = await(fields.sample(run.stamp(), actor(0), HALL, 20));
        time(END);
        restart();
        assertEquals(task.event(), await(insurance.completedTask(task)));
        rejects(REQUEST_CONFLICT, insurance.completedTask(new Burial(task.event(), run.stamp(), actor(1), BAG, 1, CONTENTS)));
        assertTrue(letters().isEmpty());
    }

    @Test void confirmedObjectiveByTakerOverridesEarlierDeathCandidate() throws Exception {
        death();
        recoverB();
        var task = new Burial(id(657), run.stamp(), actor(1), BAG, 3, CONTENTS);
        await(insurance.completedTask(task));
        assertTrue(carried(b).entries().isEmpty());
        time(END);
        restart();
        assertTrue(letters().isEmpty());
        assertTrue(await(insurance.inbox(b)).isEmpty());
    }

    @Test void incompleteSubmissionDoesNotConsumeContentsOrInvalidateLaterDrop() throws Exception {
        enter();
        rejects(VERSION_CHANGED, insurance.completedTask(new Burial(id(660), run.stamp(), actor(0), BAG, 1, List.of())));
        rejects(FORBIDDEN, insurance.completedTask(new Burial(id(661), run.stamp(), actor(0), SAFE, 1, List.of(IN_SAFE))));
        assertEquals(7, carried(a).entries().size());
        await(loot.move(a, actor(0), dropA()));
        time(END);
        assertEquals(2, letters().getFirst().pieces().size());
    }
}
