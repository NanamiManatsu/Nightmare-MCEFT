package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.storage.*;
import io.github.nanamimanatsu.mceft.storage.Admission.InRaid;
import io.github.nanamimanatsu.mceft.storage.Admission.Preparation;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun.Point;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;
import static io.github.nanamimanatsu.fieldprobe.TrialTeams.id;
import static java.nio.file.StandardOpenOption.CREATE_NEW;

/** A controlled delay in a local settlement. Compare the existing wait with polling on server ticks.
 * Only the marked interval is measured. World setup, inspection and cleanup stay synchronous. */
final class WriterTrial {
    private static final int WITNESS = 5;
    private final MinecraftServer server;
    private final AdmissionStore store;
    private final FieldStore fields;
    private final TrialGround west, east;
    private final Path dir;
    private final PendingDrive first = new PendingDrive(), second = new PendingDrive();
    private FieldStore.Listener valid, old;
    private final StringBuilder rows = new StringBuilder("tick\tworld\tplayer\tstartNs\tworkNs\twaiting\toldestNs"
            + "\tstarted\twaitNs\tcommits\tmaxCommitNs\tpublished\tsuppressed\twestMs\teastMs\n");
    private TrialTeams.Pair a, b;
    private ProbePlayer home;
    private FieldRun left, right;
    private FieldRun.Stamp oldWest;
    private UUID extracted, moved;
    private SettlementHold hold;
    private AdmissionMetrics meter;
    private CompletableFuture<Void> disconnected;
    private int ticks, completed, accepted, dropped;
    private long submit, published;

    WriterTrial(MinecraftServer server, AdmissionStore store, TrialGround west, TrialGround east, Path dir) {
        this.server = server;
        this.store = store;
        this.fields = store.fields();
        this.west = west;
        this.east = east;
        this.dir = dir;
    }

    private void setup() {
        west.initialize();
        east.initialize();
        var teams = new TrialTeams(store);
        a = teams.prepare(1);
        left = teams.enter(a, west);
        b = teams.prepare(2);
        right = teams.enter(b, east);
        extracted = ((InRaid) await(store.view(a.leader()))).receipt().participation();
        moved = ((InRaid) await(store.view(b.leader()))).receipt().participation();
        left = await(fields.move(a.leader(), left.stamp(), new Point(13, 64, 6)));
        left = await(fields.advance(left.stamp(), 9950));
        check(left.scene().body(extracted).enteredMs() == 0, "C37 must be one step before extraction");
        west.project(left);
        east.project(right);
        valid = await(fields.subscribe(a.partner(), left.key()));
        old = await(fields.subscribe(b.leader(), right.key()));
        var lobby = new BoundaryPlayers(server);
        home = lobby.login(WITNESS);
        lobby.seed(home.player, 1, id(WITNESS));
        hold = await(SettlementHold.arm(store, dir.resolve("fields.sqlite")));
        meter = store.measureWriter();
    }

    private void send(boolean block) {
        submit = System.nanoTime();
        oldWest = left.stamp();
        check(first.start(left.stamp(), valid.subscription(), () -> fields.drive(oldWest, Map.of()))
                && second.start(right.stamp(), old.subscription(),
                        () -> fields.drive(right.stamp(), Map.of(b.leader(), new Point(2, 64, 7)))),
                "C37 first submission");
        // The route expires locally first. The single writer will commit both commands before disconnect.
        disconnected = store.disconnect(b.leader()).toCompletableFuture();
        if (block) await(disconnected);
    }

    private void poll() {
        if (accepted == 0) {
            check(!first.start(left.stamp(), valid.subscription(), () -> { throw new AssertionError("west twice"); }),
                    "C37 west queue grew while busy");
            var result = first.poll(left.stamp(), valid.subscription());
            if (result.isPresent()) {
                left = result.orElseThrow();
                check(first.poll(oldWest, valid.subscription()).isEmpty(), "C37 duplicate west publication");
                check(left.scene().body(extracted).recorded() && left.scene().elapsedMs() == 10_000
                        && left.scene().body(extracted).outcome() == FieldRun.Outcome.EXTRACTED, "C37 wrong result");
                accepted = ticks;
                published = System.nanoTime();
                check(submit <= hold.start() && hold.start() < hold.end() && hold.end() <= hold.confirmed()
                        && hold.confirmed() <= published, "C37 hold order");
            } else {
                check(west.actor(extracted).isAlive() && left.scene().elapsedMs() == 9950, "C37 premature publication");
            }
        }
        if (dropped == 0) {
            check(!second.start(right.stamp(), old.subscription(), () -> { throw new AssertionError("east twice"); }),
                    "C37 east queue grew while busy");
            if (second.ready()) {
                check(second.poll(right.stamp(), null).isEmpty() && second.poll(right.stamp(), old.subscription()).isEmpty(),
                        "C37 stale or repeated east publication");
                dropped = ticks;
            }
            check(east.actor(moved).isAlive() && right.scene().elapsedMs() == 0, "C37 stale scene changed");
        }
        if (accepted > 0 && dropped > 0 && disconnected.isDone()) {
            disconnected.getNow(null);
            completed = ticks;
        }
    }

    private void record(long start) {
        var m = meter.drain();
        long work = System.nanoTime() - start;
        rows.append(server.getTickCount()).append('\t').append(server.overworld().getGameTime())
                .append('\t').append(home.player.tickCount).append('\t').append(start).append('\t').append(work)
                .append('\t').append(m.waiting()).append('\t').append(m.oldestNanos()).append('\t').append(m.started())
                .append('\t').append(m.maxWaitNanos()).append('\t').append(m.commits()).append('\t').append(m.maxCommitNanos())
                .append('\t').append(ticks == accepted ? 1 : 0).append('\t').append(ticks == dropped ? 1 : 0)
                .append('\t').append(left.scene().elapsedMs()).append('\t').append(right.scene().elapsedMs()).append('\n');
    }

    private Settlement.Result checkResult(Session leader, UUID actor) {
        var result = await(store.results().read(leader, id(801), actor)).orElseThrow().result();
        check(result.equals(await(store.results().read(leader, id(802), actor)).orElseThrow().result())
                && result.grade() == Settlement.Grade.RUN_THROUGH && result.completedMs() == 10_000
                && result.equipmentVersion() == 2, "C37 result changed");
        CampaignTeams.intact(((Preparation) await(store.view(leader))).equipment());
        return result;
    }

    private void retire(TrialGround area, FieldRun run, TrialTeams.Pair pair) {
        var sealed = await(fields.advance(run.stamp(), run.deadlineMs()));
        check(sealed.scene().bodies().stream().allMatch(body ->
                body.recorded() && body.outcome() == FieldRun.Outcome.EXTRACTED), "C37 terminal state");
        new TrialTeams(store).disconnect(pair);
        check(area.reset(await(fields.beginCleanup(sealed.stamp()))).phase() == FieldRun.Phase.RETIRED
                && area.clean(), "C37 field not cleared");
    }

    private void finish(String name) throws IOException {
        // Projection reads the ledger synchronously. Perform it only after the timed interval, never inside poll().
        try {
            await(fields.drive(oldWest, Map.of()));
            throw new AssertionError("Replayed settled field step");
        } catch (java.util.concurrent.CompletionException ex) {
            if (!(ex.getCause() instanceof Admission.Rejected rejection)
                    || rejection.reason() != Admission.Reason.STALE_FIELD) throw ex;
        }
        west.project(left);
        check(west.level.getEntity(extracted) == null, "C37 extracted actor still visible");
        var restored = new CampaignTeams(store).login(3);
        right = east.read();
        check(right.scene().elapsedMs() == 50 && right.scene().body(moved).position().equals(new Point(2, 64, 7))
                && ((InRaid) await(store.view(restored))).receipt().participation().equals(moved), "C37 lost delayed write");
        var renewed = await(fields.subscribe(restored, right.key()));
        check(!renewed.connection().equals(old.connection()) && !renewed.subscription().equals(old.subscription())
                && !await(fields.accepts(right.stamp(), old)) && await(fields.accepts(right.stamp(), renewed))
                && await(fields.accepts(left.stamp(), valid)), "C37 invalid subscription after reconnect");
        east.project(right);
        var result = checkResult(a.leader(), extracted);
        left = await(fields.move(a.partner(), left.stamp(), new Point(13, 64, 8)));
        right = await(fields.move(restored, right.stamp(), new Point(13, 64, 6)));
        right = await(fields.move(b.partner(), right.stamp(), new Point(13, 64, 8)));
        retire(west, left, a);
        retire(east, right, new TrialTeams.Pair(b.plan(), restored, b.partner()));
        checkHome();
        Files.writeString(dir.resolve("latency.tsv"), rows, CREATE_NEW);
        Files.writeString(dir.resolve("hold.tsv"), name + "\t" + submit + "\t" + hold.start() + "\t" + hold.end()
                + "\t" + hold.confirmed() + "\t" + published + "\t" + extracted + "\t" + result.id() + "\n", CREATE_NEW);
    }

    private void checkHome() {
        BoundaryPlayers.checkHome(home.player, 1, false, -.5, id(WITNESS));
        home.close();
    }

    private void audit() throws IOException {
        var saved = Files.readString(dir.resolve("hold.tsv")).strip().split("\t");
        var leader = new CampaignTeams(store).login(1);
        check(saved.length == 8, "C37 invalid receipt record");
        var result = checkResult(leader, UUID.fromString(saved[6]));
        check(result.id().equals(UUID.fromString(saved[7])) && west.read().phase() == FieldRun.Phase.RETIRED
                && east.read().phase() == FieldRun.Phase.RETIRED && west.clean() && east.clean(), "C37 bad restart");
        await(store.disconnect(leader));
        home = new BoundaryPlayers(server).login(WITNESS);
        checkHome();
    }

    boolean test(String name) throws IOException {
        if (ticks == 0) {
            if (!west.loaded() || !east.loaded()) return false;
            HostExtension.loaded(server);
            var playerList = server.getPlayerList();
            var runtime = Runtime.getRuntime();
            check(runtime.availableProcessors() == 4 && runtime.maxMemory() == (2L << 30)
                    && playerList.getViewDistance() == 3 && playerList.getSimulationDistance() == 3
                    && server.tickRateManager().tickrate() == 20 && server.overworld().getSeed() == 229035L,
                    "C37 changed load conditions");
            CampaignClock.bind(store, CampaignClock.START);
            west.endInspection();
            east.endInspection();
            if (name.startsWith("audit")) {
                audit();
                return true;
            }
            setup();
        }
        ticks++;
        long start = System.nanoTime();
        home.player.doTick();
        home.clearPackets();
        if (ticks == 80) send(name.equals("latencyWait"));
        if (ticks >= 80 && completed == 0) poll();
        if (ticks >= 60) record(start);
        if (completed == 0 || ticks - completed < 20) return false;
        finish(name);
        return true;
    }
}
