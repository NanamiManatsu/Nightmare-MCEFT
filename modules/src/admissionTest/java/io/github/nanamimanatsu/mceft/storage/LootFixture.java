package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;
import io.github.nanamimanatsu.mceft.storage.Loot.*;

import java.nio.file.Files;
import java.util.*;

import static io.github.nanamimanatsu.mceft.storage.Loot.Direction.*;
import static org.junit.jupiter.api.Assertions.*;

class LootFixture extends FieldFixture {
    Team first;
    Session a, b;
    LootStore loot;
    Key key;
    FieldRun run;

    @Override void openPool() throws Exception {
        boolean fresh = Files.notExists(file);
        store = fresh ? AdmissionStore.createLoot(file, catalog, 32) : AdmissionStore.openLoot(file, catalog, 32);
        fields = store.fields();
        loot = store.loot();
        configure(Skills.BASE);
        if (fresh) seed(store);
    }

    void configure(Skills skills) {
        loot.configure(actor -> skills, new Random(1) {
            @Override public int nextInt(int origin, int bound) {
                assertEquals(1, origin);
                assertEquals(3, bound);
                return 1;
            }
            @Override public double nextDouble() { return 0.49; }
        });
    }

    void enter() throws Exception {
        startPool();
        first = team(1);
        a = first.leader();
        b = first.partner();
        run = start(first);
        key = run.key();
        at(a, HALL);
        at(b, HALL);
    }

    void drop() throws Exception {
        enter();
        assertEquals(new Result(id(101), 2, 2, 1), await(loot.move(a, dropA())));
    }

    Move dropA() { return new Move(id(101), key, DROP, BAG, 1, 1, 0); }
    Move takeA() { return new Move(id(102), key, TAKE, BAG, 2, 2, 1); }
    Move takeB() { return new Move(id(103), key, TAKE, BAG, 2, 1, 1); }
    Stock carried(Session who) { return ((InRaid) await(store.view(who))).carried(); }

    Target bag() { return new Target(key, near(b).ground(), 1, BAG, 2); }
    Nearby near(Session who) { return await(loot.nearby(who, key)); }
    void at(Session who, Point point) { run = await(fields.move(who, run.stamp(), point)); }
    void time(long now) { run = await(fields.advance(run.stamp(), now)); }
    List<ItemId> revealed(Session who) { return near(who).revealed().stream().map(e -> e.item().id()).toList(); }

    void restart() throws Exception {
        closePool();
        openPool();
        a = await(store.connect(A));
        b = await(store.connect(B));
        run = verify(current(key.dimension()));
    }
}
