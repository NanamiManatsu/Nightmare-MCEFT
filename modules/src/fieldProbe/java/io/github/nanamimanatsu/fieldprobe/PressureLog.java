package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.storage.AdmissionMetrics;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.common.world.chunk.ForcedChunkManager;

import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.check;
import static java.nio.file.StandardOpenOption.CREATE_NEW;

/** NeoForge fills its timing rings before ServerTickEvent.Post. Include the post-tick workload separately. */
final class PressureLog {
    // getLoadedChunksCount counts visible holders, including chunks still being generated.
    // Track the actual full-chunk lifecycle from before the spawn area is prepared.
    private static final Map<ServerLevel, Integer> loaded = new ConcurrentHashMap<>();

    static void watchChunks() {
        NeoForge.EVENT_BUS.addListener((ChunkEvent.Load e) -> chunk(e, 1));
        NeoForge.EVENT_BUS.addListener((ChunkEvent.Unload e) -> chunk(e, -1));
    }

    private static void chunk(ChunkEvent event, int delta) {
        if (event.getChunk() instanceof LevelChunk && event.getLevel() instanceof ServerLevel level) {
            loaded.merge(level, delta, Integer::sum);
        }
    }

    private final MinecraftServer server;
    private final Path dir;
    private final AdmissionMetrics meter;
    private final List<ServerLevel> levels = new ArrayList<>();
    private final StringBuilder ticks = new StringBuilder();
    private final StringBuilder samples = new StringBuilder();
    private final StringBuilder transitions = new StringBuilder("tick\tphase\tns\n");
    private final StringBuilder windows = new StringBuilder();
    private int previous;
    private long last;

    void beginTransition() { last = System.nanoTime(); }

    void mark(String phase) {
        if (last == 0) return;
        long now = System.nanoTime();
        transitions.append(server.getTickCount()).append('\t').append(phase).append('\t').append(now - last).append('\n');
        last = now;
    }

    void endTransition() { last = 0; }

    void window(int slot, long begin, int bound) {
        long finish = System.nanoTime();
        windows.append(server.getTickCount()).append('\t').append(slot).append('\t').append(begin)
                .append('\t').append(finish).append('\t').append(bound).append('\n');
    }

    PressureLog(MinecraftServer server, Path dir, AdmissionMetrics meter) {
        this.server = server;
        this.dir = dir;
        this.meter = meter;
        server.getAllLevels().forEach(levels::add);
        levels.sort(Comparator.comparing(PressureLog::name));
    }

    private static String name(ServerLevel level) { return level.dimension().location().toString(); }

    void start(String mode, int warm, int count) throws IOException {
        var players = server.getPlayerList();
        var runtime = Runtime.getRuntime();
        check(server.tickRateManager().tickrate() == 20 && players.getViewDistance() == 3
                && players.getSimulationDistance() == 3, "C35 changed clock or distance");
        check(runtime.availableProcessors() == 4 && runtime.maxMemory() == (2L << 30)
                && server.overworld().getSeed() == 229035L, "C35 changed CPU, heap or world seed");
        var setup = mode + "\t" + warm + "\t" + count + "\t" + runtime.availableProcessors() + "\t" + runtime.maxMemory();
        Files.writeString(dir.resolve("pressure.tsv"), setup + "\n", CREATE_NEW);
        Files.writeString(dir.resolve("pressure.pid"), Long.toString(ProcessHandle.current().pid()), CREATE_NEW);
        ticks.append("tick\twallMs\tstartNs\ttotalNs\tgameNs\tworkNs\twaiting\toldestNs\trequests")
                .append("\twaitNs\tcommits\tcommitNs\tmaxCommitNs\tonline\trooms\tbodies\toffline\tdeliveries\tretired");
        for (var level : levels) ticks.append('\t').append(name(level));
        ticks.append('\n');
        samples.append("tick\tlevel\tplayers\tentities\tai\tholders\tloaded\tvanilla\tforced\theap\tgcMs\n");
        // Pre-allocate for the whole observation. No disk writes or rolling-buffer recomputation mid-sample.
        ticks.ensureCapacity((warm + count) * (180 + 12 * levels.size()));
        samples.ensureCapacity((warm + count) / 20 * levels.size() * 96);
        previous = server.getTickCount();
        meter.drain();
    }

    void record(long start, long post, int index, int rooms, int bodies, int offline, int deliveries, int retired) {
        long stop = System.nanoTime();
        int now = server.getTickCount();
        check(now == ++previous && server.tickRateManager().tickrate() == 20, "C35 discontinuous ticks");
        int slot = now % 100;
        var costs = meter.drain();
        ticks.append(now).append('\t').append(System.currentTimeMillis()).append('\t').append(start)
                .append('\t').append(stop - start).append('\t').append(server.getTickTimesNanos()[slot])
                .append('\t').append(stop - post).append('\t').append(costs.waiting()).append('\t').append(costs.oldestNanos())
                .append('\t').append(costs.started()).append('\t').append(costs.maxWaitNanos()).append('\t').append(costs.commits())
                .append('\t').append(costs.commitNanos()).append('\t').append(costs.maxCommitNanos()).append('\t').append(server.getPlayerCount())
                .append('\t').append(rooms).append('\t').append(bodies).append('\t').append(offline)
                .append('\t').append(deliveries).append('\t').append(retired);
        for (var level : levels) ticks.append('\t').append(server.getTickTime(level.dimension())[slot]);
        ticks.append('\n');
        if (index % 20 == 1) sample(now);
    }

    private void sample(int tick) {
        var rt = Runtime.getRuntime();
        long heap = rt.totalMemory() - rt.freeMemory();
        long gc = 0;
        for (var bean : ManagementFactory.getGarbageCollectorMXBeans()) gc += bean.getCollectionTime();
        for (var level : levels) {
            int count = 0, ai = 0;
            for (var e : level.getAllEntities()) {
                if (!e.isAlive()) continue;
                count++;
                if (e instanceof Mob mob && !mob.isNoAi()) ai++;
            }
            samples.append(tick).append('\t').append(name(level)).append('\t').append(level.players().size())
                    .append('\t').append(count).append('\t').append(ai).append('\t').append(level.getChunkSource().getLoadedChunksCount())
                    .append('\t').append(loaded.getOrDefault(level, 0)).append('\t').append(level.getForcedChunks().size()).append('\t').append(ForcedChunkManager.hasForcedChunks(level) ? 1 : 0)
                    .append('\t').append(heap).append('\t').append(gc).append('\n');
        }
    }

    void finish(long nextStart) throws IOException {
        Files.writeString(dir.resolve("ticks.tsv"), ticks, CREATE_NEW);
        Files.writeString(dir.resolve("levels.tsv"), samples, CREATE_NEW);
        Files.writeString(dir.resolve("transitions.tsv"), transitions, CREATE_NEW);
        if (!windows.isEmpty()) {
            Files.writeString(dir.resolve("handover.tsv"), "tick\tslot\tbeginNs\tfinishNs\tbound\n" + windows, CREATE_NEW);
        }
        Files.writeString(dir.resolve("end.ns"), Long.toString(nextStart), CREATE_NEW);
    }
}
