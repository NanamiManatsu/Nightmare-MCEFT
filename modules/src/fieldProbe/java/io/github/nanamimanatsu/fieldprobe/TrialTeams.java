package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.domain.*;
import io.github.nanamimanatsu.mceft.domain.Parent.RootId;
import io.github.nanamimanatsu.mceft.storage.*;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;

/** Three disjoint synthetic pairs. A2 does not release the equipment held by the A1 trial. */
record TrialTeams(AdmissionStore store) {
    static UUID id(int index) { return new UUID(107, index); }

    void seed(Path root) throws IOException {
        var copies = new ArrayList<PreparationCopy>();
        for (int i = 1; i <= 6; i++) {
            var path = root.resolve("preparation-" + i);
            var profile = new PlayerProfile(id(100 + i), id(i), new RootId(id(200 + i)));
            var layout = new Layout(Map.of("main", new Size(1, 1)), Set.of("bag", "rig", "secure"));
            var stash = new InventoryRoot(profile.stashId(), new InventoryRoot.Stash(profile.profileId()), layout, 0);
            var snapshot = new InventorySnapshot(List.of(profile), List.of(), List.of(stash), List.of(), List.of());
            try (var source = RaidStore.create(path, snapshot)) {
                check(source.snapshot().sessions().isEmpty(), "expected new player");
            }
            copies.add(PreparationCopy.read(path, id(i), Set.of()));
        }
        check(await(store.importCopies(copies)) == 6, "incomplete synthetic import");
    }

    record Pair(Plan plan, Session leader, Session partner) {}

    Pair prepare(int number) {
        int i = number * 2 - 1;
        var plan = new Plan(id(300 + number), FieldTemplate.DEPOT.map(), Shift.FIRST,
                new Member(id(i), 0), new Member(id(i + 1), 0));
        var a = await(store.connect(id(i)));
        var b = await(store.connect(id(i + 1)));
        await(store.ready(a, plan));
        await(store.ready(b, plan));
        return new Pair(plan, a, b);
    }

    FieldRun enter(Pair pair, TrialGround ground) {
        var fields = store.fields();
        var reservation = await(fields.reserve(pair.leader, pair.plan)).orElseThrow();
        check(await(fields.reserve(pair.leader, pair.plan)).orElseThrow().equals(reservation), "double allocation");
        ground.prepare(reservation);
        var receipt = await(fields.commit(pair.leader, pair.plan, reservation.stamp()));
        var run = ground.read();
        check(receipt.raid().equals(run.key().raid()) && receipt.equals(await(store.commit(pair.leader, pair.plan))),
                "admission receipt mismatch");
        return run;
    }

    void disconnect(Pair pair) {
        await(store.disconnect(pair.leader));
        await(store.disconnect(pair.partner));
    }
}
