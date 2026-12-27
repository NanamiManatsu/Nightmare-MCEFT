package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.storage.SettlementStore.Cut;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class CampaignCrashTest extends CampaignFixture {
    public static void main(String[] args) throws Exception {
        var file = Path.of(args[0]);
        var catalog = ItemCatalog.load(file.getParent().resolve("templates"));
        var stop = Cut.valueOf(args[1]);
        try (var service = AdmissionStore.openCampaign(file, catalog, 8)) {
            service.results().instrument(cut -> {
                if (stop == cut) Runtime.getRuntime().halt(AdmissionCrashTest.CRASH);
            });
            var fields = service.fields();
            var active = await(fields.inspect(FieldTemplate.WEST));
            await(fields.verify(active.stamp(), true));
            await(service.results().earned(active.stamp(), active.scene().bodies().getLast().participation(), id(72), 200));
            await(fields.advance(active.stamp(), 13_000));
        }
        throw new AssertionError("Missed settlement cut");
    }

    private void interrupted(Cut cut) throws Exception {
        lostReplySetup();
        var one = actor(0);
        var two = actor(1);
        closePool();
        AdmissionCrashTest.crashChild(getClass(), file, cut);
        boolean committed = cut == Cut.AFTER_COMMIT;
        restart();
        assertEquals(committed, await(results.read(a, id(31), one)).isPresent());
        assertEquals(committed, await(results.read(b, id(31), two)).isPresent());
        assertEquals(committed ? 13_000 : 12_999, run.scene().elapsedMs());
        assertEquals(committed, run.scene().body(one).recorded());
        assertEquals(committed, run.scene().body(two).recorded());
        if (!committed) {
            assertEquals(72, find(carried(b), CELL).item().chargePercent().orElseThrow());
            assertEquals(3, find(carried(b), BAG).item().version());
            time(13_000);
        }
        var result = read(b, two);
        assertEquals(200, result.experience());
        assertEquals(Settlement.Grade.SURVIVED, result.grade());
        assertEquals(Settlement.Grade.RUN_THROUGH, read(a, one).grade());
        restart();
        assertEquals(result, read(b, two));
        assertEquals(result, await(results.read(b, id(32), two)).orElseThrow().result());
        assertEquals(4, find(home(b).equipment(), BAG).item().version());
        assertEquals(72, find(home(b).equipment(), CELL).item().chargePercent().orElseThrow());
        closePool();
        try (var sql = new AdmissionSql(file, false, 4)) {
            assertEquals(2, sql.integer("SELECT count(*) FROM pmc_results"));
            assertEquals(7, sql.integer("SELECT count(*) FROM pmc_items"));
            assertEquals(0, sql.integer("SELECT sum(active) FROM participants"));
            assertEquals(1, sql.integer("SELECT count(*) FROM experience"));
        }
    }

    @Test void beforeRootBump() throws Exception { interrupted(Cut.MOVED_ITEMS); }
    @Test void betweenTwoSimultaneousExits() throws Exception { interrupted(Cut.FIRST_RESULT); }
    @Test void beforeCommit() throws Exception { interrupted(Cut.BEFORE_COMMIT); }
    @Test void afterCommitBeforeNotification() throws Exception { interrupted(Cut.AFTER_COMMIT); }
}
