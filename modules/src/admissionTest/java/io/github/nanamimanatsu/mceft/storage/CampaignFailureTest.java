package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;
import io.github.nanamimanatsu.mceft.storage.Loot.Move;
import io.github.nanamimanatsu.mceft.storage.Settlement.Grade;
import org.junit.jupiter.api.Test;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.List;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.*;
import static io.github.nanamimanatsu.mceft.storage.Loot.Direction.*;
import static org.junit.jupiter.api.Assertions.*;

class CampaignFailureTest extends CampaignFixture {
    private void retained(ItemId sample) {
        var gear = home(a).equipment();
        assertEquals(3, gear.entries().size());
        assertEquals(gear.id(), find(gear, SAFE).placement().parent());
        assertEquals(SAFE, find(gear, IN_SAFE).placement().parent());
        assertEquals(SAFE, find(gear, sample).placement().parent());
        assertFalse(find(gear, sample).foundInRaid());
    }

    @Test void offlineDeathLeavesSearchableBagAndOnlyKeepsTheUnmarkedSecureCase() throws Exception {
        enter();
        var sample = collect();
        time(250);
        at(b, MARKER);
        await(store.disconnect(a));
        run = await(fields.sample(run.stamp(), actor(0), MARKER, 20));
        a = await(store.connect(A));
        var death = read(a, actor(0));
        assertEquals(Grade.DEAD, death.grade());
        assertEquals(250, death.completedMs());
        retained(sample);
        assertFalse(await(fields.presence(a)).isPresent());
        rejects(FORBIDDEN, loot.nearby(a, key));
        assertEquals(BAG, near(b).drops().getFirst().entry().item().id());
        assertTrue(revealed(b).isEmpty());
        await(loot.begin(b, bag()));
        time(3_250);
        assertEquals(List.of(CELL), revealed(b));
        await(loot.move(b, takeB()));
        at(b, EXIT);
        time(END);
        restart();
        assertEquals(death, read(a, actor(0)));
        retained(sample);
        assertEquals(72, find(home(b).equipment(), CELL).item().chargePercent().orElseThrow());
        assertTrue(home(b).equipment().entries().stream().noneMatch(e -> e.item().id().equals(SAFE)));
    }

    @Test void timeOutWhileOfflineLocksMissingItemsAndKeepsTheCase() throws Exception {
        enter();
        var sample = collect();
        var carriedRoot = carried(a).id();
        await(store.disconnect(a));
        time(END);
        restart();
        assertEquals(Grade.MISSING, read(a, actor(0)).grade());
        assertEquals(Grade.MISSING, read(b, actor(1)).grade());
        retained(sample);
        assertTrue(home(b).equipment().entries().isEmpty());
        assertTrue(await(fields.presence(a)).isEmpty());
        rejects(FIELD_BUSY, loot.move(b, takeB()));
        closePool();
        try (var sql = new AdmissionSql(file, false, 4)) {
            assertEquals(0, sql.integer("SELECT count(*) FROM loot_moves"));
            assertEquals(5, sql.integer("SELECT count(*) FROM pmc_items WHERE fate='LOST'"));
            assertEquals(1, sql.integer("SELECT count(*) FROM items WHERE id=? AND root=?", BAG.value(), carriedRoot.value()));
        }
    }

    @Test void manuallyDroppedGearIsNotPartOfTheMissingLoadout() throws Exception {
        drop();
        time(END);
        restart();
        assertEquals(2, home(a).equipment().entries().size());
        closePool();
        try (var sql = new AdmissionSql(file, false, 4)) {
            assertEquals(0, sql.integer("SELECT count(*) FROM pmc_items WHERE fate='LOST'"));
            assertEquals(1, sql.integer("""
                    SELECT count(*) FROM items JOIN admissions ON items.root=admissions.ground WHERE items.id=?
                    """, BAG.value()));
        }
    }

    @Test void runThroughStripsOnlyTheRecoveredFindAndCannotReclaimTheMarker() throws Exception {
        enter();
        rejects(FORBIDDEN, results.collectSample(a, run.stamp()));
        rejects(FORBIDDEN, fields.environment(run.stamp(), Weather.CLEAR, true, true, true));
        at(b, MARKER);
        rejects(FORBIDDEN, results.collectSample(b, run.stamp()));
        assertFalse(current(key.dimension()).scene().taken());
        var sample = collect();
        rejects(FIELD_BUSY, results.collectSample(a, run.stamp()));
        restart();
        assertTrue(run.scene().taken());
        rejects(FIELD_BUSY, results.collectSample(a, run.stamp()));
        assertTrue(find(carried(a), sample).foundInRaid());
        at(a, EXIT);
        time(10_000);
        assertEquals(Grade.RUN_THROUGH, read(a, actor(0)).grade());
        assertFalse(find(home(a).equipment(), sample).foundInRaid());
        assertTrue(find(home(a).stash(), HOME).foundInRaid());
        assertEquals(72, find(home(a).equipment(), CELL).item().chargePercent().orElseThrow());
    }

    @Test void corruptedDispositionAndOldAdaptersFailClosed() throws Exception {
        lostReplySetup();
        time(13_000);
        closePool();
        assertThrows(SQLException.class, () -> AdmissionStore.openLoot(file, catalog, 4));
        try (var db = DriverManager.getConnection("jdbc:sqlite:" + file); var stmt = db.prepareStatement(
                "DELETE FROM pmc_items WHERE item=?")) {
            stmt.setString(1, CELL.value().toString());
            assertEquals(1, stmt.executeUpdate());
        }
        assertThrows(SQLException.class, () -> AdmissionStore.openCampaign(file, catalog, 4));
    }
}
