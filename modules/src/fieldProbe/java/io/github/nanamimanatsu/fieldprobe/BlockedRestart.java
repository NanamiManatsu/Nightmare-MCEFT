package io.github.nanamimanatsu.fieldprobe;

import com.mojang.authlib.GameProfile;
import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.storage.FieldRun;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.check;
import static io.github.nanamimanatsu.fieldprobe.TrialTeams.id;

/** Only exercises synthetic connections in a C26 child. The marker selects assertions, never a login point. */
final class BlockedRestart {
    private static final BlockPos ORIGINAL = WaitingArea.FEET.west().above();
    private static final BlockPos SPARE = WaitingArea.FEET.above();
    private static final BlockPos SUPPORT = WaitingArea.FEET.below();

    private BlockedRestart() {}

    static void obstruct(MinecraftServer server, Path dir) throws IOException {
        var lobby = server.overworld();
        for (var p : List.of(ORIGINAL, SPARE))
            check(lobby.isEmptyBlock(p) && lobby.setBlockAndUpdate(p, Blocks.STONE.defaultBlockState()), "not clear");
        check(lobby.getBlockState(SUPPORT).is(Blocks.STONE)
                && lobby.setBlockAndUpdate(SUPPORT, Blocks.AIR.defaultBlockState()), "test floor unchanged");
        Files.createFile(dir.resolve("cut.blocked"));
        LogUtils.getLogger().info("C32 before interruption: both head spaces blocked, waiting floor absent");
    }

    static boolean requested(MinecraftServer server) {
        return Files.isRegularFile(server.getWorldPath(LevelResource.ROOT).normalize().resolveSibling("cut.blocked"));
    }

    static void checkLater(ServerPlayer player) {
        check(player.getOffhandItem().getHoverName().getString().equals("AfterCut"),
                "return overwrote newer progress");
    }

    private static void denied(MinecraftServer server, ProbePlayer peer) {
        var profile = new GameProfile(id(1), "Host1");
        peer.clearPackets();
        try (var retry = new ProbePlayer(server, profile)) {
            check(!retry.saw(ClientboundLoginPacket.class) && !retry.saw(ClientboundPlayerPositionPacket.class)
                    && retry.saw(ClientboundDisconnectPacket.class) && !retry.isConnected()
                    && server.getPlayerList().getPlayer(id(1)) == null && server.overworld().getEntity(id(1)) == null
                    && server.getPlayerList().getPlayer(id(3)) == peer.player && !peer.listed(profile),
                    "blocked account entered or unaffected account disconnected");
        }
        BoundaryPlayers.home(peer.player, 3, false);
        HostTransfers.capture(peer.player).exercise(false);
    }

    static boolean exercise(MinecraftServer server, BoundaryPlayers host, TrialGround ground, FieldRun run)
            throws IOException {
        if (!requested(server)) return false;
        var lobby = server.overworld();
        check(lobby.getBlockState(ORIGINAL).is(Blocks.STONE) && lobby.getBlockState(SPARE).is(Blocks.STONE)
                && lobby.isEmptyBlock(SUPPORT), "restart rewrote damaged waiting area");
        var body = run.scene().bodies().getFirst();
        var proxy = ground.level.getEntity(body.participation());
        boolean live = body.outcome() == FieldRun.Outcome.ALIVE;
        check((proxy != null) == live, "wrong actor before blocked retry");
        var folder = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
        var primary = folder.resolve(id(1) + ".dat");
        var backup = folder.resolve(id(1) + ".dat_old");
        byte[] latest = Files.readAllBytes(primary), old = Files.readAllBytes(backup);
        check(host.saved(1).contains(HostState.PENDING), "unprotected host file");
        try (var peer = host.login(3)) {
            denied(server, peer);
            check(lobby.setBlockAndUpdate(SPARE, Blocks.AIR.defaultBlockState()), "failed to clear headroom");
            denied(server, peer); // Clearing the obstruction does not repair a missing floor.
            server.getPlayerList().saveAll();
            check(Arrays.equals(latest, Files.readAllBytes(primary)) && Arrays.equals(old, Files.readAllBytes(backup))
                    && ground.read().equals(run) && proxy == ground.level.getEntity(body.participation()),
                    "rejected login changed the saved host or field");
            ground.verify(run);
            LogUtils.getLogger().info("C32 {}: refused twice, peer active, primary/backup intact, proxy={}",
                    body.outcome(), live);
            // Exercise both permitted destinations across cases. The other point is still unsafe.
            var point = live ? SUPPORT : ORIGINAL;
            check(lobby.setBlockAndUpdate(point, (live ? Blocks.STONE : Blocks.AIR).defaultBlockState()),
                    "first repair did not change the world");
            try (var rejoined = host.login(1)) {
                var p = rejoined.player;
                double x = live ? .5 : -.5;
                var position = rejoined.first(ClientboundPlayerPositionPacket.class);
                check(position.getX() == x && position.getY() == 80 && position.getZ() == .5
                        && p.getOffhandItem().getHoverName().getString().equals("BeforeCut"),
                        "first host position or hand changed");
                BoundaryPlayers.checkHome(p, 1, false, x, id(1));
                var other = live ? ORIGINAL : SUPPORT;
                check(lobby.setBlockAndUpdate(other, (live ? Blocks.AIR : Blocks.STONE).defaultBlockState()),
                        "second repair did not change the world");
                if (live) p.teleportTo(lobby, -.5, 80, .5, 30, 0);
                p.getOffhandItem().set(DataComponents.CUSTOM_NAME, Component.literal("AfterCut"));
                server.getPlayerList().saveAll();
                check(!host.saved(1).contains(HostState.PENDING), "ordinary host save retained pending return");
                LogUtils.getLogger().info("C32 first login x={} y=80 z=0.5, BeforeCut -> AfterCut", x);
            }
        }
        check(ground.read().equals(run) && proxy == ground.level.getEntity(body.participation()),
                "unrelated host login changed field");
        return true;
    }
}
