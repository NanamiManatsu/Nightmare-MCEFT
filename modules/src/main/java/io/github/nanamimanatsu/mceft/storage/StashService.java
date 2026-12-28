package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.domain.*;
import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.domain.Parent.RootId;
import io.github.nanamimanatsu.mceft.domain.Placement.Grid;
import io.github.nanamimanatsu.mceft.domain.Placement.Rotation;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

/** Accessed on the server thread. Identity and permission come from the connection. */
public final class StashService implements AutoCloseable {
    private static final Map<String,String> EQUIPMENT = Map.of(
            "mceft:canvas_pack", "bag", "mceft:field_rig", "rig", "mceft:safe_case", "secure");
    private static final Set<String> SLOTS = Set.copyOf(EQUIPMENT.values());
    private static final Layout STASH = new Layout(Map.of("main", new Size(10, 12)), SLOTS);

    public static String equipmentSlot(ItemTemplate template) {
        return template.revision() == 1 && !template.layout().grids().isEmpty() ? EQUIPMENT.get(template.key()) : null;
    }
    private final Map<UUID, Session> active = new HashMap<>();
    private final Path directory;
    private final ItemCatalog catalog;

    public record Entry(UUID id, ItemTemplate template, int quantity, int charge, UUID container, Grid grid, String slot,
                        int remaining, int durability) {}
    public record View(UUID session, long version, Layout layout, List<Entry> items, QuickSlots quickSlots) {
        public View {
            items = List.copyOf(items);
            Objects.requireNonNull(quickSlots);
        }
        public View(UUID session, long version, Layout layout, List<Entry> items) {
            this(session, version, layout, items, QuickSlots.EMPTY);
        }
    }
    public record Reply(String status, View view) {}
    private record Session(UUID token, RaidStore store, PlayerProfile profile) {
        View view() {
            var s = store.snapshot();
            var root = s.root(profile.stashId());
            var entries = entries(s);
            return new View(token, root.version(), root.layout(), entries, store.quickSlots().retain(entries));
        }
    }

    private static List<Entry> entries(InventorySnapshot s) {
        return s.items().values().stream().sorted(Comparator.comparing(i -> i.id().value())).map(i -> {
            var p = s.placementOf(i.id());
            return new Entry(i.id().value(), i.template(), i.quantity(), i.chargePercent().orElse(-1),
                    p.parent() instanceof ItemId parent ? parent.value() : null,
                    p.position() instanceof Grid grid ? grid : null,
                    p.position() instanceof Placement.Slot slot ? slot.name() : null,
                    i.remaining(), i.durability());
        }).toList();
    }

    public StashService(Path directory, ItemCatalog catalog) {
        this.directory = directory;
        this.catalog = catalog;
    }

    private Session open(UUID player) throws IOException {
        Files.createDirectories(directory);
        Path path = directory.resolve(player.toString());
        RaidStore store;
        if (Files.notExists(path)) {
            var profile = new PlayerProfile(UUID.randomUUID(), player, new RootId(UUID.randomUUID()));
            var root = new InventoryRoot(profile.stashId(), new InventoryRoot.Stash(profile.profileId()), STASH, 0);
            store = RaidStore.create(path, new InventorySnapshot(List.of(profile), List.of(), List.of(root),
                    List.of(), List.of()));
        } else {
            store = RaidStore.open(path);
        }
        var s = store.snapshot();
        if (s.profiles().size() != 1 || !s.profiles().getFirst().playerId().equals(player)
                || s.roots().size() != 1 || !s.sessions().isEmpty()
                || s.placements().values().stream().anyMatch(p -> p.position() instanceof Placement.Slot slot
                        && (!(p.parent() instanceof RootId) || !slot.name().equals(equipmentSlot(s.item(p.item()).template()))))) {
            store.close();
            throw new IOException("Unexpected player or unsupported stash");
        }
        return new Session(UUID.randomUUID(), store, s.profiles().getFirst());
    }

    public boolean hasSession(UUID player, UUID token) {
        var session = active.get(player);
        return session != null && session.token.equals(token);
    }

    public Reply handle(UUID player, boolean operator, UUID token, long version, String command) throws IOException {
        var session = active.get(player);
        if ("enter".equals(command)) {
            if (session == null) {
                session = open(player);
                active.put(player, session);
            }
            return new Reply("opened", session.view());
        }
        if (session == null || !session.token.equals(token)) return new Reply("closed", null);
        if ("leave".equals(command)) {
            disconnect(player);
            return new Reply("closed", null);
        }
        if ("list".equals(command)) return new Reply("current", session.view());
        var before = session.store.snapshot();
        var profile = session.profile;
        if (version != before.root(profile.stashId()).version()) return new Reply("stale", session.view());
        var inventory = new Inventory(withEquipmentSlots(before, profile.stashId()));
        var bindings = session.store.quickSlots();
        try {
            if (command.startsWith("bind ") || command.startsWith("unbind ")) {
                var current = session.view();
                var updated = binding(current, command);
                if (updated.equals(current.quickSlots())) return new Reply("current", current);
                var root = before.root(profile.stashId());
                var changed = new InventoryRoot(root.id(), root.scope(), root.layout(), Math.incrementExact(version));
                var next = new InventorySnapshot(before.profiles(), before.sessions().values(), List.of(changed),
                        before.items().values(), before.placements().values());
                session.store.saveStash(before, next, updated);
                return new Reply("saved", session.view());
            }
            if (command.startsWith("quick ")) {
                var args = command.split(" ", -1);
                if (args.length != 4) throw new IllegalArgumentException("Malformed quick use");
                var current = session.view();
                var entry = current.quickSlots().resolve(Integer.parseInt(args[1]), current.items());
                if (!QuickSlots.accessible(entry, current.items()) || !entry.id().toString().equals(args[2]))
                    throw new IllegalArgumentException("Wrong bound item");
                inventory.spend(profile.profileId(), new ItemId(entry.id()), Integer.parseInt(args[3]), 0, version);
            } else if (operator && "sample".equals(command) && version == 0 && before.items().isEmpty()) {
                sample(inventory, profile.stashId());
            } else {
                edit(inventory, profile, version, command);
            }
            if (inventory.snapshot().items().size() > 128) throw new IllegalArgumentException("Prototype limit");
        } catch (IllegalArgumentException | ConcurrentModificationException rejected) {
            return new Reply("rejected", session.view());
        }
        var next = inventory.snapshot();
        if (!bindings.items().isEmpty()) bindings = bindings.retain(entries(next));
        session.store.saveStash(before, next, bindings);
        return new Reply("saved", session.view());
    }

    private static QuickSlots binding(View view, String command) {
        String[] args = command.split(" ", -1);
        if (args.length != 3) throw new IllegalArgumentException("Malformed binding");
        int key = Integer.parseInt(args[1]);
        UUID id = UUID.fromString(args[2]);
        if ("unbind".equals(args[0])) return view.quickSlots().remove(key, id);
        var e = view.items().stream().filter(i -> i.id().equals(id)).findFirst().orElse(null);
        if (!QuickSlots.accessible(e, view.items())) throw new IllegalArgumentException("Unavailable item");
        return view.quickSlots().put(key, id);
    }

    // Upgrade legacy grid-only layouts in the private edit. Only a successful save publishes the change.
    private static InventorySnapshot withEquipmentSlots(InventorySnapshot s, RootId id) {
        var root = s.root(id);
        if (root.layout().slots().containsAll(SLOTS)) return s;
        var slots = new HashSet<>(root.layout().slots());
        slots.addAll(SLOTS);
        var updated = new InventoryRoot(id, root.scope(), new Layout(root.layout().grids(), slots), root.version());
        return new InventorySnapshot(s.profiles(), s.sessions().values(), List.of(updated), s.items().values(), s.placements().values());
    }

    private void sample(Inventory inventory, RootId root) {
        // Fixed built-in revisions only. The client never supplies definitions or grants.
        for (var key : List.of("canvas_pack", "cell", "ceramic_bead", "flask", "field_rig", "safe_case")) {
            var template = catalog.find("mceft:" + key, 1).orElseThrow();
            var item = new ItemInstance(new ItemId(UUID.randomUUID()), template, key.equals("ceramic_bead") ? 8 : 1,
                    key.equals("cell") ? OptionalInt.of(72) : OptionalInt.empty(), 0);
            var s = inventory.snapshot();
            inventory.add(item, root, s.firstFit(item, root, "main"), s.root(root).version());
        }
    }

    private static void edit(Inventory inventory, PlayerProfile profile, long version, String command) {
        var args = command.split(" ", -1);
        var expected = Map.of(profile.stashId(), version);
        if (args.length == 2 && (args[0].equals("equip") || args[0].equals("unequip"))) {
            var s = inventory.snapshot();
            var id = new ItemId(UUID.fromString(args[1]));
            var item = s.item(id);
            String slot = equipmentSlot(item.template());
            var current = s.placementOf(id);
            boolean equip = args[0].equals("equip");
            if (slot == null || !current.parent().equals(profile.stashId())
                    || equip != (current.position() instanceof Grid)) {
                throw new IllegalArgumentException("Invalid equipment transition");
            }
            Placement.Position target = equip ? new Placement.Slot(slot) : s.firstFit(item, profile.stashId(), "main");
            inventory.move(profile.profileId(), new Placement(id, profile.stashId(), target), expected);
            return;
        }
        if (args.length == 3 && args[0].equals("use")) {
            inventory.spend(profile.profileId(), new ItemId(UUID.fromString(args[1])), Integer.parseInt(args[2]), 0, version);
            return;
        }
        if (args.length == 3 && args[0].equals("merge")) {
            inventory.merge(profile.profileId(), new ItemId(UUID.fromString(args[1])),
                    new ItemId(UUID.fromString(args[2])), expected);
            return;
        }
        boolean split = args[0].equals("split");
        if ((!split && !args[0].equals("move")) || args.length != (split ? 8 : 7)) {
            throw new IllegalArgumentException("Malformed operation");
        }
        var item = new ItemId(UUID.fromString(args[1]));
        Parent parent = args[2].equals("root") ? profile.stashId() : new ItemId(UUID.fromString(args[2]));
        var grid = new Grid(args[3], Integer.parseInt(args[4]), Integer.parseInt(args[5]), switch (args[6]) {
            case "0" -> Rotation.NORMAL;
            case "90" -> Rotation.QUARTER_TURN;
            default -> throw new IllegalArgumentException("Invalid rotation");
        });
        if (split) inventory.split(profile.profileId(), item, Integer.parseInt(args[7]), parent, grid, expected);
        else inventory.move(profile.profileId(), new Placement(item, parent, grid), expected);
    }

    public void disconnect(UUID player) throws IOException {
        var session = active.remove(player);
        if (session != null) session.store.close();
    }

    @Override public void close() throws IOException {
        IOException failure = null;
        for (var player : List.copyOf(active.keySet())) {
            try { disconnect(player); }
            catch (IOException ex) {
                if (failure == null) failure = ex;
                else failure.addSuppressed(ex);
            }
        }
        if (failure != null) throw failure;
    }
}
