package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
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
@Mod(value = "mceft_fields", dist = net.neoforged.api.distmarker.Dist.DEDICATED_SERVER)
public final class FieldProbe {
    private final FieldTickets tickets = new FieldTickets();
    private final Path dir = Path.of(System.getProperty("mceft.field.server"));
    private final String step = System.getProperty("mceft.field.step");
    private AdmissionStore store;
    private interface Stage { boolean test(String name) throws Exception; }
    private Stage trial;
    private final boolean campaign = java.util.Set.of("exchange", "reenter", "rescue", "reconcile",
            "overlap", "returnTrip", "finalStock").contains(step);
    private final boolean interrupted = java.util.Set.of("cut", "resumeCut", "auditCut").contains(step);
    private final boolean departure = java.util.Set.of("depart", "auditDeparture").contains(step);
    private final boolean latency = java.util.Set.of("latencyWait", "latencyPoll", "auditWait", "auditPoll").contains(step);
    private final boolean boundary = latency || departure || interrupted || java.util.Set.of("isolate", "swapRoles", "home").contains(step);
    private final boolean transfer = TransferWire.enabled(step);
    private final boolean network = PeerHost.single(step) || java.util.Set.of("first", "second", "apart", "rejoin").contains(step);
    private final boolean handoff = "handoff".equals(step);
    private final boolean landing = "landing".equals(step);
    private final boolean pressure = "pressure".equals(step);
    private long tickStart;
    private final boolean motion = pressure || network || handoff || landing || "motion".equals(step);
    private PeerHost peers;
    private boolean passed, initializeLobby;
    private int ticks;

    public FieldProbe(IEventBus bus) {
        bus.addListener(tickets::register);
        if (network && !transfer) {
            var maintenance = new MaintenanceCommands(() -> store, () -> peers);
            NeoForge.EVENT_BUS.addListener((RegisterCommandsEvent event) -> maintenance.register(event.getDispatcher()));
            bus.addListener((net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent event) ->
                    MaintenanceNotice.register(event, ignored -> {}));
        }
        if (transfer) bus.addListener((net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent event) -> {
            TransferWire.register(event, (p, m) -> {
                if (peers instanceof TransferTrial trial) trial.receive(p, m);
                else if (peers instanceof ReturnTrial trial) trial.receive(p, m);
            }, ignored -> {});
            if (ReturnWire.enabled(step)) ReturnWire.register(event,
                    (p, m) -> { if (peers instanceof ReturnTrial trial) trial.receive(p, m); }, ignored -> {});
        });
        else if (network) bus.addListener((net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent event) ->
                PeerProtocol.register(event, (p, m) -> { if (peers != null) peers.intent(p, m); },
                        ignored -> {}, ignored -> {}, ignored -> {}, ignored -> {}));
        if (boundary || motion) PlayerBoundary.install(NeoForge.EVENT_BUS);
        if (motion || departure) NeoForge.EVENT_BUS.addListener(FieldPilot::resize);
        NeoForge.EVENT_BUS.addListener(FieldRoster::changed);
        NeoForge.EVENT_BUS.addListener(this::open);
        NeoForge.EVENT_BUS.addListener(this::start);
        if (pressure) {
            PressureLog.watchChunks();
            NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, (ServerTickEvent.Pre event) -> tickStart = System.nanoTime());
            NeoForge.EVENT_BUS.addListener(EventPriority.LOWEST, this::tick);
        } else NeoForge.EVENT_BUS.addListener(this::tick);
        NeoForge.EVENT_BUS.addListener(this::stopped);
    }

    static void check(boolean ok, String what) {
        if (!ok) throw new IllegalStateException("M3 " + what);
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
            // Only a fresh case creates the ledger. Resuming one must never rebuild its terrain.
            initializeLobby = Files.notExists(file);
            var navigation = NavigationLoadout.prepare(dir, step);
            var catalog = ItemCatalog.load(dir.resolve("templates"));
            if (network) {
                boolean again = java.util.Set.of("second", "sort", "scrap", "reclaim").contains(step);
                if (step.equals("manual") || step.equals("controls")) {
                    store = AdmissionStore.createFieldInventory(file, catalog, 32);
                } else {
                    store = again ? AdmissionStore.openScheduled(file, catalog, 32) : AdmissionStore.createScheduled(file, catalog, 32);
                }
                if (step.equals("controls")) MaintenanceExercise.configure(store);
                if (step.equals("manual")) await(store.maintenance().configure(ManualTrial.DURATION_MS));
                if (!again) PeerHost.accounts(store, step).seed(dir, catalog,
                        step.equals("rejoin") ? 20 : CampaignTeams.DEFAULT_FUNDS, navigation, transfer && !step.equals("postal"));
            } else if (motion) {
                store = AdmissionStore.createScheduled(file, catalog, 32);
                if (pressure) await(store.maintenance().configure(ManualTrial.DURATION_MS));
                new CampaignTeams(store).seed(dir, catalog);
            } else if (boundary) {
                boolean fresh = step.startsWith("latency") || step.equals("isolate") || step.equals("cut") || step.equals("depart");
                store = fresh ? AdmissionStore.createScheduled(file, catalog, 32)
                        : AdmissionStore.openScheduled(file, catalog, 32);
                if (fresh) new CampaignTeams(store).seed(dir, catalog, 20);
            } else if (campaign) {
                store = step.equals("exchange") ? AdmissionStore.createScheduled(file, catalog, 32)
                        : AdmissionStore.openScheduled(file, catalog, 32);
                if (step.equals("exchange")) new CampaignTeams(store).seed(dir, catalog);
            } else {
                store = step.equals("prepare") ? AdmissionStore.createFields(file, catalog, 32)
                        : AdmissionStore.openFields(file, catalog, 32);
            }
            tickets.bind(store.fields());
            if (step.equals("prepare")) new TrialTeams(store).seed(dir);
        } catch (Exception ex) {
            throw new IllegalStateException("M3 startup failed", ex);
        }
    }

    private TrialGround ground(MinecraftServer server, String site) {
        var key = server.levelKeys().stream().filter(k -> k.location().toString().equals(site)).findFirst().orElseThrow();
        return new TrialGround(server.getLevel(key), store.fields(), tickets, motion);
    }

    private void start(ServerStartedEvent event) {
        var server = event.getServer();
        if (initializeLobby) WaitingArea.build(server.overworld());
        var west = ground(server, WEST);
        var east = ground(server, EAST);
        if (network) {
            peers = PeerHost.start(server, dir, step, store, west, east);
            trial = peers::test;
            return;
        }
        if (pressure) {
            var scenario = new PressureTrial(server, store, west, east, dir);
            trial = ignored -> scenario.tick(tickStart);
            return;
        }
        trial = landing ? new LandingScenario(server, store, west, east)::test
                : handoff ? new HandoffScenario(server, store, west, east)::test
                : motion ? new MotionScenario(server, store, west, east)::test
                : departure ? new DepartureScenario(server, store, west, east)::test
                : latency ? new WriterTrial(server, store, west, east, dir)::test
                : boundary ? new BoundaryScenario(server, store, west, east)::test
                : campaign ? new CampaignScenario(store, west, east)::test
                : new FieldScenario(server, store, tickets, west, east)::test;
    }

    private void tick(ServerTickEvent.Post event) {
        if (trial == null) return;
        try {
            if (pressure && ticks % 20 == 0 && Files.exists(dir.resolve("pressure.stop")))
                throw new IllegalStateException("Pressure trial cancelled");
            if (network && ticks % 20 == 0 && Files.exists(dir.resolveSibling("stop")))
                throw new IllegalStateException("Trial cancelled");
            ticks++;
            // Interactive sessions can stay at home after the round. The runner owns the stop signal.
            if (!(peers instanceof ManualTrial)) check(ticks < (pressure ? 9600 : network ? 5200 : 600), "trial timed out");
            if (!trial.test(step)) return;
            passed = true;
        } catch (Exception | AssertionError failure) {
            LogUtils.getLogger().error("M3 stage failed " + step, failure);
        }
        trial = null;
        event.getServer().halt(false);
    }

    private String trialName() {
        if (pressure) return "C35";
        if (ReturnWire.enabled(step)) return "Mail";
        if (transfer) return "SCAV";
        if ("manual".equals(step)) return "C31";
        if ("controls".equals(step)) return "C15";
        if ("rejoin".equals(step)) return "C10";
        if (network) return "C9";
        if (landing) return "C25";
        if (handoff) return "C23";
        if (motion) return "C8";
        if (departure) return "C27";
        if (interrupted) return "C26";
        if (latency) return "C37";
        if (boundary) return "C7";
        return campaign ? "C6" : "A2";
    }

    private void stopped(ServerStoppedEvent event) {
        try {
            if (store != null) store.close();
            if (passed) {
                if (step.equals("home") || step.equals("auditCut")) {
                    boolean death = step.equals("auditCut") && Files.readString(dir.resolve("cut.ready")).equals("death");
                    CampaignAudit.boundary(dir.resolve("fields.sqlite"), death);
                }
                if (step.equals("reconcile") || step.equals("finalStock")) {
                    CampaignAudit.inspect(dir.resolve("fields.sqlite"), step.equals("reconcile"));
                }
                Files.writeString(dir.resolve(step + ".ok"), step, StandardOpenOption.CREATE_NEW);
                LogUtils.getLogger().info("{} {} PASS after {} server ticks", trialName(), step, ticks);
            }
        } catch (Exception ex) {
            throw new IllegalStateException("M3 close failed", ex);
        }
    }
}
