package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.*;
import io.github.nanamimanatsu.mceft.storage.Admission.Preparation;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.sql.SQLException;
import java.util.*;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.UNKNOWN_PLAYER;
import static org.junit.jupiter.api.Assertions.*;

class AdmissionImportTest extends AdmissionFixture {
    @Test void refusesTruncationWrongOwnerAndUnknownMarkersWithoutRewritingSource() throws Exception {
        assertThrows(IOException.class, () -> PreparationCopy.read(path(A), B, Set.of()));
        assertThrows(IOException.class, () -> PreparationCopy.read(path(B), B, Set.of(CELL)));
        var corrupt = path(A).resolve("inventory.v1");
        Files.writeString(corrupt, "truncated");
        assertThrows(IOException.class, () -> PreparationCopy.read(path(A), A, Set.of()));
        assertEquals("truncated", Files.readString(corrupt));
    }

    @Test void refusesFakeLobbyWithAnExistingParticipationOrAnInvalidSlot() throws Exception {
        var s = alice.inventory;
        var session = new Participation(id(301), id(302), alice.profile.profileId(), Participation.State.ACTIVE);
        var existing = new InventorySnapshot(s.profiles(), List.of(session), s.roots().values(),
                s.items().values(), s.placements().values());
        var places = new HashMap<>(s.placements());
        places.put(BAG, new Placement(BAG, alice.profile.stashId(), new Placement.Slot("rig")));
        var invalid = new InventorySnapshot(s.profiles(), List.of(), s.roots().values(),
                s.items().values(), places.values());
        for (var copy : List.of(existing, invalid)) {
            var destination = Files.createTempDirectory(dir, "other");
            new SnapshotFile(destination, () -> {}).write(copy, List.of());
            assertThrows(IOException.class, () -> PreparationCopy.read(destination, A, Set.of()));
        }
    }

    @Test void duplicateItemInSecondFileRollsBackFirstThenAllowsCleanRetry() throws Exception {
        var collision = createCopy(C, CELL, false);
        try (var store = open()) {
            assertInstanceOf(SQLException.class, failure(store.importCopies(List.of(alice, collision))));
            rejects(UNKNOWN_PLAYER, store.connect(A));
            rejects(UNKNOWN_PLAYER, store.connect(C));
            assertInstanceOf(IllegalArgumentException.class, failure(store.importCopies(List.of(bob, bob))));
            rejects(UNKNOWN_PLAYER, store.connect(B));
            seed(store);
            assertPrepared(store, await(store.connect(A)), await(store.connect(B)));
            var conflict = PreparationCopy.read(path(A), A, Set.of());
            assertInstanceOf(IllegalArgumentException.class, failure(store.importCopies(List.of(conflict))));
            assertPrepared(store, await(store.connect(A)), await(store.connect(B)));
        }
    }

    @Test void rejectsMissingOrRedefinedTemplatesAndUnmarkedImportsStayUnmarked() throws Exception {
        var old = bob.inventory.item(AWAY);
        var template = old.template();
        for (var key : List.of(template.key(), "test:unknown")) {
            var altered = new ItemTemplate(key, 1, template.size(), 900, template.maxStack(), true, Layout.EMPTY);
            var item = new ItemInstance(AWAY, altered, 10, OptionalInt.empty(), 0);
            var s = bob.inventory;
            var unexpected = new InventorySnapshot(s.profiles(), List.of(), s.roots().values(),
                    List.of(item), s.placements().values());
            var destination = Files.createTempDirectory(dir, "templates");
            new SnapshotFile(destination, () -> {}).write(unexpected, List.of());
            var copy = PreparationCopy.read(destination, B, Set.of());
            try (var store = open()) {
                assertInstanceOf(IllegalArgumentException.class, failure(store.importCopies(List.of(alice, copy))));
                rejects(UNKNOWN_PLAYER, store.connect(A));
            }
        }
        try (var store = open()) {
            await(store.importCopies(List.of(PreparationCopy.read(path(A), A, Set.of()), bob)));
            var prep = assertInstanceOf(Preparation.class, await(store.view(await(store.connect(A)))));
            assertFalse(find(prep.equipment(), BAG).foundInRaid());
            assertFalse(find(prep.stash(), HOME).foundInRaid());
        }
    }

    @Test void missingWrongOrEmptyDatabaseDoesNotCreateOrOverwriteAPlayerFile() throws Exception {
        assertThrows(IOException.class, () -> AdmissionStore.open(file, catalog, 1));
        assertTrue(Files.notExists(file));
        Files.createFile(file);
        assertThrows(IOException.class, () -> AdmissionStore.create(file, catalog, 1));
        assertThrows(SQLException.class, () -> AdmissionStore.open(file, catalog, 1));
        var source = path(A).resolve("inventory.v1");
        byte[] original = bytes(A);
        assertThrows(SQLException.class, () -> AdmissionStore.open(source, catalog, 1));
        assertArrayEquals(original, bytes(A));
    }

    @Test void refusesDisconnectedCyclesOverlapsAndOutOfBoundsEvenWithValidForeignKeys() throws Exception {
        for (var fault : List.of(
                "UPDATE items SET root=NULL,parent='" + RIG.value() + "',place='main',x=0,y=0,rotation='NORMAL' "
                        + "WHERE id='" + BAG.value() + "'",
                "UPDATE items SET x=0 WHERE id='" + RIG.value() + "'",
                "UPDATE items SET y=2147483647 WHERE id='" + CELL.value() + "'",
                "UPDATE items SET x=4294967296 WHERE id='" + CELL.value() + "'",
                "UPDATE items SET place='rig' WHERE id='" + BAG.value() + "'")) {
            file = dir.resolve(UUID.randomUUID() + ".sqlite");
            try (var store = open()) { seed(store); }
            try (var sql = new AdmissionSql(file)) {
                assertEquals(1, sql.update(fault));
                assertTrue(sql.list("PRAGMA foreign_key_check", rs -> rs.getString(1)).isEmpty());
            }
            var cause = assertThrows(Exception.class, this::open);
            assertTrue(cause instanceof SQLException || cause instanceof IllegalArgumentException
                    || cause instanceof ArithmeticException, cause.toString());
        }
    }

    @Test void gridOnlyLegacyProfileMayEnterEmptyHandedWithoutRewritingTheCheckpoint() throws Exception {
        var old = bob.inventory;
        var root = old.root(bob.profile.stashId());
        var gridOnly = new InventoryRoot(root.id(), root.scope(), new Layout(LAYOUT.grids(), Set.of()), root.version());
        var legacy = new InventorySnapshot(old.profiles(), List.of(), List.of(gridOnly),
                old.items().values(), old.placements().values());
        new SnapshotFile(path(B), () -> {}).write(legacy, List.of());
        var before = bytes(B);
        bob = PreparationCopy.read(path(B), B, Set.of(AWAY));
        try (var store = open()) {
            seed(store);
            var a = await(store.connect(A));
            var b = await(store.connect(B));
            ready(store, a, b, PLAN);
            await(store.commit(a, PLAN));
            assertAdmitted(store, a, b);
        }
        assertArrayEquals(before, bytes(B));
    }

    @Test void incompleteCommittedPairIsQuarantinedInsteadOfRebuiltAsEmptyLobbies() throws Exception {
        try (var store = open()) {
            seed(store);
            var a = await(store.connect(A));
            var b = await(store.connect(B));
            ready(store, a, b, PLAN);
            await(store.commit(a, PLAN));
        }
        try (var sql = new AdmissionSql(file)) {
            assertEquals(1, sql.update("DELETE FROM participants WHERE player=?", B));
        }
        assertThrows(SQLException.class, this::open);
        try (var sql = new AdmissionSql(file)) {
            assertEquals(1, sql.integer("SELECT count(*) FROM participants"));
            assertEquals(9, sql.integer("SELECT count(*) FROM items"));
        }
    }
}
