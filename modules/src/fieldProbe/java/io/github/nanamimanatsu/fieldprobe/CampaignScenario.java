package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.FieldWire;
import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.storage.*;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;

import java.util.*;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;
import static io.github.nanamimanatsu.fieldprobe.TrialTeams.id;
import static io.github.nanamimanatsu.fieldprobe.CampaignTeams.*;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Outcome.*;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Phase.*;
import static io.github.nanamimanatsu.mceft.storage.Scav.Action.*;

/** Four real server launches and three distinct raid receipts. Only synthetic connections and equipment. */
final class CampaignScenario {
    private static final Point HALL = new Point(6.5, 64, 7.5), NEAR = new Point(7.5, 64, 7.5);
    private static final Point EXIT = new Point(13.5, 64, 7.5), OTHER_EXIT = new Point(12.5, 64, 7.5);
    private static final UUID NOTICE = id(5000);
    private static final long END = FieldTemplate.DEPOT.durationMs();
    private final AdmissionStore store;
    private final FieldStore fields;
    private final LootStore loot;
    private final TrialTeams teams;
    private final CampaignTeams people;
    private final TrialGround west, east;

    CampaignScenario(AdmissionStore store, TrialGround west, TrialGround east) {
        this.store = store;
        this.west = west;
        this.east = east;
        fields = store.fields();
        loot = store.loot();
        teams = new TrialTeams(store);
        people = new CampaignTeams(store);
    }

    boolean test(String step) {
        if (!west.loaded() || !east.loaded()) return false;
        west.endInspection();
        east.endInspection();
        CampaignClock.bind(store, CampaignClock.START);
        switch (step) {
            case "exchange" -> exchange();
            case "reenter" -> reenter();
            case "rescue" -> rescue();
            case "reconcile" -> reconcile();
            case "overlap" -> overlap();
            case "returnTrip" -> returnTrip();
            case "finalStock" -> finalStock();
            default -> throw new IllegalArgumentException("Bad campaign step");
        }
        return true;
    }

    private static UUID actor(FieldRun run, int i) { return run.scene().bodies().get(i).participation(); }
    private Stock kit(Session s) { return ((InRaid) await(store.view(s))).carried(); }
    private Preparation home(Session s) { return (Preparation) await(store.view(s)); }

    private static void rejects(CompletionStage<?> command, Reason reason) {
        try {
            await(command);
            throw new AssertionError("Accepted forbidden campaign command");
        } catch (CompletionException e) {
            if (!(e.getCause() instanceof Rejected r) || r.reason() != reason) throw e;
        }
    }

    private static Loot.Target target(Loot.Nearby ground) {
        check(ground.drops().size() == 1 && ground.revealed().isEmpty(), "scope leaked pack contents");
        var pack = ground.drops().getFirst().entry().item();
        check(pack.id().equals(BAG), "another pack");
        return new Loot.Target(ground.key(), ground.ground(), ground.version(),
                BAG, pack.version());
    }

    private void exchange() {
        west.initialize();
        east.initialize();
        var pair = people.pair(1, 1);
        var other = people.pair(3, 1);
        var left = teams.enter(pair, west);
        var right = teams.enter(other, east);
        var a = pair.leader();
        var b = pair.partner();
        var remote = await(fields.subscribe(other.partner(), right.key()));
        var local = await(fields.subscribe(b, left.key()));
        left = await(fields.environment(left.stamp(), Weather.RAIN, true, true, false));
        left = await(fields.move(a, left.stamp(), HALL));
        left = await(fields.move(b, left.stamp(), NEAR));
        right = await(fields.move(other.leader(), right.stamp(), HALL));
        west.project(left);
        east.project(right);
        check(await(FieldWire.route(fields, left, remote)).isEmpty()
                && await(FieldWire.route(fields, left, local)).orElseThrow().rain() == 1, "wrong scene packet");
        check(east.door.equals(west.door) && !right.scene().open(), "door state bleed");
        intact(kit(a));
        var request = new Loot.Move(id(900), left.key(), Loot.Direction.DROP, BAG,
                find(kit(a), BAG).item().version(), kit(a).version(), 0);
        await(loot.move(a, actor(left, 0), request));
        check(await(loot.nearby(other.leader(), right.key())).drops().isEmpty(), "cross-site drop");
        var target = target(await(loot.nearby(b, left.key())));
        var cancelled = await(loot.begin(b, actor(left, 1), target)).orElseThrow();
        left = await(fields.advance(left.stamp(), 1_000));
        await(loot.cancel(b, cancelled.handle()));
        check(await(loot.searching(b, left.key())).isEmpty()
                && await(loot.nearby(b, left.key())).revealed().isEmpty(), "cancelled discovery");
        await(loot.begin(b, actor(left, 1), target)).orElseThrow();
        left = await(fields.advance(left.stamp(), 5_000));
        var seen = await(loot.nearby(b, left.key())).revealed();
        check(seen.size() == 1 && seen.getFirst().item().id().equals(CELL), "cell not discovered");

        // Two requests based on the very same ground revision. The first accepted writer is the partner.
        var win = new Loot.Move(id(901), left.key(), Loot.Direction.TAKE, BAG, target.version(), 1, 1);
        var stale = new Loot.Move(id(902), left.key(), Loot.Direction.TAKE, BAG, target.version(), 2, 1);
        var winner = loot.move(b, actor(left, 1), win);
        var rival = loot.move(a, actor(left, 0), stale);
        var receipt = await(winner);
        rejects(rival, Reason.VERSION_CHANGED);
        check(receipt.equals(await(loot.move(b, actor(left, 1), win))), "duplicate movement");
        intact(kit(b));
        check(kit(a).entries().isEmpty() && await(loot.nearby(a, left.key())).drops().isEmpty(), "two packs");
        left = await(fields.move(a, left.stamp(), OTHER_EXIT));
        left = await(fields.move(b, left.stamp(), EXIT));
        left = await(fields.advance(left.stamp(), 10_000));
        west.project(left);
        teams.disconnect(pair);
        teams.disconnect(other);
        check(await(FieldWire.route(fields, left, local)).isEmpty(), "stale subscription");
        check(left.scene().body(actor(left, 1)).enteredMs() == 5_000, "wrong exit entry");
        check(west.actor(actor(left, 1)).isAlive(), "disconnect deleted actor");
        east.verify(right);
        LogUtils.getLogger().info("C6 cancelled and completed search, one take, loser rejected, charge 72, offline exit 5000/10000");
    }

    private void seal(TrialGround ground, FieldRun run) {
        var sealed = await(fields.advance(run.stamp(), END));
        check(sealed.phase() == SEALED && sealed.scene().bodies().stream().allMatch(Body::recorded), "partial seal");
        check(ground.reset(await(fields.beginCleanup(sealed.stamp()))).phase() == RETIRED
                && ground.clean() && await(fields.listeners(run.key())).isEmpty(), "dirty site after seal");
    }

    /** The second PMC team starts on the other site while the first scene still owns a live clock. */
    private void overlap() {
        var first = west.read();
        var control = east.read();
        west.verify(first);
        east.verify(control);
        first = await(fields.advance(first.stamp(), 15_000));
        west.project(first);
        var b = people.login(2);
        var historical = await(store.results().read(b, id(990), actor(first, 1))).orElseThrow().result();
        intact(home(b).equipment());
        check(home(b).stash().entries().size() == 6, "changed stash on first departure");
        var c = people.login(3);
        var d = people.login(4);
        control = await(fields.move(c, control.stamp(), EXIT));
        control = await(fields.move(d, control.stamp(), OTHER_EXIT));
        var delayed = await(fields.subscribe(c, control.key()));
        seal(east, control);
        check(find(home(c).equipment(), RIG).item().id().equals(RIG), "other field lost gear");

        var pair = people.pair(1, 2);
        var next = teams.enter(pair, east);
        var a = pair.leader();
        b = pair.partner();
        check(next.key().batch() == 2 && !next.key().raid().equals(first.key().raid())
                && !actor(next, 0).equals(actor(first, 0)) && !actor(next, 1).equals(actor(first, 1)), "reused raid or member");
        check(await(FieldWire.route(fields, control, delayed)).isEmpty(), "retired listener saw new batch");
        intact(kit(b));
        next = await(fields.move(b, next.stamp(), HALL));
        next = await(fields.move(a, next.stamp(), NEAR));
        var drop = new Loot.Move(id(962), next.key(), Loot.Direction.DROP, BAG,
                find(kit(b), BAG).item().version(), kit(b).version(), 0);
        await(loot.move(b, actor(next, 1), drop));
        var target = target(await(loot.nearby(a, next.key())));
        await(loot.begin(a, actor(next, 0), target)).orElseThrow();
        next = await(fields.advance(next.stamp(), 4_000));
        var win = new Loot.Move(id(963), next.key(), Loot.Direction.TAKE, BAG, target.version(), 1, 1);
        var late = new Loot.Move(id(964), next.key(), Loot.Direction.TAKE, BAG, target.version(), 2, 1);
        var accepted = loot.move(a, actor(next, 0), win);
        var rival = loot.move(b, actor(next, 1), late);
        await(accepted);
        rejects(rival, Reason.VERSION_CHANGED);
        intact(kit(a));
        check(kit(b).entries().isEmpty() && first.equals(west.read()) && first.phase() == RUNNING, "overlap mutated first");
        check(historical.equals(await(store.results().read(b, id(991), actor(first, 1))).orElseThrow().result()),
                "historical receipt changed");
        next = await(fields.move(a, next.stamp(), EXIT));
        next = await(fields.move(b, next.stamp(), OTHER_EXIT));
        east.project(next);
        teams.disconnect(pair);
        LogUtils.getLogger().info("C6 reversed request order, first raid still running, leader has original pack on east batch 2");
    }

    private void returnTrip() {
        var first = west.read();
        var second = east.read();
        west.verify(first);
        east.verify(second);
        check(first.phase() == RUNNING && second.phase() == RUNNING && first.scene().elapsedMs() == 15_000
                && second.scene().elapsedMs() == 4_000, "clock bleed");
        var a = people.login(1);
        var b = people.login(2);
        intact(kit(a));
        var live = await(fields.subscribe(a, second.key()));
        var earlier = await(store.results().read(b, id(992), actor(first, 1))).orElseThrow().result();
        check(earlier.raid().equals(first.key().raid()) && earlier.completedMs() == 15_000
                && await(store.results().read(b, id(993), actor(second, 1))).isEmpty(), "wrong pending result");
        var delayed = new Loot.Move(id(901), first.key(), Loot.Direction.TAKE, BAG, 2, 1, 1);
        rejects(loot.move(b, actor(first, 1), delayed), Reason.FORBIDDEN);
        seal(west, first);
        check(await(fields.accepts(second.stamp(), live)) && second.equals(east.read()), "old cleanup drained new scene");
        check(earlier.equals(await(store.results().read(b, id(994), actor(first, 1))).orElseThrow().result()),
                "late reply changed earlier result");
        second = await(fields.advance(second.stamp(), 14_000));
        east.project(second);
        intact(home(a).equipment());
        check(home(b).equipment().entries().isEmpty() && home(b).stash().entries().size() == 6, "old copy restored");
        seal(east, second);
        check(await(store.insurance().inbox(a)).isEmpty() && await(store.insurance().inbox(b)).isEmpty(), "false return");
        LogUtils.getLogger().info("C6 first seal did not touch next actor, returned original 72 percent cell and pack to leader");
    }

    private void finalStock() {
        check(west.clean() && east.clean() && west.read().phase() == RETIRED && east.read().phase() == RETIRED,
                "reused site did not retire");
        var a = people.login(1);
        var b = people.login(2);
        check(home(a).equipment().entries().size() == 2 && home(b).equipment().entries().isEmpty(), "duplicate carried gear");
        intact(home(a).equipment());
        check(home(a).stash().entries().isEmpty() && home(b).stash().entries().size() == 6, "unexpected stash write");
        CampaignClock.bind(store, CampaignClock.START + 3 * 86400);
        check(await(store.insurance().deliver()) == 0 && await(store.scavs().pending(b)).isEmpty(),
                "delayed second copy");
        LogUtils.getLogger().info("C6 post-restart two PMC handoffs, owner restored, charge 72, original full stash, no duplicate");
    }

    private void reenter() {
        var left = west.read();
        var right = east.read();
        west.verify(left);
        east.verify(right);
        var b = people.login(2);
        var present = await(fields.presence(b)).orElseThrow();
        check(present.self().participation().equals(actor(left, 1)) && present.elapsedMs() == 10_000
                && present.self().enteredMs() == 5_000, "entry timer or actor changed on restart");
        intact(kit(b));
        var old = await(fields.subscribe(b, left.key()));
        await(store.disconnect(b));
        left = await(fields.advance(left.stamp(), 14_999));
        check(left.scene().body(actor(left, 1)).outcome() == ALIVE, "early exit");
        left = await(fields.advance(left.stamp(), 15_000));
        west.project(left);
        var former = actor(left, 1);
        check(left.scene().body(former).outcome() == EXTRACTED, "offline exit lost");
        b = people.login(2);
        var result = await(store.results().read(b, id(1500), former)).orElseThrow().result();
        check(result.completedMs() == 15_000 && result.equals(
                await(store.results().read(b, id(1501), former)).orElseThrow().result()), "repeated exit settlement");
        check(home(b).stash().entries().size() == 6, "full stash displaced");
        intact(home(b).equipment());
        var version = find(home(b).equipment(), BAG).item().version();
        seal(west, left);
        var a = people.login(1);
        check(await(store.insurance().inbox(a)).isEmpty() && home(a).equipment().entries().isEmpty(),
                "first owner got another pack");
        var pair = people.pair(1, 2);
        var again = teams.enter(pair, west);
        check(again.key().batch() == 2 && !again.key().raid().equals(left.key().raid())
                && await(FieldWire.route(fields, left, old)).isEmpty(), "reuse leaked packet");
        rejects(fields.advance(left.stamp(), 17_000), Reason.STALE_FIELD);
        a = pair.leader();
        b = pair.partner();
        intact(kit(b));
        check(find(kit(b), BAG).item().version() == version + 1, "pack reset on re-entry");
        again = await(fields.move(b, again.stamp(), HALL));
        west.project(again);
        again = west.hit(again, actor(again, 1), 20);
        again = await(fields.advance(again.stamp(), 3_000));
        var guest = await(store.scavs().match(b, id(912), FieldTemplate.DEPOT.map())).orElseThrow();
        check(guest.raid().equals(again.key().raid()) && !guest.participation().equals(actor(again, 1)), "wrong SCAV");
        again = west.read();
        again = await(fields.move(b, again.stamp(), NEAR));
        var target = target(await(loot.nearby(b, again.key())));
        rejects(loot.begin(b, actor(again, 1), target), Reason.FORBIDDEN);
        await(loot.begin(b, guest.participation(), target)).orElseThrow();
        again = await(fields.advance(again.stamp(), 7_000));
        check(await(loot.nearby(b, again.key())).revealed().size() == 1, "missing second discovery");
        await(loot.move(b, guest.participation(), new Loot.Move(id(913), again.key(), Loot.Direction.TAKE,
                BAG, target.version(), kit(b).version(), target.rootVersion())));
        intact(kit(b));
        west.project(again);
        right = east.hit(right, actor(right, 0), 20);
        check(right.key().batch() == 1 && !right.scene().open(), "east was replaced during re-entry");
        teams.disconnect(pair);
        check(await(store.maintenance().announce(NOTICE)).targets().size() == 2, "missing stop target");
        for (var site : List.of(west, east)) {
            var timed = await(fields.advance(site.read().stamp(), END - 1));
            check(timed.maintenance() && timed.remainingMs() == 1, "incorrect stop timer");
            site.project(timed);
        }
        LogUtils.getLogger().info("C6 offline exit at 10000, full stash 6/6, second PMC + SCAV re-search, deadline minus 1 ms");
    }

    private void rescue() {
        var service = store.maintenance();
        check(await(service.active()).orElseThrow().notice().equals(NOTICE), "restarted as a normal timeout");
        for (var site : List.of(west, east)) {
            var run = site.read();
            site.verify(run);
            check(run.remainingMs() == 1 && run.maintenance(), "deadline moved");
            seal(site, run);
        }
        var b = people.login(2);
        var run = west.read();
        var guest = actor(run, 2);
        check(await(service.finish(b, actor(run, 1))).orElseThrow().reason() == DEAD, "changed death");
        var auto = await(service.finish(b, guest)).orElseThrow();
        check(auto.reason() == MAINTENANCE_EXIT && auto.exit() == null, "wrong auto exit");
        var scavs = store.scavs();
        var summary = await(scavs.result(b, guest)).orElseThrow();
        check(summary.grade() == Settlement.Grade.SURVIVED && summary.standing() == 1
                && summary.availableSeconds() == CampaignClock.START + 1500, "cooldown or reputation");
        var transfer = await(scavs.pending(b)).orElseThrow();
        intact(transfer.remaining());
        var command = new Scav.Command(id(941), guest, 0, TRANSFER, List.of(BAG));
        check(await(scavs.apply(b, command, null)).overflow() == 1, "expected overflow");
        intact(await(scavs.pending(b)).orElseThrow().tray());
        rejects(store.view(b), Reason.TRANSFER_REQUIRED);
        var c = people.login(3);
        var batches = await(store.insurance().inbox(c));
        check(batches.size() == 1 && batches.getFirst().pieces().equals(List.of(
                new Insurance.Piece(RIG, Insurance.State.SEARCHING))), "unexpected other field return");
        check(await(store.insurance().deliver()) == 0, "delivered before due");
        check(await(service.reopen(NOTICE)).lifted(), "queue not released");
        LogUtils.getLogger().info("C6 offline SCAV saved, transfer tray active, one rig return pending, retired batches 2/1");
    }

    private void reconcile() {
        check(west.clean() && east.clean() && west.read().phase() == RETIRED && east.read().phase() == RETIRED,
                "leftover tickets, entities or terrain");
        var b = people.login(2);
        var scavs = store.scavs();
        var transfer = await(scavs.pending(b)).orElseThrow();
        var guest = actor(west.read(), 2);
        check(transfer.actor().equals(guest) && transfer.sorting() && transfer.revision() == 1, "tray not restored");
        var retry = new Scav.Command(id(941), guest, 0, TRANSFER, List.of(BAG));
        check(await(scavs.apply(b, retry, null)).revision() == 1, "repeated transfer");
        intact(transfer.tray());
        var move = new Scav.Command(id(942), guest, 1, MAKE_ROOM, filler());
        await(scavs.apply(b, move, null));
        var save = new Scav.Command(id(943), guest, 2, STORE_TRAY, List.of(BAG));
        check(await(scavs.apply(b, save, null)).moved() == 1, "could not fit original pack");
        var clear = new Scav.Command(id(944), guest, 3, DESTROY_TRAY, filler());
        var confirm = await(scavs.preview(b, clear));
        check(confirm.instances() == 6, "unexpected destruction");
        await(scavs.apply(b, clear, confirm.token()));
        var sell = new Scav.Command(id(945), guest, 4, SELL_REST, List.of());
        check(await(scavs.apply(b, sell, await(scavs.preview(b, sell)).token())).done(), "handoff incomplete");
        check(home(b).stash().entries().size() == 2 && home(b).equipment().entries().isEmpty(), "wrong final stock");
        intact(home(b).stash());
        var insurance = store.insurance();
        CampaignClock.bind(store, CampaignClock.START + 10_800);
        check(await(insurance.deliver()) == 1 && await(insurance.deliver()) == 0, "mail repeated");
        check(await(insurance.inbox(b)).isEmpty() && await(insurance.inbox(people.login(1))).isEmpty(),
                "SCAV pack duplicated by insurance");
        var c = people.login(3);
        var parcel = await(insurance.inbox(c)).getFirst();
        check(parcel.raid().equals(east.read().key().raid()) && parcel.pieces().size() == 1
                && parcel.pieces().getFirst().state() == Insurance.State.READY, "lost return");
        var claim = new Insurance.Claim(id(949), parcel.batch(), List.of(RIG));
        var receipt = await(insurance.claim(c, claim));
        check(receipt.done() && receipt.moved() == 1 && receipt.equals(await(insurance.claim(c, claim))),
                "wrong claim receipt");
        check(home(c).stash().entries().size() == 1 && find(home(c).stash(), RIG).item().id().equals(RIG), "missing rig");
        check(await(store.maintenance().active()).isEmpty(), "gate still closed");
        LogUtils.getLogger().info("C6 retired sites clean, one original pack and cell at 72 in stash, other field rig claimed once");
    }
}
