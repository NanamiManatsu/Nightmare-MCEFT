package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.storage.FieldTemplate;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.world.entity.EntityType;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;

import java.util.*;

/** The vanilla roster crosses dimensions. A field is never reusable with a player still inside. */
public final class FieldRoster {
    private final Set<UUID> shown = new HashSet<>();

    private static boolean field(ResourceKey<Level> dimension) {
        return FieldTemplate.SITES.contains(dimension.location().toString());
    }

    private static boolean together(ResourceKey<Level> a, ResourceKey<Level> b) {
        return a.equals(b) || !field(a) && !field(b);
    }

    // A stationary viewer may already have the destination chunk. Tracking then sends a spawn
    // bundle before the dimension-change callback. Vanilla discards that spawn without a profile.
    private boolean prepareSpawn(ServerPlayer viewer, Packet<?> packet) {
        if (packet instanceof ClientboundBundlePacket bundle) {
            for (var child : bundle.subPackets()) if (!prepareSpawn(viewer, child)) return false;
        }
        if (packet instanceof ClientboundAddEntityPacket add && add.getType() == EntityType.PLAYER) {
            var peer = viewer.server.getPlayerList().getPlayer(add.getUUID());
            if (peer == null || peer.getId() != add.getId()
                    || !together(viewer.level().dimension(), peer.level().dimension())) return false;
            if (!shown.contains(peer.getUUID())) {
                viewer.connection.send(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(peer)));
                return shown.contains(peer.getUUID());
            }
        }
        return true;
    }

    public Packet<?> visible(ServerPlayer viewer, Packet<?> packet) {
        if (!prepareSpawn(viewer, packet)) return null;
        var site = viewer.level().dimension();
        if (packet instanceof ClientboundPlayerInfoUpdatePacket info) {
            var allowed = new ArrayList<ServerPlayer>();
            for (var entry : info.entries()) {
                var other = viewer.server.getPlayerList().getPlayer(entry.profileId());
                if (other != null && together(site, other.level().dimension())) {
                    allowed.add(other);
                    if (info.actions().contains(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER)) {
                        shown.add(entry.profileId());
                    }
                }
            }
            if (allowed.isEmpty()) return null;
            return allowed.size() == info.entries().size() ? packet
                    : new ClientboundPlayerInfoUpdatePacket(info.actions(), allowed);
        }
        if (packet instanceof ClientboundPlayerInfoRemovePacket remove) {
            var ids = remove.profileIds().stream().filter(shown::remove).toList();
            return ids.isEmpty() ? null : new ClientboundPlayerInfoRemovePacket(ids);
        }
        if (packet instanceof ClientboundSystemChatPacket chat && field(site)
                && chat.content().getContents() instanceof TranslatableContents message
                && switch (message.getKey()) {
                    case "multiplayer.player.joined", "multiplayer.player.joined.renamed", "multiplayer.player.left" -> true;
                    default -> false;
                }) return null;
        return packet;
    }

    /** Vanilla sends no tab-list delta for a move between worlds. Update both sides of the move. */
    static void changed(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || together(event.getFrom(), event.getTo())) return;
        for (var peer : player.server.getPlayerList().getPlayers()) {
            if (peer == player) continue;
            var site = peer.level().dimension();
            if (together(site, event.getFrom())) {
                player.connection.send(new ClientboundPlayerInfoRemovePacket(List.of(peer.getUUID())));
                peer.connection.send(new ClientboundPlayerInfoRemovePacket(List.of(player.getUUID())));
            } else if (together(site, event.getTo())) {
                player.connection.send(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(peer)));
                peer.connection.send(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(player)));
            }
        }
    }
}
