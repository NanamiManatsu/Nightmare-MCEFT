package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerAboutToStartEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

import static io.github.nanamimanatsu.mceft.storage.FieldTemplate.*;

/** Dedicated development service. A single successful run is one stage, never an implicit reset. */
@Mod("mceft_fields")
public final class FieldProbe {
    private final FieldTickets tickets = new FieldTickets();
    private final Path dir = Path.of(System.getProperty("mceft.field.server"));
    private final String step = System.getProperty("mceft.field.step");
    private AdmissionStore store;
    private FieldScenario trial;
    private boolean passed;
    private int ticks;

    public FieldProbe(IEventBus bus) {
        bus.addListener(tickets::register);
        NeoForge.EVENT_BUS.addListener(FieldRoster::changed);
        NeoForge.EVENT_BUS.addListener(this::open);
        NeoForge.EVENT_BUS.addListener(this::start);
        NeoForge.EVENT_BUS.addListener(this::tick);
        NeoForge.EVENT_BUS.addListener(this::stopped);
    }

    static void check(boolean ok, String what) {
        if (!ok) throw new IllegalStateException("A2 " + what);
    }

    // The deterministic test harness synchronizes small probes. Not a production server tick adapter.
    static <T> T await(CompletionStage<T> result) {
        return result.toCompletableFuture().orTimeout(10, TimeUnit.SECONDS).join();
    }

    private void open(ServerAboutToStartEvent event) {
        var server = event.getServer();
        check(server.isDedicatedServer() && server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize()
                .equals(dir.resolve("trial")), "wrong field run folder");
        try {
            var file = dir.resolve("fields.sqlite");
            var catalog = ItemCatalog.load(dir.resolve("templates"));
            store = step.equals("prepare") ? AdmissionStore.createFields(file, catalog, 32)
                    : AdmissionStore.openFields(file, catalog, 32);
            tickets.bind(store.fields());
            if (step.equals("prepare")) new TrialTeams(store).seed(dir);
        } catch (Exception ex) {
            throw new IllegalStateException("A2 startup failed", ex);
        }
    }

    private TrialGround ground(MinecraftServer server, String site) {
        var key = server.levelKeys().stream().filter(k -> k.location().toString().equals(site)).findFirst().orElseThrow();
        return new TrialGround(server.getLevel(key), store.fields(), tickets);
    }

    private void start(ServerStartedEvent event) {
        var server = event.getServer();
        WaitingArea.build(server.overworld());
        trial = new FieldScenario(server, store, tickets, ground(server, WEST), ground(server, EAST));
    }

    private void tick(ServerTickEvent.Post event) {
        if (trial == null) return;
        try {
            check(++ticks < 600, "trial timed out");
            if (!trial.test(step)) return;
            passed = true;
        } catch (Exception | AssertionError failure) {
            LogUtils.getLogger().error("A2 stage failed: " + step, failure);
        }
        trial = null;
        event.getServer().halt(false);
    }

    private void stopped(ServerStoppedEvent event) {
        try {
            if (store != null) store.close();
            if (passed) {
                Files.writeString(dir.resolve(step + ".ok"), step, StandardOpenOption.CREATE_NEW);
                LogUtils.getLogger().info("A2 {} PASS after {} server ticks", step, ticks);
            }
        } catch (Exception ex) {
            throw new IllegalStateException("A2 close failed", ex);
        }
    }
}
