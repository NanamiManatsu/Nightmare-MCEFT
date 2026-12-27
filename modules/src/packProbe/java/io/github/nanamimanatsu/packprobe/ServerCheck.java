package io.github.nanamimanatsu.packprobe;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.nio.file.Files;

@EventBusSubscriber(modid = PackCheck.ID, value = Dist.DEDICATED_SERVER)
public final class ServerCheck {
    private static boolean joined, stopping;
    private static long deadline;
    private static final DuoGuard duo = PackCheck.DUO ? new DuoGuard() : null;

    @SubscribeEvent
    public static void ready(ServerStartedEvent event) {
        var server = event.getServer();
        if (!"127.0.0.1".equals(server.getLocalIp()) || server.getMaxPlayers() != (duo == null ? 1 : 2))
            throw new IllegalStateException("Not a local test server");
        PackCheck.recordMods();
        deadline = System.nanoTime() + 300_000_000_000L;
        PackCheck.write("port", Integer.toString(server.getPort()));
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (stopping || deadline == 0) return;
        var server = event.getServer();
        if (duo != null) duo.check(server);
        if (server.getPlayerCount() == server.getMaxPlayers()) joined = true;
        boolean done = joined && server.getPlayerCount() == 0;
        if (done || System.nanoTime() >= deadline || Files.exists(PackCheck.ROOT.resolve("stop"))) {
            stopping = true;
            if (done && Files.isRegularFile(PackCheck.ROOT.resolve("client/passed"))) {
                if (duo != null) duo.finish();
                PackCheck.write("passed", "join leave");
            }
            server.halt(false);
        }
    }

    private ServerCheck() {}
}
