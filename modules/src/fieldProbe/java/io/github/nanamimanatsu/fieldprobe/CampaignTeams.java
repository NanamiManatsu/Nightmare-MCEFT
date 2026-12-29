package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.domain.*;
import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.storage.*;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;
import static io.github.nanamimanatsu.fieldprobe.TrialTeams.id;

/** Two pairs on the same geometry. The first pair queues a second time using the same profiles. */
record CampaignTeams(AdmissionStore store, java.util.function.IntFunction<UUID> account) {
    CampaignTeams(AdmissionStore store) { this(store, TrialTeams::id); }

    static final long DEFAULT_FUNDS = 100_000;
    static final ItemId BAG = new ItemId(id(12)), CELL = new ItemId(id(13)), RIG = new ItemId(id(32));

    static List<ItemId> filler() {
        var ids = new ArrayList<ItemId>();
        for (int i = 0; i < 6; i++) ids.add(new ItemId(id(400 + i)));
        return List.copyOf(ids);
    }

    private static ItemInstance item(ItemCatalog catalog, ItemId id, String key) {
        var type = catalog.latest("mceft:" + key).orElseThrow();
        return new ItemInstance(id, type, type.maxStack(), id.equals(CELL) ? OptionalInt.of(72) : OptionalInt.empty(), 0);
    }

    void seed(Path directory, ItemCatalog catalog) throws IOException {
        seed(directory, catalog, DEFAULT_FUNDS);
    }

    void seed(Path directory, ItemCatalog catalog, long funding) throws IOException {
        seed(directory, catalog, funding, NavigationLoadout.OFF);
    }

    void seed(Path directory, ItemCatalog catalog, long funding, NavigationLoadout loadout) throws IOException {
        seed(directory, catalog, funding, loadout, false);
    }

    void seed(Path directory, ItemCatalog catalog, long funding, NavigationLoadout loadout, boolean fullLeader) throws IOException {
        var copies = new ArrayList<PreparationCopy>();
        for (int i = 1; i <= 4; i++) {
            var path = directory.resolve("preparation-" + i);
            var root = new Parent.RootId(id(200 + i));
            var profile = new PlayerProfile(id(100 + i), account.apply(i), root);
            var layout = new Layout(Map.of("main", new Size(i == 3 ? 3 : 2, 3)), Set.of("bag", "rig", "secure"));
            var stash = new InventoryRoot(root, new InventoryRoot.Stash(profile.profileId()), layout, 0);
            var items = new ArrayList<ItemInstance>();
            var places = new ArrayList<Placement>();
            if (i == 1) {
                items.add(item(catalog, BAG, "canvas_pack"));
                items.add(item(catalog, CELL, "cell"));
                places.add(new Placement(BAG, root, new Placement.Slot("bag")));
                places.add(new Placement(CELL, BAG, new Placement.Grid("main", 0, 0, Placement.Rotation.NORMAL)));
                loadout.supply(catalog, root, items, places);
            }
            if (i == (fullLeader ? 1 : 2)) {
                int n = 0;
                for (var piece : filler()) {
                    items.add(item(catalog, piece, "ceramic_bead"));
                    places.add(new Placement(piece, root, new Placement.Grid("main", n % 2, n / 2, Placement.Rotation.NORMAL)));
                    n++;
                }
            } else if (i == 3) {
                items.add(item(catalog, RIG, "field_rig"));
                places.add(new Placement(RIG, root, new Placement.Slot("rig")));
            }
            var snapshot = new InventorySnapshot(List.of(profile), List.of(), List.of(stash), items, places);
            try (var source = RaidStore.create(path, snapshot)) {
                check(source.snapshot().sessions().isEmpty(), "preparation is already in use");
            }
            copies.add(PreparationCopy.read(path, account.apply(i), i == 1 ? Set.of(BAG, CELL) : Set.of()));
        }
        check(await(store.importCopies(copies)) == 4, "expected four new profiles");
        for (int i = 1; i <= 4; i++) await(store.insurance().setup(account.apply(i), funding, 1, true));
    }

    Session login(int n) { return await(store.connect(account.apply(n))); }

    TrialTeams.Pair boundary(int leader) {
        var plan = new Plan(id(1340 + leader), FieldTemplate.DEPOT.map(), Shift.FIRST,
                new Member(account.apply(leader), 0), new Member(account.apply(leader + 1), 0));
        var a = login(leader);
        var b = login(leader + 1);
        if (leader == 1) {
            var funds = store.insurance();
            check(await(funds.balance(a)) == 20, "wrong opening balance");
            var q = await(funds.quote(a, Insurance.Trader.PRAPOR, List.of(CELL)));
            check(q.total() == 5, "wrong price");
            var purchase = await(funds.buy(a, id(1345), q));
            check(purchase.equals(await(funds.buy(a, id(1345), q))) && await(funds.balance(a)) == 15
                    && await(funds.balance(b)) == 20, "double charge");
        }
        await(store.ready(a, plan));
        await(store.ready(b, plan));
        return new TrialTeams.Pair(plan, a, b);
    }

    TrialTeams.Pair pair(int leader, int number) {
        long version = number == 2 ? 2 : 0;
        var plan = new Plan(id(700 + 10 * leader + number), FieldTemplate.DEPOT.map(), Shift.FIRST,
                new Member(account.apply(leader), version), new Member(account.apply(leader + 1), version));
        var a = login(leader);
        var b = login(leader + 1);
        var service = store.insurance();
        var policy = number == 2 ? b : a;
        var selection = leader == 1 ? List.of(BAG, CELL) : List.of(RIG);
        var quote = await(service.quote(policy, Insurance.Trader.JAEGER, selection));
        check(quote.total() > 0 && quote.returnsEnabled(), "wrong coverage");
        await(service.buy(policy, id(800 + 10 * leader + number), quote));
        await(store.ready(a, plan));
        await(store.ready(b, plan));
        return new TrialTeams.Pair(plan, a, b);
    }

    static Entry find(Stock s, ItemId item) {
        return s.entries().stream().filter(e -> e.item().id().equals(item)).findFirst().orElseThrow();
    }

    static void intact(Stock s) {
        var bag = find(s, BAG);
        var cell = find(s, CELL);
        check(bag.placement().parent().equals(s.id()) && cell.placement().parent().equals(BAG)
                && cell.item().chargePercent().orElseThrow() == 72 && !bag.foundInRaid() && !cell.foundInRaid(),
                "pack identity, parent, charge or mark changed");
    }
}
