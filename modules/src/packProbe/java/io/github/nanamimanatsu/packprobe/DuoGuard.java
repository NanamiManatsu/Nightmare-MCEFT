package io.github.nanamimanatsu.packprobe;


import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.*;

/** Canary items exist only in this generated host world. Compare all inventory slots on every server tick. */
final class DuoGuard {
    private final Map<UUID, List<ItemStack>> host = new HashMap<>();
    private int together;

    private static String who(String file) {
        try {
            return Files.readString(PackCheck.ROOT.resolve(file)).trim();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private final List<String> accounts = List.of(who("prepared"), who("partner"));

    static ItemStack marker(boolean first) {
        return first ? new ItemStack(Items.CLAY_BALL, 3) : new ItemStack(Items.STICK, 7);
    }

    void check(MinecraftServer server) {
        if (server.getPlayerCount() == 2) together++;
        for (Player player : server.getPlayerList().getPlayers()) {
            var inv = player.getInventory();
            var before = host.computeIfAbsent(player.getUUID(), key -> {
                int index = accounts.indexOf(player.getGameProfile().getName());
                if (index == -1 || !inv.getItem(3).isEmpty()) throw new IllegalStateException("Expected fresh guest");
                inv.setItem(3, marker(index == 0));
                player.inventoryMenu.broadcastFullState();
                return java.util.stream.IntStream.range(0, inv.getContainerSize())
                        .mapToObj(i -> inv.getItem(i).copy()).toList();
            });
            if (before.size() != inv.getContainerSize()) throw new IllegalStateException("Host inventory resized");
            for (int i = 0; i < before.size(); i++) {
                if (!ItemStack.matches(before.get(i), inv.getItem(i)))
                    throw new IllegalStateException("Host inventory changed in slot " + i);
            }
        }
    }

    void finish() {
        if (host.size() != 2 || together < 20 || !Files.isRegularFile(PackCheck.ROOT.resolve("other/passed")))
            throw new IllegalStateException("Missing second player or no overlap");
        PackCheck.write("together", Integer.toString(together));
    }
}
