package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.storage.Admission;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore;
import io.github.nanamimanatsu.mceft.storage.CampaignClock;
import io.github.nanamimanatsu.mceft.storage.FieldRun;
import io.github.nanamimanatsu.mceft.storage.FieldRun.Point;
import io.github.nanamimanatsu.mceft.storage.FieldStore;
import io.github.nanamimanatsu.mceft.storage.FieldTemplate;
import io.github.nanamimanatsu.mceft.storage.TrialAccounts;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.CompletionException;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Outcome.EXTRACTED;

/** Both bodies are committed in one field update. The two native players must return independently. */
final class DepartureScenario {
    private enum Order { FIRST, SECOND, SEPARATE, OFFLINE, LATE_LOGOUT }

    private final AdmissionStore store;
    private final FieldStore fields;
    private final TrialGround site, unused;
    private final CampaignTeams people;
    private final BoundaryPlayers host;
    private final MinecraftServer server;

    DepartureScenario(MinecraftServer server, AdmissionStore store, TrialGround site, TrialGround unused) {
        this.server = server;
        this.store = store;
        this.fields = store.fields();
        this.site = site;
        this.unused = unused;
        people = new CampaignTeams(store);
        host = new BoundaryPlayers(server);
    }

    private void stock(AdmissionStore.Session session, int n) {
        var result = (Admission.Preparation) await(store.view(session));
        if (n == 1) CampaignTeams.intact(result.equipment());
        check(result.stash().entries().size() == (n == 1 ? 0 : 6)
                && result.equipment().entries().size() == (n == 1 ? 2 : 0)
                && await(store.insurance().balance(session)) == (n == 1 ? 15 : 20)
                && await(fields.presence(session)).isEmpty(), "incorrect joint payout");
    }

    private final class Seat {
        final int n;
        final ProbePlayer client;
        final PlayerBoundary lease;
        final FieldPilot pilot;

        Seat(int n, AdmissionStore.Session session, FieldRun run) {
            this.n = n;
            client = host.login(n);
            host.seed(client.player, n);
            lease = PlayerBoundary.enter(client.player, store, session, site, run.key());
            pilot = new FieldPilot(store, client.player, session, run, site);
            check(!lease.finish(), "early return");
        }

        void returnOnce(FieldRun run) {
            check(!await(fields.accepts(run.stamp(), pilot.listener())), "old listener survived");
            stock(pilot.session, n);
            check(lease.finish() && !FieldPilot.drives(client.player) && !lease.finish(), "return replay");
            BoundaryPlayers.home(client.player, n, false);
        }
    }

    private void depart(Order order) throws IOException {
        site.initialize();
        unused.initialize();
        check(!site.returning(site.read()), "empty site has pending returns");
        var pair = people.boundary(1);
        var run = new TrialTeams(store).enter(pair, site);
        run = await(fields.move(pair.leader(), run.stamp(), new Point(13.5, 64, 6.5)));
        boolean later = order == Order.SEPARATE;
        if (later) run = await(fields.advance(run.stamp(), 50));
        run = await(fields.move(pair.partner(), run.stamp(), new Point(13.5, 64, 8.5)));
        run = await(fields.advance(run.stamp(), 9_950));
        site.project(run);
        var a = new Seat(1, pair.leader(), run);
        var b = new Seat(2, pair.partner(), run);
        server.getPlayerList().saveAll();
        host.saved(1);
        host.saved(2);
        check(await(fields.listeners(run.key())).size() == 2, "missing listeners");
        boolean offline = order == Order.OFFLINE;
        if (offline) {
            b.client.close();
            check(site.resting.containsKey(b.pilot.listener().actor()), "missing offline actor");
        }

        var before = run.stamp();
        LogUtils.getLogger().info("C27 {} at 9950 ms, two active, offline={}", order, offline);
        var inputs = offline ? Map.of(pair.leader(), a.pilot.measure(run))
                : Map.of(pair.leader(), a.pilot.measure(run), pair.partner(), b.pilot.measure(run));
        run = site.drive(run, inputs);
        try {
            await(fields.drive(before, inputs));
            throw new AssertionError("duplicate step accepted");
        } catch (CompletionException failure) {
            check(failure.getCause() instanceof Admission.Rejected r && r.reason() == Admission.Reason.STALE_FIELD,
                    "wrong replay rejection");
        }
        check(run.scene().elapsedMs() == 10_000 && run.scene().bodies().getFirst().recorded()
                && run.scene().bodies().getLast().recorded() != later, "wrong departure clock");
        LogUtils.getLogger().info("C27 committed {} results before return", later ? 1 : 2);
        check(site.returning(run), "expected pending return");
        try {
            site.drive(run, Map.of());
            throw new AssertionError("simulation ran during handover");
        } catch (IllegalStateException rejected) {
            check("M3 movement before completed returns".equals(rejected.getMessage()), "wrong pause reason");
        }
        check(site.read().equals(run), "handover changed the clock");
        if (order == Order.SECOND) b.returnOnce(run);
        if (order == Order.LATE_LOGOUT) b.client.close();
        a.returnOnce(run);
        if (later) {
            check(!b.lease.finish() && await(fields.accepts(run.stamp(), b.pilot.listener())), "lost second control");
            site.verify(run);
            run = site.drive(run, Map.of(pair.partner(), b.pilot.measure(run)));
        }
        if (later || order == Order.FIRST) b.returnOnce(run);
        check(!site.returning(run), "return left pending");
        if (!offline && order != Order.LATE_LOGOUT) b.client.close();
        else check(!b.lease.finish() && !FieldPilot.drives(b.client.player), "removed lease still usable");
        a.client.close();
        site.verify(run);
        check(site.resting.isEmpty() && site.level.players().isEmpty() && await(fields.listeners(run.key())).isEmpty()
                && !site.actor(run.scene().sentry()).getPersistentData().contains(TrialGround.CONTROL), "residual controller");
        var sealed = await(fields.advance(run.stamp(), FieldTemplate.DEPOT.durationMs()));
        check(site.reset(await(fields.beginCleanup(sealed.stamp()))).phase() == FieldRun.Phase.RETIRED, "field not retired");
        LogUtils.getLogger().info("C27 {} last={} ms, both home", order, run.scene().elapsedMs());
    }

    boolean test(String name) throws IOException {
        if (!site.loaded() || !unused.loaded()) return false;
        site.endInspection();
        unused.endInspection();
        CampaignClock.bind(store, CampaignClock.START);
        await(TrialAccounts.fixedPrice(store));
        if (name.equals("depart")) depart(Order.valueOf(System.getProperty("mceft.field.order")));
        var run = site.read();
        check(site.clean() && unused.clean() && run.phase() == FieldRun.Phase.RETIRED
                && run.scene().bodies().size() == 2 && run.scene().bodies().stream()
                .allMatch(b -> b.recorded() && b.outcome() == EXTRACTED), "dirty departure or wrong outcome");
        for (int n = 1; n <= 2; n++) {
            host.saved(n);
            try (var client = host.login(n)) {
                BoundaryPlayers.home(client.player, n, false);
                stock(people.login(n), n);
            }
        }
        return true;
    }
}
