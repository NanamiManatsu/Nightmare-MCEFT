package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.domain.Placement;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.Scav.Action;
import io.github.nanamimanatsu.mceft.storage.Scav.Command;
import io.github.nanamimanatsu.mceft.storage.Scav.Panel;

import java.nio.file.Files;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class ScavFixture extends CampaignFixture {
    static final long NOW = 1_800_000_000L;
    static final String MAP = FieldTemplate.DEPOT.map();
    long now = NOW;
    ScavStore scavs;
    UUID pmc, guest;
    int request = 10_000;

    @Override void openPool() throws Exception {
        boolean fresh = Files.notExists(file);
        store = fresh ? AdmissionStore.createScavs(file, catalog, 32) : AdmissionStore.openScavs(file, catalog, 32);
        fields = store.fields();
        loot = store.loot();
        results = store.results();
        scavs = store.scavs();
        scavs.instrument(() -> now, ignored -> {});
        configure(Loot.Skills.BASE);
        if (fresh) seed(store);
    }

    void death() throws Exception {
        enter();
        pmc = actor(0);
        await(results.earned(run.stamp(), pmc, id(76), 250));
        run = await(fields.sample(run.stamp(), pmc, HALL, 20));
        time(3_000);
    }

    void join() {
        var receipt = await(scavs.match(a, id(901), MAP)).orElseThrow();
        assertEquals(key.raid(), receipt.raid());
        guest = receipt.participation();
        run = current(key.dimension());
        assertEquals(actor(2), guest);
    }

    void take() {
        at(a, HALL);
        await(loot.begin(a, guest, bag()));
        time(6_000);
        assertEquals(List.of(CELL), revealed(a));
        await(loot.move(a, guest, new Loot.Move(id(902), key, Loot.Direction.TAKE, BAG, 2, 1, 1)));
    }

    void extract() {
        at(a, EXIT);
        time(run.scene().elapsedMs() + 10_000);
    }

    void handoff(boolean withBag) throws Exception {
        death();
        join();
        if (withBag) take();
        extract();
    }

    Panel panel() { return await(scavs.pending(a)).orElseThrow(); }
    static ItemId atGrid(Stock stock, String partition) {
        var rig = stock.entries().stream().filter(e -> e.placement().parent().equals(stock.id())
                && e.item().template().key().equals("mceft:field_rig")).findFirst().orElseThrow().item().id();
        return stock.entries().stream().filter(e -> e.placement().parent().equals(rig)
                && e.placement().position() instanceof Placement.Grid g && g.name().equals(partition))
                .findFirst().orElseThrow().item().id();
    }

    Command command(Action action, ItemId... ids) {
        return new Command(id(++request), guest, panel().revision(), action, List.of(ids));
    }

    Scav.Receipt apply(Action action, ItemId... ids) {
        return await(scavs.apply(a, command(action, ids), null));
    }

    Scav.Receipt confirm(Action action, ItemId... ids) {
        var c = command(action, ids);
        return await(scavs.apply(a, c, await(scavs.preview(a, c)).token()));
    }
}
