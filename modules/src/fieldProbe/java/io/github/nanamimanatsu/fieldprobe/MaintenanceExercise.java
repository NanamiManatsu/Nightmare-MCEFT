package io.github.nanamimanatsu.fieldprobe;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore;
import io.github.nanamimanatsu.mceft.storage.FieldRun;
import io.github.nanamimanatsu.mceft.storage.FieldTemplate;
import io.github.nanamimanatsu.mceft.storage.Maintenance;
import net.minecraft.server.MinecraftServer;

import java.util.UUID;
import java.util.function.Supplier;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;

/** Exercise Brigadier and the persisted clock, with no control channel from the guest. */
final class MaintenanceExercise {
    private static final String MODE = System.getProperty("mceft.trial.maintenance", "off");
    private static final String ROOT = "mceftmaintenance ";
    private final MinecraftServer server;
    private final AdmissionStore store;
    private final UUID id = UUID.randomUUID();
    private Maintenance.Window window;
    private boolean replayed;

    MaintenanceExercise(MinecraftServer server, AdmissionStore store) {
        this.server = server;
        this.store = store;
    }

    static boolean enabled() { return !MODE.equals("off"); }

    static void configure(AdmissionStore store) {
        switch (MODE) {
            case "off", "short", "cutoff" -> {}
            case "long" -> await(store.maintenance().configure(630_000));
            default -> throw new IllegalArgumentException("Unknown maintenance trial");
        }
    }

    private int execute(String command) {
        try {
            return server.getCommands().getDispatcher().execute(ROOT + command, server.createCommandSourceStack());
        } catch (CommandSyntaxException failure) {
            throw new IllegalStateException("Missing operator command", failure);
        }
    }

    void begin(Supplier<FieldRun> current) {
        for (var command : new String[]{"status", "announce", "announce " + id, "reopen " + id}) {
            try {
                server.getCommands().getDispatcher().execute(ROOT + command,
                        server.createCommandSourceStack().withPermission(3));
                throw new IllegalStateException("Unexpected maintenance access");
            } catch (CommandSyntaxException expected) {
                check(expected.getCursor() == 0, "command accessible without authority");
            }
        }
        check(execute("status") == 1 && await(store.maintenance().active()).isEmpty(), "implicit maintenance");
        check(execute("announce " + id) == 1 && execute("status") == 1, "notice command");
        window = await(store.maintenance().active()).orElseThrow();
        var run = current.get();
        long limit = MODE.equals("long") ? Maintenance.LIMIT_MS : FieldTemplate.DEPOT.durationMs();
        check(window.notice().equals(id) && window.targets().size() == 1 && run.maintenance()
                && run.key().raid().equals(window.targets().getFirst().raid())
                && run.remainingMs() == limit && window.targets().getFirst().deadlineMs() == run.deadlineMs(),
                "wrong announced time");
    }

    void replay(Supplier<FieldRun> current) {
        var run = current.get();
        if (replayed || run.scene().elapsedMs() < 1_000) return;
        check(execute("reopen " + id) == 0 && execute("reopen " + UUID.randomUUID()) == 0
                && execute("announce") == 0 && execute("announce " + id) == 1
                && await(store.maintenance().active()).orElseThrow().equals(window) && current.get().equals(run),
                "replaced notice or reset clock");
        replayed = true;
    }

    void finish(FieldRun run) {
        var outcomes = run.scene().bodies().stream().map(FieldRun.Body::outcome).toList();
        check(replayed && run.phase() == FieldRun.Phase.SEALED && run.remainingMs() == 0 && outcomes.size() == 2
                && (MODE.equals("cutoff") ? outcomes.stream().allMatch(o -> o == FieldRun.Outcome.MAINTENANCE_EXIT)
                    : outcomes.contains(FieldRun.Outcome.EXTRACTED) && outcomes.contains(FieldRun.Outcome.MAINTENANCE_EXIT)),
                "wrong live or absent result");
        check(execute("reopen " + id) == 1 && execute("reopen " + id) == 1 && execute("status") == 1
                && await(store.maintenance().active()).isEmpty(), "admissions did not reopen");
        LogUtils.getLogger().info("M3 maintenance PASS mode={} duration={} deadline={} outcomes={} reopened=true",
                MODE, run.clock().durationMs(), run.deadlineMs(), outcomes);
    }
}
