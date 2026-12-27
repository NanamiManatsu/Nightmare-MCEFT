package io.github.nanamimanatsu.packfixture;

import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.domain.Placement.Grid;
import io.github.nanamimanatsu.mceft.domain.Placement.Rotation;
import io.github.nanamimanatsu.mceft.storage.StashService;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

/** Separate, offline process. Neither side needs operator privileges or the fixture on its game classpath. */
public final class PackFixture {
    public static void main(String[] args) throws Exception {
        Path root = Path.of("").toAbsolutePath();
        String name = Files.readString(root.resolve("prepared")).trim();
        if (!name.matches("Pack[0-9a-f]{10}") || Files.notExists(root.resolve("paired")))
            throw new IllegalStateException("Expected an isolated paired pack trial");
        UUID player = UUID.nameUUIDFromBytes(("OfflinePlayer:" + name).getBytes(StandardCharsets.UTF_8));
        var catalog = ItemCatalog.load(root.resolve("builtin"));
        Path seed = root.resolve("initial");
        if (args[0].equals("seed")) {
            Files.createDirectory(seed);
            if (Files.exists(root.resolve("equipped"))) {
                FullStash.seed(seed, catalog, player);
                return;
            }
            try (var service = new StashService(seed, catalog)) {
                var session = service.handle(player, false, null, 0, "enter").view();
                var reply = service.handle(player, true, session.session(), 0, "sample");
                if (!"saved".equals(reply.status()) || reply.view().items().size() != 6)
                    throw new IllegalStateException("Cannot prepare the six standard examples");
            }
            return;
        }
        Path stashes = root.resolve("server/trial/mceft/stashes");
        if (!Files.isRegularFile(root.resolve("server/passed")) || !Files.isDirectory(stashes.resolve(player.toString())))
            throw new IllegalStateException("Expected a completed trial with a persistent stash");
        try (var previous = new StashService(seed, catalog); var current = new StashService(stashes, catalog)) {
            var start = previous.handle(player, false, null, 0, "enter").view();
            var end = current.handle(player, false, null, 0, "enter").view();
            if (Files.exists(root.resolve("equipped"))) {
                FullStash.audit(start, end);
                Files.writeString(root.resolve("verified"), "0 -> 14\n", StandardOpenOption.CREATE_NEW);
                return;
            }
            boolean inventory = Files.exists(root.resolve("inventory"));
            var expected = start.items().stream().map(entry -> {
                if (inventory) {
                    Grid grid = switch (entry.template().key()) {
                        // The case returned to (3,0), leaving the first row's last two columns free.
                        case "mceft:canvas_pack" -> new Grid("main", 8, 0, Rotation.NORMAL);
                        case "mceft:ceramic_bead" -> new Grid("main", 1, 0, Rotation.NORMAL);
                        case "mceft:flask" -> new Grid("main", 0, 0, Rotation.NORMAL);
                        case "mceft:cell" -> new Grid("main", 2, 0, Rotation.NORMAL);
                        case "mceft:safe_case" -> new Grid("main", 3, 0, Rotation.NORMAL);
                        default -> entry.grid();
                    };
                    return new StashService.Entry(entry.id(), entry.template(), entry.quantity(), entry.charge(),
                            null, grid, null, entry.template().key().equals("mceft:flask") ? 40 : entry.remaining(),
                            entry.durability());
                }
                if (!entry.template().key().equals("mceft:canvas_pack")) return entry;
                return new StashService.Entry(entry.id(), entry.template(), entry.quantity(), entry.charge(),
                        null, new Grid("main", 4, 6, Rotation.QUARTER_TURN), null, entry.remaining(), entry.durability());
            }).toList();
            if (end.version() != start.version() + (inventory ? 18 : 1) || !expected.equals(end.items()))
                throw new IllegalStateException("Mismatch in stash commits, identities, coordinates or charges");
            Files.writeString(root.resolve("verified"), start.version() + " -> " + end.version() + "\n",
                    StandardOpenOption.CREATE_NEW);
        }
    }

    private PackFixture() {}
}
