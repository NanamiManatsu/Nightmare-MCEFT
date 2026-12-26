package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.domain.*;
import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.domain.Parent.RootId;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class AdmissionFixture {
    static UUID id(int value) { return new UUID(0, value); }
    static ItemId item(int value) { return new ItemId(id(value)); }
    static final UUID A = id(1), B = id(2), C = id(3);
    static final ItemId BAG = item(12), CELL = item(13), FLASK = item(14), RIG = item(15), NESTED = item(16);
    static final ItemId SAFE = item(17), IN_SAFE = item(18), HOME = item(19), AWAY = item(20);
    static final Layout LAYOUT = new Layout(Map.of("main", new Size(1, 1)), Set.of("bag", "rig", "secure"));
    static final Plan PLAN = plan(201, A, B);

    @TempDir Path dir;
    Path file;
    ItemCatalog catalog;
    PreparationCopy alice;
    PreparationCopy bob;

    static Plan plan(int request, UUID first, UUID second) {
        return new Plan(id(request), "test:valley", Shift.FIRST, new Member(first, 7), new Member(second, 7));
    }

    @BeforeEach void createFiles() throws Exception {
        file = dir.resolve("双人 admission.sqlite");
        catalog = ItemCatalog.load(dir.resolve("templates"));
        alice = createCopy(A, HOME, true);
        bob = createCopy(B, AWAY, false);
    }

    static Placement.Grid grid(String name, int x) {
        return new Placement.Grid(name, x, 0, Placement.Rotation.NORMAL);
    }

    ItemInstance instance(ItemId id, String key) {
        var t = catalog.latest("mceft:" + key).orElseThrow();
        return new ItemInstance(id, t, t.maxStack(), id.equals(CELL) ? OptionalInt.of(72) : OptionalInt.empty(),
                0, id.equals(FLASK) ? 17 : t.capacity(), id.equals(FLASK) ? 92 : t.maxDurability());
    }

    Path path(UUID player) { return dir.resolve(player.toString()); }

    // Each file is a real v1 checkpoint with one full stash and zero participations.
    PreparationCopy createCopy(UUID player, ItemId leftAtHome, boolean equipped) throws IOException {
        int n = (int) player.getLeastSignificantBits();
        var root = new RootId(id(5 + n));
        var profile = new PlayerProfile(id(100 + n), player, root);
        var stash = new InventoryRoot(root, new InventoryRoot.Stash(profile.profileId()), LAYOUT, 7);
        var items = new ArrayList<>(List.of(instance(leftAtHome, "ceramic_bead")));
        var places = new ArrayList<>(List.of(new Placement(leftAtHome, root, grid("main", 0))));
        var marked = new HashSet<>(Set.of(leftAtHome));
        if (equipped) {
            items.addAll(List.of(instance(BAG, "canvas_pack"), instance(CELL, "cell"), instance(FLASK, "flask"),
                    instance(RIG, "field_rig"), instance(NESTED, "ceramic_bead"), instance(SAFE, "safe_case"),
                    instance(IN_SAFE, "ceramic_bead")));
            places.addAll(List.of(new Placement(BAG, root, new Placement.Slot("bag")),
                    new Placement(CELL, BAG, grid("main", 0)), new Placement(FLASK, BAG, grid("side", 0)),
                    new Placement(RIG, BAG, grid("main", 1)), new Placement(NESTED, RIG, grid("left", 0)),
                    new Placement(SAFE, root, new Placement.Slot("secure")),
                    new Placement(IN_SAFE, SAFE, grid("main", 0))));
            marked.addAll(Set.of(BAG, CELL, NESTED, IN_SAFE));
        }
        var inventory = new InventorySnapshot(List.of(profile), List.of(), List.of(stash), items, places);
        try (var store = RaidStore.create(path(player), inventory)) {
            assertTrue(store.snapshot().sessions().isEmpty());
        }
        return PreparationCopy.read(path(player), player, marked);
    }

    static <T> T await(CompletionStage<T> response) {
        return response.toCompletableFuture().orTimeout(10, TimeUnit.SECONDS).join();
    }

    static Throwable failure(CompletionStage<?> response) {
        return assertThrows(CompletionException.class, () -> await(response)).getCause();
    }

    static void rejects(Reason expected, CompletionStage<?> response) {
        assertEquals(expected, assertInstanceOf(Rejected.class, failure(response)).reason());
    }

    AdmissionStore open() throws Exception {
        return Files.notExists(file) ? AdmissionStore.create(file, catalog, 16) : AdmissionStore.open(file, catalog, 16);
    }

    void seed(AdmissionStore store) {
        assertEquals(2, await(store.importCopies(List.of(alice, bob))));
    }

    static void ready(AdmissionStore store, Session a, Session b, Plan plan) {
        await(store.ready(a, plan));
        await(store.ready(b, plan));
    }

    static Entry find(Stock stock, ItemId id) {
        return stock.entries().stream().filter(e -> e.item().id().equals(id)).findFirst().orElseThrow();
    }

    static void assertPrepared(AdmissionStore store, Session a, Session b) {
        var first = assertInstanceOf(Preparation.class, await(store.view(a)));
        var second = assertInstanceOf(Preparation.class, await(store.view(b)));
        assertEquals(7, first.equipment().version());
        assertEquals(7, second.equipment().version());
        assertEquals(7, first.equipment().entries().size());
        assertTrue(second.equipment().entries().isEmpty());
        assertEquals(1, first.stash().entries().size());
        assertEquals(1, second.stash().entries().size());
        assertTrue(find(first.stash(), HOME).foundInRaid());
        assertTrue(find(second.stash(), AWAY).foundInRaid());
        for (var id : List.of(BAG, CELL, NESTED, IN_SAFE)) assertTrue(find(first.equipment(), id).foundInRaid());
        assertEquals(first.equipment().id(), find(first.equipment(), BAG).placement().parent());
        assertEquals(BAG, find(first.equipment(), CELL).placement().parent());
        assertEquals(72, find(first.equipment(), CELL).item().chargePercent().orElseThrow());
    }

    static Receipt assertAdmitted(AdmissionStore store, Session a, Session b) {
        var first = assertInstanceOf(InRaid.class, await(store.view(a)));
        var second = assertInstanceOf(InRaid.class, await(store.view(b)));
        var original = first.receipt();
        assertEquals(PLAN.request(), original.request());
        assertEquals(original.raid(), second.receipt().raid());
        assertEquals(original.ground(), second.receipt().ground());
        assertNotEquals(original.participation(), second.receipt().participation());
        assertNotEquals(original.carried(), second.receipt().carried());
        assertEquals(original, await(store.result(a, PLAN)).orElseThrow());
        assertEquals(second.receipt(), await(store.result(b, PLAN)).orElseThrow());
        var carried = first.carried();
        assertEquals(original.carried(), carried.id());
        assertEquals(1, carried.version());
        assertEquals(7, carried.entries().size());
        assertTrue(second.carried().entries().isEmpty());
        assertTrue(carried.entries().stream().noneMatch(Entry::foundInRaid));
        assertEquals(new Placement(BAG, carried.id(), new Placement.Slot("bag")), find(carried, BAG).placement());
        assertEquals(new Placement(SAFE, carried.id(), new Placement.Slot("secure")), find(carried, SAFE).placement());
        assertEquals(new Placement(CELL, BAG, grid("main", 0)), find(carried, CELL).placement());
        assertEquals(72, find(carried, CELL).item().chargePercent().orElseThrow());
        assertEquals(RIG, find(carried, NESTED).placement().parent());
        assertEquals(SAFE, find(carried, IN_SAFE).placement().parent());
        assertEquals(10, find(carried, NESTED).item().quantity());
        assertEquals(17, find(carried, FLASK).item().remaining());
        assertEquals(92, find(carried, FLASK).item().durability());
        for (var id : List.of(BAG, CELL, SAFE, IN_SAFE, NESTED)) assertEquals(1, find(carried, id).item().version());
        for (var id : List.of(FLASK, RIG)) assertEquals(0, find(carried, id).item().version());
        return original;
    }

    byte[] bytes(UUID player) throws IOException { return Files.readAllBytes(path(player).resolve("inventory.v1")); }
}
