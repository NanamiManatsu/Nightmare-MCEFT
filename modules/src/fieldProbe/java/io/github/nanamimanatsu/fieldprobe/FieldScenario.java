package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.FieldWire;
import io.github.nanamimanatsu.mceft.storage.*;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.block.Blocks;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CompletionException;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;
import static io.github.nanamimanatsu.fieldprobe.TrialTeams.id;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Outcome.*;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Phase.*;
import static io.github.nanamimanatsu.mceft.storage.FieldTemplate.DEPOT;

/** Reproducible sequence across three server processes using one world, one database and no clients. */
final class FieldScenario {
    private final AdmissionStore store;
    private final FieldStore fields;
    private final TrialTeams teams;
    private final FieldTickets tickets;
    private final TrialGround west, east;
    private final LoginCheck login;
    private Villager runningSentry;
    private int startingTicks;

    FieldScenario(MinecraftServer server, AdmissionStore store, FieldTickets tickets, TrialGround west, TrialGround east) {
        this.store = store;
        this.fields = store.fields();
        this.teams = new TrialTeams(store);
        this.tickets = tickets;
        this.west = west;
        this.east = east;
        login = new LoginCheck(server, id(1));
    }

    boolean test(String step) throws IOException {
        if (!west.loaded() || !east.loaded()) return false;
        if (runningSentry == null) {
            west.endInspection();
            east.endInspection();
        }
        switch (step) {
            case "prepare" -> {
                if (runningSentry == null) {
                    prepare();
                    runningSentry = west.actor(west.read().scene().sentry());
                    startingTicks = runningSentry.tickCount;
                    return false;
                }
                if (west.level.getServer().getPlayerCount() != 0) throw new IllegalStateException("Unexpected players");
                // Cross the idle world's 300 tick threshold with only the per-batch tickets.
                if (runningSentry.tickCount - startingTicks <= 310) return false;
                check(east.actor(east.read().scene().sentry()).tickCount > 300, "second site stopped ticking");
                west.verify(west.read());
                east.verify(east.read());
                tickets.injectStale(west.level);
                LogUtils.getLogger().info("A2 both tickets ticking beyond 300 ticks with zero connected players");
            }
            case "recover" -> recover();
            case "audit" -> audit();
            default -> throw new IllegalArgumentException("Bad field stage");
        }
        return true;
    }

    private void prepare() throws IOException {
        west.initialize();
        east.initialize();
        var a = teams.prepare(1);
        var b = teams.prepare(2);
        var left = teams.enter(a, west);
        var right = teams.enter(b, east);
        var third = teams.prepare(3);
        check(await(fields.reserve(third.leader(), third.plan())).isEmpty(), "full server evicted a team");
        login.saveInField(west.level);
        west.project(left);
        east.project(right);
        check(west.door.equals(east.door) && west.crate.equals(east.crate), "shifted template");
        var old = await(fields.subscribe(a.leader(), left.key()));
        var listener = await(fields.subscribe(a.leader(), left.key()));
        var remote = await(fields.subscribe(b.leader(), right.key()));
        left = await(fields.environment(left.stamp(), Weather.RAIN, true, true, true));
        left = await(fields.move(a.leader(), left.stamp(), new Point(13.5, 64, 7.5)));
        left = await(fields.advance(left.stamp(), 5_000));
        west.project(left);
        check(await(FieldWire.route(fields, left, remote)).isEmpty() && await(FieldWire.route(fields, left, old)).isEmpty(),
                "foreign or obsolete subscription");
        check(await(FieldWire.route(fields, left, listener)).orElseThrow().equals(
                new FieldWire.Sample(west.site, 5000, 1, 100, 100, left.key().raid())), "west packet mismatch");
        check(await(FieldWire.route(fields, right, remote)).orElseThrow().equals(
                new FieldWire.Sample(east.site, 0, 0, 0, 0, right.key().raid())), "east packet mismatch");
        teams.disconnect(a);
        teams.disconnect(b);
        var id = left.scene().bodies().getFirst().participation();
        var hurt = west.hit(left, id, 6);
        check(hurt.scene().body(id).health() == 14 && await(FieldWire.route(fields, hurt, listener)).isEmpty(), "offline body");
        east.verify(right);
        check(right.equals(east.read()), "changed the other scene");
        LogUtils.getLogger().info("A2 same coordinates: west open/broken/empty/rain/5000ms/14hp, east intact/clear/0ms/20hp");
    }

    private void recover() throws IOException {
        var left = west.read();
        var right = east.read();
        check(tickets.discarded == 1, "expected one removed ticket");
        west.verify(left);
        east.verify(right);
        login.whileActive(west.level);
        west.verify(left);
        var a = await(store.connect(id(1)));
        var state = await(fields.presence(a)).orElseThrow();
        var self = state.self();
        check(self.health() == 14 && state.elapsedMs() == 5_000 && self.enteredMs() == 0
                && state.live().orElseThrow().weather() == Weather.RAIN && state.stamp().equals(left.stamp()), "changed reconnect state");
        var oldListener = await(fields.subscribe(a, left.key()));
        var newer = await(store.connect(id(1)));
        check(await(fields.presence(newer)).orElseThrow().equals(state) && await(FieldWire.route(fields, left, oldListener)).isEmpty(),
                "stale session accepted");
        await(store.disconnect(newer));
        var other = left.scene().bodies().getLast().participation();
        left = west.hit(left, other, 20);
        left = await(fields.advance(left.stamp(), 10_000));
        west.project(left);
        check(left.scene().body(self.participation()).outcome() == EXTRACTED
                && left.scene().body(other).outcome() == DEAD, "offline outcomes");
        left = await(fields.advance(left.stamp(), DEPOT.durationMs() - 1));
        check(left.phase() == RUNNING && west.actor(left.scene().sentry()).isAlive(), "AI-only closed early");
        var old = left;
        var cleanup = seal(left);
        // Simulate an unmanaged mutation. The first pass may touch only managed objects.
        var surprise = west.guard.above();
        west.level.setBlockAndUpdate(surprise, Blocks.GOLD_BLOCK.defaultBlockState());
        var failed = west.reset(cleanup);
        check(failed.phase() == ISOLATED, "contaminated site was released");
        var next = teams.prepare(3);
        check(await(fields.reserve(next.leader(), next.plan())).isEmpty(), "quarantined site was assigned");
        west.level.setBlockAndUpdate(surprise, Blocks.AIR.defaultBlockState());
        var retry = await(fields.beginCleanup(failed.stamp()));
        check(west.reset(retry).phase() == RETIRED, "reset failed");
        var fresh = teams.enter(next, west);
        west.project(fresh);
        check(fresh.key().batch() == 2 && !fresh.key().raid().equals(old.key().raid())
                && await(fields.listeners(old.key())).isEmpty()
                && await(FieldWire.route(fields, old, oldListener)).isEmpty(), "bad reuse");
        try {
            await(fields.finishCleanup(cleanup.stamp(), true));
            throw new AssertionError("Accepted stale cleanup");
        } catch (CompletionException failure) {
            check(failure.getCause() instanceof Admission.Rejected r && r.reason() == Admission.Reason.STALE_FIELD,
                    "wrong callback rejection");
        }
        login.afterReuse(west, east, id(1000));
        var returned = await(fields.presence(await(store.connect(id(1))))).orElseThrow();
        check(!returned.controls() && returned.self().outcome() == EXTRACTED, "old character took control");
        west.verify(fresh);
        east.verify(right);
        check(east.read().equals(right), "recovery changed east field");
        LogUtils.getLogger().info("A2 resumed 2 sites, discarded 1 stale ticket, offline exit/death, quarantine, west batch 2");
    }

    private FieldRun seal(FieldRun run) {
        var result = await(fields.advance(run.stamp(), DEPOT.durationMs()));
        check(result.phase() == SEALED, "field not sealed");
        for (var body : result.scene().bodies()) result = await(fields.acknowledge(result.stamp(), body.participation()));
        return await(fields.beginCleanup(result.stamp()));
    }

    private void audit() {
        check(tickets.discarded == 0, "stale ticket survived");
        check(west.read().key().batch() == 2 && east.read().key().batch() == 1, "batch reset");
        for (var site : List.of(west, east)) {
            var run = site.read();
            site.verify(run);
            check(run.scene().elapsedMs() == 0 && !run.scene().taken() && run.scene().weather() == Weather.CLEAR,
                    "unexpected scene after second restart");
            check(site.reset(seal(run)).phase() == RETIRED && site.clean(), "residual field state");
            check(await(fields.listeners(run.key())).isEmpty(), "retired listener");
        }
        LogUtils.getLogger().info("A2 second restart verified batches 2/1; both baselines clean, no actors or tickets");
    }
}
