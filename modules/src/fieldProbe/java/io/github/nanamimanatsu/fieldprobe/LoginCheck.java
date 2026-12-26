package io.github.nanamimanatsu.fieldprobe;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.game.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.check;
import static io.github.nanamimanatsu.fieldprobe.WaitingArea.FEET;

/** Synthetic player only, in the dedicated trial folder. Never open the operator's player files. */
final class LoginCheck {
    private final MinecraftServer server;
    private final GameProfile profile;
    private final Path primary, backup;

    LoginCheck(MinecraftServer server, UUID player) {
        this.server = server;
        profile = new GameProfile(player, "TrialReturn");
        var data = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
        primary = data.resolve(player + ".dat");
        backup = data.resolve(player + ".dat_old");
    }

    private static void savedOutside(Path file) throws IOException {
        CompoundTag tag = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
        var pos = tag.getList("Pos", Tag.TAG_DOUBLE);
        check(tag.getString("Dimension").equals("minecraft:overworld") && pos.getDouble(0) == FEET.getX() + 0.5
                && pos.getDouble(1) == FEET.getY() && pos.getDouble(2) == FEET.getZ() + 0.5, "unsafe save");
    }

    void saveInField(ServerLevel site) throws IOException {
        CompoundTag legacy;
        try (var p = new ProbePlayer(server, profile)) {
            p.player.teleportTo(site, 6.5, 64, 7.5, 0, 0);
            check(p.player.serverLevel() == site, "not inside trial dimension");
            legacy = p.player.saveWithoutId(new CompoundTag());
            check(legacy.getString("Dimension").equals(site.dimension().location().toString()), "missing raw dimension");
            server.getPlayerList().saveAll();
            savedOutside(primary);
            check(p.player.level() == site && p.player.getX() == 6.5, "save moved live character");
        }
        savedOutside(primary);
        savedOutside(backup);
        // Emulate an old server's unsafe save. Exercise this file only after the field has been reused.
        legacy.putString("SpawnDimension", site.dimension().location().toString());
        legacy.putInt("SpawnX", 6);
        legacy.putInt("SpawnY", 64);
        legacy.putInt("SpawnZ", 7);
        NbtIo.writeCompressed(legacy, primary);
        LogUtils.getLogger().info("A2 saveAll + logout saved outside the field; staged legacy primary");
    }

    private void returnOnce(ServerLevel reused) {
        try (var p = new ProbePlayer(server, profile)) {
            var login = p.first(ClientboundLoginPacket.class);
            var first = p.first(ClientboundPlayerPositionPacket.class);
            check(login.commonPlayerSpawnInfo().dimension() == Level.OVERWORLD
                    && p.player.serverLevel() == server.overworld() && p.player.getRespawnDimension() == Level.OVERWORLD
                    && p.player.getRespawnPosition() == null && reused.getEntity(profile.getId()) == null,
                    "initial world or respawn leaked a field");
            check(first.getX() == FEET.getX() + 0.5 && first.getY() == FEET.getY() && first.getZ() == FEET.getZ() + 0.5,
                    "initial coordinates leaked a field");
        }
    }

    void whileActive(ServerLevel site) throws IOException {
        var legacy = NbtIo.readCompressed(primary, NbtAccounter.unlimitedHeap());
        returnOnce(site);
        savedOutside(primary);
        NbtIo.writeCompressed(legacy, primary);
    }

    void afterReuse(TrialGround current, TrialGround other, UUID occupant) throws IOException {
        var reused = current.level;
        try (var watcher = new ProbePlayer(server, new GameProfile(occupant, "TrialObserver"))) {
            watcher.player.teleportTo(reused, 5.5, 64, 7.5, 0, 0);
            check(watcher.player.serverLevel() == reused, "observer not in reused dimension");
            watcher.clearPackets();
            checkLegacyFiles(reused);
            check(!watcher.saw(ClientboundAddEntityPacket.class) && !watcher.saw(ClientboundSoundPacket.class)
                    && !watcher.saw(ClientboundSoundEntityPacket.class), "new occupant saw an old login entity or sound");
            check(!watcher.saw(ClientboundPlayerInfoUpdatePacket.class)
                    && !watcher.saw(ClientboundPlayerInfoRemovePacket.class)
                    && !watcher.saw(ClientboundSystemChatPacket.class), "global roster or login notice leaked to field");
            checkPeers(watcher, current, other);
            LogUtils.getLogger().info("A2 observer: no foreign entity, sound, roster or login notice; same-site peer visible");
        }
    }

    private void checkPeers(ProbePlayer watcher, TrialGround current, TrialGround other) {
        var site = current.level;
        var peerProfile = new GameProfile(TrialTeams.id(1001), "TrialPeer");
        try (var peer = new ProbePlayer(server, peerProfile)) {
            var watcherProfile = watcher.player.getGameProfile();
            check(!peer.listed(watcherProfile) && !watcher.listed(peerProfile), "lobby saw a field roster");
            var update = new ClientboundPlayerInfoUpdatePacket(
                    EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LATENCY),
                    List.of(peer.player, watcher.player));
            server.getPlayerList().broadcastAll(update);
            check(watcher.listed(watcherProfile) && !watcher.listed(peerProfile), "periodic list leaked lobby player");
            watcher.clearPackets();
            peer.clearPackets();
            peer.player.teleportTo(other.level, 5.5, 64, 7.5, 0, 0);
            check(peer.player.serverLevel() == other.level && peer.player.position().equals(watcher.player.position()),
                    "observers not at identical coordinates");
            watcher.clearPackets();
            peer.clearPackets();
            server.getPlayerList().broadcastAll(update);
            check(!watcher.listed(peerProfile) && !peer.listed(watcherProfile), "list crossed two active fields");
            server.getPlayerList().broadcast(null, 3.5, 64, 7.5, 16, site.dimension(),
                    new ClientboundBlockUpdatePacket(site, current.door));
            check(watcher.first(ClientboundBlockUpdatePacket.class).getPos().equals(current.door)
                    && !peer.saw(ClientboundBlockUpdatePacket.class), "door update crossed two fields");
            peer.player.teleportTo(site, 6.5, 64, 7.5, 0, 0);
            check(peer.listed(watcherProfile) && watcher.listed(peerProfile), "missing same-field peer");
            peer.player.teleportTo(server.overworld(), 0.5, 80, 0.5, 0, 0);
            check(watcher.first(ClientboundPlayerInfoRemovePacket.class).profileIds().contains(peerProfile.getId())
                    && peer.first(ClientboundPlayerInfoRemovePacket.class).profileIds().contains(watcherProfile.getId()),
                    "stale roster on exit");
        }
    }

    private void checkLegacyFiles(ServerLevel reused) throws IOException {
        var legacy = NbtIo.readCompressed(primary, NbtAccounter.unlimitedHeap());
        check(legacy.getString("Dimension").equals(reused.dimension().location().toString()), "wrong legacy file");
        returnOnce(reused);
        savedOutside(primary);
        Files.move(primary, primary.resolveSibling(profile.getId() + ".safe"));
        NbtIo.writeCompressed(legacy, backup);
        returnOnce(reused);
        legacy.putString("Dimension", "mceft_fields:removed");
        NbtIo.writeCompressed(legacy, primary);
        returnOnce(reused);
        savedOutside(primary);
        LogUtils.getLogger().info("A2 first login + position packets safe for primary, backup and removed dimension");
    }
}
