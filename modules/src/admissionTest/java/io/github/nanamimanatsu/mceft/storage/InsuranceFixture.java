package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.storage.Insurance.*;
import java.nio.file.Files;

import java.util.*;

import static io.github.nanamimanatsu.mceft.storage.Insurance.Trader.*;
import static org.junit.jupiter.api.Assertions.*;

class InsuranceFixture extends ScavFixture {
    static final long FUNDING = 100_000L;
    static final List<ItemId> CONTENTS = List.of(CELL, FLASK, RIG, NESTED);
    InsuranceStore insurance;
    boolean allowed = true;
    List<ItemId> insure = List.of(BAG, CELL);
    Trader trader = JAEGER;
    int draws;
    long funding = FUNDING;

    AdmissionStore trial(boolean fresh) throws Exception {
        return fresh ? AdmissionStore.createInsured(file, catalog, 32) : AdmissionStore.openInsured(file, catalog, 32);
    }

    @Override void openPool() throws Exception {
        boolean fresh = Files.notExists(file);
        store = trial(fresh);
        fields = store.fields();
        loot = store.loot();
        results = store.results();
        scavs = store.scavs();
        scavs.instrument(() -> now, ignored -> {});
        insurance = store.insurance();
        insurance.instrument(() -> now, new Random(7) {
            @Override public int nextInt(int min, int bound) {
                draws++;
                assertTrue(bound > min);
                return min;
            }
        }, ignored -> {});
        configure(Loot.Skills.BASE);
        if (fresh) {
            seed(store);
            await(insurance.setup(A, funding, 1, allowed));
        }
    }

    void prepare() throws Exception {
        startPool();
        a = await(store.connect(A));
        b = await(store.connect(B));
        first = new Team(a, b, new Admission.Plan(id(1000), MAP, Admission.Shift.FIRST,
                new Admission.Member(A, 7), new Admission.Member(B, 7)));
    }

    Quote cover(Trader t, List<ItemId> items) {
        var q = await(insurance.quote(a, t, items));
        assertEquals(allowed, q.returnsEnabled());
        var order = await(insurance.buy(a, id(++request), q));
        assertEquals(q, order.quote());
        return q;
    }

    void launch() {
        ready(store, a, b, first.plan());
        run = start(first);
        key = run.key();
        at(a, HALL);
        at(b, HALL);
    }

    @Override void enter() throws Exception {
        prepare();
        if (!insure.isEmpty()) cover(trader, insure);
        launch();
    }

    @Override void drop() throws Exception {
        enter();
        await(loot.move(a, actor(0), dropA()));
    }

    void recoverB() {
        await(loot.begin(b, actor(1), bag()));
        time(run.scene().elapsedMs() + 3_000);
        await(loot.move(b, actor(1), takeB()));
    }

    List<Batch> letters() { return await(insurance.inbox(a)); }
    Claim claim(Batch d, ItemId... ids) { return new Claim(id(++request), d.batch(), List.of(ids)); }

    Batch returned() throws Exception {
        death();
        assertTrue(letters().isEmpty());
        time(END);
        var list = letters();
        assertEquals(1, list.size());
        return list.getFirst();
    }

    Batch ready() throws Exception {
        var batch = returned();
        now = batch.due();
        assertEquals(1, await(insurance.deliver()));
        return letters().getFirst();
    }
}
