package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;
import org.junit.jupiter.api.AfterEach;

import java.nio.file.Files;
import java.util.List;
import java.util.UUID;

import static io.github.nanamimanatsu.mceft.storage.FieldTemplate.*;
import static org.junit.jupiter.api.Assertions.*;

class FieldFixture extends AdmissionFixture {
    static final Point EXIT = new Point(13.5, 64, 7.5), HALL = new Point(6.5, 64, 7.5);
    static final long END = DEPOT.durationMs();
    AdmissionStore store;
    FieldStore fields;

    record Team(Session leader, Session partner, Plan plan) {}

    void openPool() throws Exception {
        boolean fresh = Files.notExists(file);
        store = fresh ? AdmissionStore.createFields(file, catalog, 32) : AdmissionStore.openFields(file, catalog, 32);
        fields = store.fields();
        if (fresh) seed(store);
    }

    @AfterEach void closePool() throws Exception {
        if (store != null) store.close();
        store = null;
    }

    Team team(int number) throws Exception {
        int n = number * 1000;
        UUID a = number == 1 ? A : id(n + 1), b = number == 1 ? B : id(n + 2);
        if (number > 1) {
            await(store.importCopies(List.of(createCopy(a, item(n + 12), false), createCopy(b, item(n + 13), false))));
        }
        var plan = new Plan(id(n), DEPOT.map(), Shift.FIRST, new Member(a, 7), new Member(b, 7));
        var leader = await(store.connect(a));
        var partner = await(store.connect(b));
        ready(store, leader, partner, plan);
        return new Team(leader, partner, plan);
    }

    FieldRun current(String site) { return await(fields.inspect(site)); }
    FieldRun verify(FieldRun run) {
        await(fields.verify(run.stamp(), true));
        return run;
    }

    void startPool() throws Exception {
        openPool();
        for (String site : SITES) verify(current(site));
    }

    FieldRun reserve(Team team) { return await(fields.reserve(team.leader, team.plan)).orElseThrow(); }

    FieldRun start(Team team) {
        var r = verify(reserve(team));
        var receipt = await(fields.commit(team.leader, team.plan, r.stamp()));
        assertEquals(r.key().raid(), receipt.raid());
        return current(r.key().dimension());
    }

    FieldRun drain(FieldRun run) {
        var sealed = await(fields.advance(run.stamp(), END));
        for (var body : sealed.scene().bodies()) {
            sealed = await(fields.acknowledge(sealed.stamp(), body.participation()));
        }
        return await(fields.beginCleanup(sealed.stamp()));
    }
}
