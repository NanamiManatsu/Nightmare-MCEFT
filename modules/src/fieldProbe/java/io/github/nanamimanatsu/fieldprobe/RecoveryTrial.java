package io.github.nanamimanatsu.fieldprobe;


import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.storage.*;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;
import io.github.nanamimanatsu.mceft.storage.FieldStore.Listener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.network.PacketDistributor;
import org.slf4j.Logger;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionException;

import static io.github.nanamimanatsu.fieldprobe.CampaignTeams.*;
import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;
import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.*;
import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.Cue.*;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Outcome.*;

/** Actual socket loss. The active seat changes once, so both clients get a turn in the host world. */
final class RecoveryTrial implements PeerHost.Live {
    private static final Logger LOG = LogUtils.getLogger();
    private final MinecraftServer server;
    private final AdmissionStore store;
    private final FieldStore fields;
    private final CampaignTeams teams;
    private final TrialGround west, east;
    private final User a, b;
    private User active, witness;
    private TrialGround site;
    private Session session;
    private FieldRun run;
    private MaintenanceExercise maintenance;
    private FieldPilot pilot;
    private PlayerBoundary lease;
    private Listener old;
    private Point last;
    private long inside, removed;
    private double stamina;
    private int charge;
    private boolean requested, offline, oldRejected;
    private int age;
    private Cue stage = LOBBY;

    RecoveryTrial(MinecraftServer server, AdmissionStore store, TrialGround west, TrialGround east) {
        this.server = server;
        this.store = store;
        this.west = west;
        this.east = east;
        fields = store.fields();
        teams = PeerHost.accounts(store, "rejoin");
        a = new User(1, 1);
        b = new User(2, 3);
        await(TrialAccounts.fixedPrice(store));
    }

    private final class User {
        final int seat, account;
        final UUID id;
        UUID token = UUID.randomUUID();
        long serial;
        ServerPlayer player;
        double x;
        boolean apples, moved, ready;

        User(int seat, int account) {
            this.seat = seat;
            this.account = account;
            id = teams.account().apply(account);
        }

        boolean join(boolean fresh) {
            if (player != null) return true;
            var p = server.getPlayerList().getPlayer(id);
            if (p == null || !p.connection.isAcceptingMessages()) return false;
            player = p;
            if (fresh) new BoundaryPlayers(server).seed(p, seat, id);
            else home();
            player.connection.send(new ClientboundSetCarriedItemPacket(2));
            player.inventoryMenu.broadcastFullState();
            return true;
        }

        void home() { BoundaryPlayers.checkHome(player, seat, apples, x, id); }

        void sync(Cue cue) {
            if (player != null && player.connection.isAcceptingMessages())
                PacketDistributor.sendToPlayer(player, Update.lobby(token, cue));
        }

        void receive(Intent message) {
            if (!message.token().equals(token)) {
                if (this == active && stage == RESUME && message.token().equals(old.subscription())
                        && message.input().forward() < 0) oldRejected = true;
                return;
            }
            if (message.serial() <= serial) return;
            serial = message.serial();
            if (message.cue() == HOST && this == witness && !ready) {
                if (message.op() == Op.SEEN) {
                    var inv = player.getInventory();
                    check(inv.getItem(9).isEmpty() && inv.getItem(10).is(Items.APPLE)
                            && inv.getItem(10).getCount() == 2, "host click lost");
                    moved = true;
                } else if (message.op() == Op.READY) {
                    home();
                    check(moved, "no host item move");
                    ready = true;
                }
                return;
            }
            if (message.cue() != stage) return;
            if (stage == RUN || stage == RESUME) {
                if (this != active || requested || !pilot.offer(pilot.listener(), serial, message.input(),
                        message.yaw(), message.pitch())) return;
                if (stage == RUN && message.op() == Op.READY && body().enteredMs() >= 0
                        && message.input().forward() == 1) requested = true;
            } else if (message.op() == Op.READY && (stage != BACK || this == active)) ready = true;
        }
    }

    @Override public void intent(ServerPlayer p, Intent m) {
        if (!server.isRunning() || server.isStopped()) return;
        check(server.isSameThread(), "off-thread recovery");
        if (a.player == p) a.receive(m);
        if (b.player == p) b.receive(m);
    }

    private void stage(Cue next) {
        LOG.info("C10 {} -> {} actor={} age={} ms={}", stage, next, active == null ? 0 : active.seat,
                age, run == null ? 0 : now());
        stage = next;
        age = 0;
    }

    private long now() { return run.scene().elapsedMs(); }
    private Body body() { return run.scene().body(old.actor()); }

    private void begin(User runner, User other) {
        active = runner;
        witness = other;
        a.home();
        b.home();
        a.ready = b.ready = requested = offline = oldRejected = false;
        witness.player.getInventory().setItem(9, new ItemStack(Items.APPLE, 2));
        witness.apples = true;
        witness.player.inventoryMenu.broadcastFullState();
        var pair = teams.boundary(active.account);
        session = pair.leader();
        var allocation = await(fields.reserve(session, pair.plan())).orElseThrow();
        site = switch (allocation.key().dimension()) {
            case FieldTemplate.WEST -> west;
            case FieldTemplate.EAST -> east;
            default -> throw new IllegalStateException("unknown allocation");
        };
        run = new TrialTeams(store).enter(pair, site);
        if (old != null) check(!old.key().equals(run.key()) && !await(fields.accepts(run.stamp(), old)),
                "previous actor heard reused site");
        LOG.info("C10 allocated {} batch={} seat={}", site.site, run.key().batch(), active.seat);
        run = await(fields.move(session, run.stamp(), new Point(9.5, 64, 7.5)));
        site.project(run);
        attach();
        old = pilot.listener();
        stage(RUN);
        if (MaintenanceExercise.enabled()) {
            maintenance = new MaintenanceExercise(server, store);
            maintenance.begin(() -> run);
        }
    }

    private void attach() {
        lease = PlayerBoundary.enter(active.player, store, session, site, run.key());
        pilot = new FieldPilot(store, active.player, session, run, site);
        var carried = ((InRaid) await(store.view(session))).carried();
        charge = carried.entries().stream().map(Entry::item).filter(i -> i.id().equals(CELL))
                .mapToInt(i -> i.chargePercent().orElseThrow()).findFirst().orElse(-1);
        var listener = pilot.listener();
        active.token = listener.subscription();
        PacketDistributor.sendToPlayer(active.player, new Bind(listener.connection(), active.token,
                listener.actor(), run.key().raid(), site.site));
    }

    private void drive() {
        var point = pilot.measure(run);
        run = site.drive(run, Map.of(session, point));
        if (maintenance != null) maintenance.replay(() -> run);
        var f = pilot.frame;
        check(!f.inWall() && !f.body().prone(), "bad trial pose");
        if (stage == RESUME) {
            check(point.equals(last) && body().enteredMs() == inside && body().health() == 14
                    && f.body().height() < .01 && f.body().stamina() >= stamina && !f.body().sprint()
                    && f.input().forward() == 0, "replayed movement or lost state");
        }
        if (body().outcome() == EXTRACTED) {
            check(stage == RESUME && oldRejected && lease.finish(), "wrong live extraction");
            active.player.connection.send(new ClientboundSetCarriedItemPacket(2));
            finish();
            return;
        }
        if (requested) {
            check(f.body().height() < .01 && f.input().forward() == 1 && body().enteredMs() >= 0, "cut before exit");
            last = point;
            inside = body().enteredMs();
            stamina = f.body().stamina();
            active.player.connection.disconnect(Component.literal("M3 local reconnect trial"));
            stage(BACK);
        }
    }

    private void lost() {
        check(!PlayerBoundary.inside(active.player) && !FieldPilot.drives(active.player)
                && PlayerBoundary.controller(run.key(), old.actor()) == null
                && !await(fields.accepts(run.stamp(), old)) && !lease.finish(), "old controller still live");
        try {
            await(store.view(session));
            throw new IllegalStateException("stale inventory session");
        } catch (CompletionException e) {
            check(e.getCause() instanceof Rejected r && r.reason() == Reason.STALE_CONNECTION, "unexpected failure");
        }
        var proxy = site.actor(old.actor());
        check(proxy.isAlive() && site.resting.containsKey(old.actor()) && body().position().equals(last),
                "missing disconnected body");
        run = await(fields.sample(run.stamp(), old.actor(), last, 6));
        site.project(run);
        removed = now();
        check(proxy.getHealth() == 14 && body().health() == 14, "offline damage lost");
        LOG.info("C10 offline {} ms={} inside={} hp=14 x={} stamina={}", active.seat, removed, inside, last.x(), stamina);
        active.token = UUID.randomUUID();
        active.player = null;
        offline = true;
        requested = false;
        pilot = null;
        lease = null;
    }

    private void recover() {
        if (!offline && server.getPlayerList().getPlayer(active.id) == null) lost();
        run = site.drive(run, Map.of());
        if (maintenance != null) maintenance.replay(() -> run);
        check(run.phase() == Phase.RUNNING && body().enteredMs() == inside && body().position().equals(last),
                "offline time or position drift");
        if (!offline) return;
        if (!active.join(false)) return;
        active.sync(BACK);
        if (!active.ready) return;
        active.home();
        session = teams.login(active.account);
        if (active == b) {
            check(body().outcome() == EXTRACTED && await(fields.presence(session)).isEmpty()
                    && site.level.getEntity(old.actor()) == null, "terminal character returned");
            finish();
            return;
        }
        check(body().outcome() == ALIVE && now() > removed && body().health() == 14, "late or uninjured return");
        var proxy = site.actor(old.actor());
        attach();
        var next = pilot.listener();
        check(old.actor().equals(next.actor()) && old.key().equals(next.key())
                && !old.subscription().equals(next.subscription()) && !old.connection().equals(next.connection())
                && !await(fields.accepts(run.stamp(), old)) && await(fields.accepts(run.stamp(), next))
                && proxy.isRemoved() && !site.resting.containsKey(old.actor()) && active.player.getHealth() == 14
                && Math.abs(active.player.getBoundingBox().getYsize() - 1.35) < .01,
                "non-exclusive return");
        intact(((InRaid) await(store.view(session))).carried());
        stage(RESUME);
    }

    private void finish() {
        var result = await(store.results().read(session, UUID.randomUUID(), old.actor())).orElseThrow().result();
        check(result.completedMs() == inside + 10_000 && body().recorded() && body().health() == 14
                && await(store.results().read(session, UUID.randomUUID(), old.actor())).orElseThrow().result().equals(result)
                && await(fields.listeners(run.key())).isEmpty(), "exit reset or duplicated");
        var gear = ((Preparation) await(store.view(session))).equipment();
        if (active == a) intact(gear);
        else check(find(gear, RIG).placement().parent().equals(gear.id()), "lost rig");
        long balance = await(store.insurance().balance(session));
        check(balance == (active == a ? 15 : 20) && witness.ready && witness.moved, "host or account changed");
        active.home();
        witness.home();
        LOG.info("C10 seat={} settled={} offlineExit={} original={} balance={} host=100 hp={} oldRejected={}",
                active.seat, result.completedMs(), active == b, inside, balance, body().health(), oldRejected);
        var sealed = await(fields.advance(run.stamp(), run.deadlineMs()));
        run = sealed;
        if (maintenance != null) maintenance.finish(sealed);
        var clean = site.reset(await(fields.beginCleanup(sealed.stamp())));
        check(clean.phase() == Phase.RETIRED && site.clean() && site.resting.isEmpty(), "offline state survived cleanup");
        a.ready = b.ready = false;
        active.token = UUID.randomUUID();
        witness.token = UUID.randomUUID();
        witness = null;
        stage(active == a ? SWAP : HOME);
    }

    @Override public boolean running() {
        return (stage == RUN || stage == BACK || stage == RESUME) && run != null && run.phase() == Phase.RUNNING;
    }

    @Override public void refreshMaintenance() {
        run = MaintenanceCommands.refresh(site, run);
    }

    private void send() {
        if (stage != RUN && stage != RESUME && stage != BACK) {
            a.sync(stage);
            b.sync(stage);
            return;
        }
        witness.sync(HOST);
        if (stage == BACK) return;
        var f = pilot.frame;
        int exit = body().enteredMs() < 0 ? -1 : (int) (now() - body().enteredMs());
        PacketDistributor.sendToPlayer(active.player, new Update(active.token, stage, now(), f.feet().x,
                f.feet().y, f.feet().z, f.baseYaw(), active.player.getXRot(), (float) f.body().height(),
                (float) f.body().lean(), (float) f.body().stamina(), f.carry().grams(), charge,
                0, run.scene().open(), false, exit, Posture.NONE, CarriedNavigation.EMPTY,
                Gauges.from(f)));
        pilot.notifyMaintenance(run);
    }

    @Override public boolean test(String name) {
        if (stage == DONE) {
            check(++age < 200, "client failed to leave");
            if (age <= 30 || server.getPlayerCount() != 0) return false;
            try {
                var files = new BoundaryPlayers(server);
                files.saved(1, a.id, true);
                files.saved(2, b.id, true);
                LOG.info("C10 saved host profiles intact after both disconnects");
            } catch (java.io.IOException e) {
                throw new IllegalStateException("missing host save", e);
            }
            return true;
        }
        check(++age < (stage == LOBBY ? 4800 : 570), "rejoin timeout " + stage);
        if (stage == LOBBY) {
            if (!(a.join(true) & b.join(true))) return false;
            if (a.ready && b.ready && west.loaded() && east.loaded()) {
                a.x = a.player.getX();
                b.x = b.player.getX();
                west.initialize();
                east.initialize();
                begin(a, b);
            }
        } else if ((stage == SWAP || stage == HOME) && a.ready && b.ready) {
            a.home();
            b.home();
            server.getPlayerList().saveAll();
            if (stage == SWAP) {
                begin(b, a);
                west.endInspection();
                east.endInspection();
            } else stage(DONE);
        }
        if (stage == BACK) recover();
        if (stage == RUN || stage == RESUME) drive();
        send();
        return false;
    }
}
