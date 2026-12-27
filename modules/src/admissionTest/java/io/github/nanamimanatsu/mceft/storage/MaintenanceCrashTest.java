package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.storage.FieldRun.Phase;
import io.github.nanamimanatsu.mceft.storage.Settlement.Grade;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;

class MaintenanceCrashTest extends MaintenanceFixture {
    private enum Stop { CANCELLED, FIRST_TARGET, SEALED_NOTICE, COMMITTED, FIRST_RESULT, BEFORE_COMMIT, AFTER_COMMIT }

    public static void main(String[] args) throws Exception {
        var file = Path.of(args[0]);
        var catalog = ItemCatalog.load(file.getParent().resolve("templates"));
        var stop = Stop.valueOf(args[1]);
        try (var store = AdmissionStore.openScheduled(file, catalog, 8)) {
            await(store.insurance().setup(B, FUNDING, 4, true));
            store.scavs().instrument(() -> NOW, ignored -> {});
            store.insurance().instrument(() -> NOW, new Random(7), ignored -> {});
            var service = store.maintenance();
            service.instrument(cut -> {
                if (cut.name().equals(stop.name())) Runtime.getRuntime().halt(AdmissionCrashTest.CRASH);
            });
            store.results().instrument(cut -> {
                if (cut.name().equals(stop.name())) Runtime.getRuntime().halt(AdmissionCrashTest.CRASH);
            });
            if (await(service.active()).isEmpty()) {
                await(service.announce(NOTICE));
            } else {
                var fields = store.fields();
                var active = await(fields.inspect(FieldTemplate.WEST));
                await(fields.verify(active.stamp(), true));
                await(fields.advance(active.stamp(), END));
            }
        }
        throw new AssertionError("Missed maintenance interruption");
    }

    private void cut(Stop point) throws Exception {
        closePool();
        AdmissionCrashTest.crashChild(getClass(), file, point);
        restart();
    }

    private void interruptedNotice(Stop point) throws Exception {
        duration = FORTY;
        enter();
        var other = start(team(2));
        time(240_000);
        var second = await(fields.advance(other.stamp(), FORTY - 30_000));
        cut(point);
        var committed = point == Stop.COMMITTED;
        assertEquals(committed, await(maintenance.active()).isPresent());
        assertEquals(committed, run.maintenance());
        assertEquals(committed, current(second.key().dimension()).maintenance());
        assertEquals(240_000, run.scene().elapsedMs());
        assertEquals(committed ? 600_000 : FORTY - 240_000, run.remainingMs());
        assertEquals(2, announce().targets().size());
        assertEquals(600_000, run.remainingMs());
        assertEquals(30_000, current(second.key().dimension()).remainingMs());
    }

    @Test void beforeAnyTarget() throws Exception { interruptedNotice(Stop.CANCELLED); }
    @Test void afterOneTargetInTwoFields() throws Exception { interruptedNotice(Stop.FIRST_TARGET); }
    @Test void beforeNoticeCommit() throws Exception { interruptedNotice(Stop.SEALED_NOTICE); }
    @Test void afterNoticeCommit() throws Exception { interruptedNotice(Stop.COMMITTED); }

    private void interruptedSettlement(Stop point) throws Exception {
        death();
        join();
        take();
        announce();
        time(END - 1);
        var pmcResult = read(a, pmc);
        cut(point);
        var committed = point == Stop.AFTER_COMMIT;
        assertEquals(pmcResult, read(a, pmc));
        assertEquals(committed, await(scavs.pending(a)).isPresent());
        assertEquals(committed, await(scavs.result(a, guest)).isPresent());
        assertEquals(committed, await(maintenance.finish(b, actor(1))).isPresent());
        assertEquals(committed ? Phase.SEALED : Phase.RUNNING, run.phase());
        if (!committed) {
            assertEquals(1, run.remainingMs());
            assertEquals(72, find(carried(a), CELL).item().chargePercent().orElseThrow());
            time(END);
        }
        var outcome = await(scavs.result(a, guest)).orElseThrow();
        assertEquals(Grade.SURVIVED, outcome.grade());
        assertEquals(1, outcome.standing());
        assertEquals(NOW + 1500, outcome.availableSeconds());
        assertEquals(Grade.SURVIVED, read(b, actor(1)).grade());
        restart();
        assertEquals(outcome, await(scavs.result(a, guest)).orElseThrow());
        assertEquals(72, find(panel().remaining(), CELL).item().chargePercent().orElseThrow());
        assertTrue(await(maintenance.reopen(NOTICE)).lifted());
        confirm(Scav.Action.DESTROY_REST);
        assertTrue(letters().isEmpty());
    }

    @Test void interruptedBetweenPmcAndScav() throws Exception { interruptedSettlement(Stop.FIRST_RESULT); }
    @Test void beforeFinalCommit() throws Exception { interruptedSettlement(Stop.BEFORE_COMMIT); }
    @Test void lostSuccessAfterCommit() throws Exception { interruptedSettlement(Stop.AFTER_COMMIT); }
}
