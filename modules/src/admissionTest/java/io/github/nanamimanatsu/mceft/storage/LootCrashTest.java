package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.storage.Loot.*;
import io.github.nanamimanatsu.mceft.storage.LootStore.Cut;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static org.junit.jupiter.api.Assertions.*;

class LootCrashTest extends LootFixture {
    public static void main(String[] args) throws Exception {
        var file = Path.of(args[0]);
        var catalog = ItemCatalog.load(file.getParent().resolve("templates"));
        var stop = Cut.valueOf(args[1]);
        try (var store = new AdmissionStore(file, catalog, 4, false, unused -> {}, 3, point -> {
            if (point == stop) Runtime.getRuntime().halt(AdmissionCrashTest.CRASH);
        })) {
            var b = await(store.connect(B));
            var active = await(store.fields().inspect(FieldTemplate.WEST));
            await(store.fields().verify(active.stamp(), true));
            // Commit an independent field sample first. The WAL must survive even a pre-COMMIT halt.
            await(store.fields().advance(active.stamp(), 3_100));
            await(store.loot().move(b, new Move(id(103), active.key(), Direction.TAKE, BAG, 2, 1, 1)));
        }
        throw new AssertionError("Missed probe");
    }

    private void interrupt(Cut cut) throws Exception {
        drop();
        await(loot.begin(b, bag()));
        time(3_000);
        closePool();
        AdmissionCrashTest.crashChild(getClass(), file, cut);
        openPool();
        a = await(store.connect(A));
        b = await(store.connect(B));
        rejects(FIELD_UNVERIFIED, loot.nearby(b, key));
        assertEquals(3_100, verify(current(key.dimension())).scene().elapsedMs());
        assertEquals(cut == Cut.AFTER_COMMIT ? 0 : 1, near(b).drops().size());
        assertEquals(cut == Cut.AFTER_COMMIT ? 2 : 1, carried(b).version());
        assertEquals(new Result(id(103), 3, 2, 2), await(loot.move(b, takeB())));
        restart();
        assertEquals(new Result(id(103), 3, 2, 2), await(loot.move(b, takeB())));
        rejects(VERSION_CHANGED, loot.move(a, takeA()));
        assertEquals(2, carried(b).entries().size());
        assertEquals(72, find(carried(b), CELL).item().chargePercent().orElseThrow());
        assertEquals(0, near(a).drops().size());
    }

    @Test void cutBetweenReparentAndVersions() throws Exception { interrupt(Cut.REPARENTED); }
    @Test void cutBeforeCommit() throws Exception { interrupt(Cut.BEFORE_COMMIT); }
    @Test void cutAfterCommit() throws Exception { interrupt(Cut.AFTER_COMMIT); }
}
