package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.storage.AdmissionStore;
import io.github.nanamimanatsu.mceft.storage.CampaignClock;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameRules;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.check;
import static io.github.nanamimanatsu.fieldprobe.TrialTeams.id;

interface PeerHost {
    boolean test(String name);
    // Transfer and return hosts do not have a live field to notify.
    interface Live extends PeerHost {
        boolean running();
        void refreshMaintenance();
    }

    void intent(ServerPlayer player, PeerProtocol.Intent message);

    static boolean single(String phase) {
        return phase.equals("controls") || phase.equals("manual") || TransferWire.enabled(phase);
    }

    static CampaignTeams accounts(AdmissionStore store, String phase) {
        String[] names = System.getProperty("mceft.peers").split(",");
        if (single(phase)) {
            check(names.length == 1, "expected one pack guest");
            return new CampaignTeams(store, n -> n == 1 ? UUIDUtil.createOfflinePlayerUUID(names[0]) : id(n));
        }
        int remote = phase.equals("apart") || phase.equals("rejoin") ? 3 : 2;
        check(names.length == 2 && !names[0].equals(names[1]), "unknown pair");
        return new CampaignTeams(store, n -> n == 1 ? UUIDUtil.createOfflinePlayerUUID(names[0])
                : n == remote ? UUIDUtil.createOfflinePlayerUUID(names[1]) : id(n));
    }

    static PeerHost start(MinecraftServer server, Path dir, String phase, AdmissionStore store,
                          TrialGround west, TrialGround east) {
        check(server.getLocalIp().equals("127.0.0.1") && server.getPort() >= 1024
                && server.getPlayerList().isUsingWhitelist()
                && server.getMaxPlayers() == (single(phase) ? 1 : 2), "loopback only");
        server.overworld().setDefaultSpawnPos(WaitingArea.FEET.east(), 0);
        server.getGameRules().getRule(GameRules.RULE_SPAWN_RADIUS).set(0, server);
        server.getGameRules().getRule(GameRules.RULE_DOMOBSPAWNING).set(false, server);
        server.getGameRules().getRule(GameRules.RULE_NATURAL_REGENERATION).set(false, server);
        CampaignClock.bind(store, CampaignClock.START + (phase.equals("second") ? 60 : 0));
        try {
            Files.writeString(dir.resolveSibling(phase + ".port"), Integer.toString(server.getPort()),
                    StandardOpenOption.CREATE_NEW);
        } catch (IOException ex) {
            throw new IllegalStateException("Cannot announce trial", ex);
        }
        com.mojang.logging.LogUtils.getLogger().info(server.getMaxPlayers() == 1 ? "M3 waiting for one local client {}" : "M3 waiting for two local clients {}", phase);
        if (phase.equals("manual")) return new ManualTrial(server, dir, store, west, east);
        if (ReturnWire.enabled(phase)) return new ReturnTrial(server, phase, store, west, east);
        if (TransferWire.enabled(phase)) return new TransferTrial(server, phase, store, west, east);
        return phase.equals("rejoin") ? new RecoveryTrial(server, store, west, east)
                : new PeerScenario(server, dir, phase, store, west, east);
    }
}
