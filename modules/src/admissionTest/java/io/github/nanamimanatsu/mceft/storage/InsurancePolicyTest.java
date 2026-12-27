package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.storage.Insurance.*;
import org.junit.jupiter.api.Test;

import java.util.*;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Insurance.Trader.*;
import static org.junit.jupiter.api.Assertions.*;

class InsurancePolicyTest extends InsuranceFixture {
    @Test void ratesRoundUpEachPartIndependently() {
        int[][] fees = {{21,20,19,18}, {28,27,26,23}, {45,43,41,39}};
        for (var t : Trader.values()) {
            for (int i = 0; i < 4; i++) {
                assertEquals(fees[t.ordinal()][i], t.fee(100, i + 1));
                assertEquals(1, t.fee(1, i + 1));
            }
        }
        assertEquals(3_864, PRAPOR.fee(18_397, 1));
        assertEquals(5_152, THERAPIST.fee(18_397, 1));
        assertEquals(8_279, JAEGER.fee(18_397, 1));
        assertThrows(ArithmeticException.class, () -> PRAPOR.fee(Long.MAX_VALUE, 1));
        assertThrows(IllegalArgumentException.class, () -> THERAPIST.fee(2_000, 0));
    }

    @Test void samePolicySurvivesRetryChangedTraderAndNewQuote() throws Exception {
        prepare();
        var q = await(insurance.quote(a, PRAPOR, List.of(BAG)));
        var race = await(insurance.quote(a, THERAPIST, List.of(BAG)));
        var purchase = await(insurance.buy(a, id(997), q));
        assertEquals(purchase, await(insurance.buy(a, id(997), q)));
        rejects(FORBIDDEN, insurance.buy(b, id(997), q));
        rejects(REQUEST_CONFLICT, insurance.buy(a, id(997), race));
        rejects(VERSION_CHANGED, insurance.buy(a, id(998), race));
        var mixed = cover(THERAPIST, List.of(BAG, CELL));
        assertEquals(PRAPOR, mixed.lines().getFirst().previous());
        assertEquals(0L, mixed.lines().getFirst().fee());
        assertEquals(29L, mixed.total());
        assertEquals(FUNDING - 3864 - 29, await(insurance.balance(a)));
        rejects(FORBIDDEN, insurance.quote(a, PRAPOR, List.of(AWAY)));
        rejects(REQUEST_CONFLICT, insurance.setup(A, FUNDING + 1, 1, true));
        launch();
        rejects(ALREADY_ACTIVE, insurance.quote(a, PRAPOR, List.of(BAG)));
        assertEquals(purchase, await(insurance.buy(a, id(997), q)));
        run = await(fields.sample(run.stamp(), actor(0), HALL, 20));
        time(END);
        assertEquals(2, draws);
        var mail = letters();
        assertEquals(List.of(THERAPIST, PRAPOR), mail.stream().map(Batch::trader).toList());
        assertEquals(List.of(new Piece(CELL, State.SEARCHING)), mail.getFirst().pieces());
        assertEquals(List.of(new Piece(BAG, State.SEARCHING)), mail.getLast().pieces());
    }

    @Test void insufficientBalanceAndChangedOfferCannotCoverAFreeBag() throws Exception {
        funding = 3863;
        prepare();
        // Client-edited totals never become a purchase.
        var q = await(insurance.quote(a, PRAPOR, List.of(BAG)));
        var low = new Quote(A, q.map(), true, q.equipmentVersion(), q.trader(), q.tier(), q.lines(), 1);
        rejects(VERSION_CHANGED, insurance.buy(a, id(100), low));
        rejects(INSUFFICIENT_FUNDS, insurance.buy(a, id(100), q));
        assertEquals(funding, await(insurance.balance(a)));
        launch();
        run = await(fields.sample(run.stamp(), actor(0), HALL, 20));
        time(END);
        assertTrue(letters().isEmpty());
    }

    @Test void equipmentExtractedByOriginalPmcKeepsPolicyAndNoReturn() throws Exception {
        enter();
        extract();
        time(END);
        restart();
        var q = await(insurance.quote(a, PRAPOR, List.of(BAG, CELL)));
        assertEquals(0, q.total());
        assertTrue(q.lines().stream().allMatch(e -> e.previous() == JAEGER));
        assertTrue(letters().isEmpty());
        assertEquals(0, draws);
    }
}
