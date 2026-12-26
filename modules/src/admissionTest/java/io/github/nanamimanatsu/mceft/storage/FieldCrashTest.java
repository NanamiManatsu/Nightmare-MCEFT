package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionLedger.Cut;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Phase.*;
import static io.github.nanamimanatsu.mceft.storage.FieldTemplate.*;
import static org.junit.jupiter.api.Assertions.*;

class FieldCrashTest extends FieldFixture {
    private static final Plan ORDER = new Plan(PLAN.request(), DEPOT.map(), PLAN.shift(), PLAN.leader(), PLAN.partner());

    /** Only the forked JVM exits here. Its world verification is a synthetic host acknowledgement. */
    public static void main(String[] args) throws Exception {
        var file = Path.of(args[0]);
        var cut = Cut.valueOf(args[1]);
        var catalog = ItemCatalog.load(file.resolveSibling("templates"));
        try (var store = new AdmissionStore(file, catalog, 4, false, point -> {
            if (point == cut) Runtime.getRuntime().halt(AdmissionCrashTest.CRASH);
        }, true)) {
            var a = await(store.connect(A));
            ready(store, a, await(store.connect(B)), ORDER);
            var fields = store.fields();
            await(fields.verify(await(fields.inspect(WEST)).stamp(), true));
            var held = await(fields.reserve(a, ORDER)).orElseThrow();
            await(fields.verify(held.stamp(), true));
            await(fields.commit(a, ORDER, held.stamp()));
        }
        throw new AssertionError("Missed A2 crash cut " + cut);
    }

    private void recover(Cut cut) throws Exception {
        openPool();
        closePool();
        AdmissionCrashTest.crashChild(getClass(), file, cut);
        openPool();
        var a = await(store.connect(A));
        var b = await(store.connect(B));
        var site = current(WEST);
        assertEquals(1, site.key().batch());
        assertEquals(FREE, current(EAST).phase());
        if (cut == Cut.AFTER_COMMIT) {
            assertEquals(RUNNING, site.phase());
            var receipt = await(store.commit(a, ORDER));
            assertEquals(site.key().raid(), receipt.raid());
            rejects(FIELD_UNVERIFIED, fields.presence(a));
            verify(site);
            assertEquals(receipt.participation(), await(fields.presence(a)).orElseThrow().self().participation());
            var carried = assertInstanceOf(InRaid.class, await(store.view(a))).carried();
            assertEquals(7, carried.entries().size());
            assertEquals(72, find(carried, CELL).item().chargePercent().orElseThrow());
            assertEquals(site.key().raid(), await(store.result(b, ORDER)).orElseThrow().raid());
        } else {
            assertEquals(CLEANING, site.phase());
            assertNull(site.scene());
            assertPrepared(store, a, b);
            rejects(CANCELLED, store.result(a, ORDER));
            assertTrue(await(fields.presence(b)).isEmpty());
            await(fields.finishCleanup(site.stamp(), true));
            assertEquals(2, start(team(1)).key().batch());
        }
    }

    @Test void haltAfterFirstMemberDoesNotStartTheField() throws Exception { recover(Cut.FIRST_MEMBER); }
    @Test void haltAfterFieldWriteBeforeCommitRollsBackTheTeamAndField() throws Exception { recover(Cut.BEFORE_COMMIT); }
    @Test void haltBeforeResponseKeepsTheOriginalAssignmentAndInventory() throws Exception { recover(Cut.AFTER_COMMIT); }
}
