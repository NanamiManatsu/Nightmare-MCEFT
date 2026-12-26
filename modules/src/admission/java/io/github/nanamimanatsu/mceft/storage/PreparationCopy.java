package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.domain.InventorySnapshot;
import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.domain.Parent.RootId;
import io.github.nanamimanatsu.mceft.domain.Placement;
import io.github.nanamimanatsu.mceft.domain.PlayerProfile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** A sealed, offline copy only. No locks, writes or conversion of a live player's files. */
public final class PreparationCopy {
    final PlayerProfile profile;
    final InventorySnapshot inventory;
    final Set<ItemId> marked;
    final String source;

    private PreparationCopy(InventorySnapshot inventory, Set<ItemId> marked, String checksum) {
        this.profile = inventory.profiles().getFirst();
        this.inventory = inventory;
        this.marked = Set.copyOf(marked);
        this.source = checksum + "/" + this.marked.stream().map(id -> id.value().toString()).sorted().toList();
    }

    /** v1 has no found-in-raid field. Only the synthetic fixture supplies a separate set of markers. */
    public static PreparationCopy read(Path directory, UUID expectedPlayer, Set<ItemId> marked) throws IOException {
        Path file = directory.resolve("inventory.v1");
        List<String> before = Files.readAllLines(file);
        var data = new SnapshotFile(directory, () -> {}).read();
        var snapshot = data.snapshot();
        if (!before.equals(Files.readAllLines(file)) || before.size() != 3
                || snapshot.profiles().size() != 1 || snapshot.roots().size() != 1
                || !snapshot.sessions().isEmpty() || !data.receipts().isEmpty()
                || !snapshot.profiles().getFirst().playerId().equals(expectedPlayer)
                || !snapshot.items().keySet().containsAll(marked)) {
            throw new IOException("Expected a stable, single-player preparation copy");
        }
        for (var p : snapshot.placements().values()) {
            if (p.position() instanceof Placement.Slot slot && (!(p.parent() instanceof RootId)
                    || !slot.name().equals(StashService.equipmentSlot(snapshot.item(p.item()).template())))) {
                throw new IOException("Unsupported equipment slot");
            }
        }
        return new PreparationCopy(snapshot, marked, before.get(2));
    }

    void requireCatalog(ItemCatalog catalog) {
        for (var item : inventory.items().values()) {
            var t = item.template();
            if (catalog.find(t.key(), t.revision()).filter(t::equals).isEmpty()) {
                throw new IllegalArgumentException("Missing or changed template " + t.key());
            }
        }
    }
}
