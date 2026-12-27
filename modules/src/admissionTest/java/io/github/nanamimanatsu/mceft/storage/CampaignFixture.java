package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun.Point;

import java.nio.file.Files;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CampaignFixture extends LootFixture {
    static final Point MARKER = new Point(7.5, 64, 5.5);
    SettlementStore results;

    @Override void openPool() throws Exception {
        boolean fresh = Files.notExists(file);
        store = fresh ? AdmissionStore.createCampaign(file, catalog, 32) : AdmissionStore.openCampaign(file, catalog, 32);
        fields = store.fields();
        loot = store.loot();
        results = store.results();
        configure(Loot.Skills.BASE);
        if (fresh) seed(store);
    }

    Preparation home(Session session) { return assertInstanceOf(Preparation.class, await(store.view(session))); }
    UUID actor(int i) { return run.scene().bodies().get(i).participation(); }
    Settlement.Result read(Session session, UUID actor) {
        return await(results.read(session, id(31), actor)).orElseThrow().result();
    }

    ItemId collect() {
        at(a, MARKER);
        run = await(results.collectSample(a, run.stamp()));
        var id = new ItemId(run.scene().loot());
        var item = find(carried(a), id);
        assertTrue(item.foundInRaid());
        assertEquals(SAFE, item.placement().parent());
        return id;
    }

    void lostReplySetup() throws Exception {
        drop();
        await(loot.begin(b, bag()));
        time(3_000);
        await(loot.move(b, takeB()));
        at(b, EXIT);
        at(a, EXIT);
        time(12_999);
    }
}
