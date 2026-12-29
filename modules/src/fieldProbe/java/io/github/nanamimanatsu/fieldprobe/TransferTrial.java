package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.storage.*;
import io.github.nanamimanatsu.mceft.storage.FieldRun.Point;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

import static io.github.nanamimanatsu.fieldprobe.CampaignTeams.*;
import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;
import static io.github.nanamimanatsu.fieldprobe.TrialTeams.id;

/** A fresh PMC death, a separately matched SCAV and the same owner's next connection after shutdown. */
final class TransferTrial implements PeerHost {
    private final MinecraftServer server;
    private final AdmissionStore store;
    private final TrialGround west, east;
    private final CampaignTeams people;
    private final boolean first, sell;
    private boolean ready;
    private ServerPlayer player;
    private AdmissionStore.Session session;
    private TransferDesk desk;
    private int errors;

    TransferTrial(MinecraftServer server, String phase, AdmissionStore store, TrialGround west, TrialGround east) {
        this.server = server;
        this.store = store;
        this.west = west;
        this.east = east;
        people = PeerHost.accounts(store, phase);
        first = phase.equals("scav");
        sell = phase.equals("sort");
    }

    private void extract() {
        west.initialize();
        east.initialize();
        var teams = new TrialTeams(store);
        var pair = people.pair(1, 1);
        var owner = pair.leader();
        var fields = store.fields();
        var run = teams.enter(pair, west);
        var pmc = ((Admission.InRaid) await(store.view(owner))).receipt().participation();
        run = await(fields.move(owner, run.stamp(), new Point(6.5, 64, 7.5)));
        west.project(run);
        run = west.hit(run, pmc, 20);
        run = await(fields.advance(run.stamp(), 3000));
        var visit = await(store.scavs().match(owner, id(1401), FieldTemplate.DEPOT.map())).orElseThrow();
        var scav = visit.participation();
        check(visit.raid().equals(run.key().raid()) && !scav.equals(pmc), "same character on second visit");
        run = await(fields.move(owner, west.read().stamp(), new Point(7.5, 64, 7.5)));
        var loot = store.loot();
        var ground = await(loot.nearby(owner, run.key()));
        var pack = ground.drops().getFirst().entry().item();
        check(ground.revealed().isEmpty() && pack.id().equals(BAG), "old discovery or missing original");
        var target = new Loot.Target(ground.key(), ground.ground(), ground.version(), BAG, pack.version());
        await(loot.begin(owner, scav, target)).orElseThrow();
        run = await(fields.advance(run.stamp(), 7000));
        check(await(loot.nearby(owner, run.key())).revealed().size() == 1, "search not complete");
        var carried = ((Admission.InRaid) await(store.view(owner))).carried();
        await(loot.move(owner, scav, new Loot.Move(id(1402), run.key(), Loot.Direction.TAKE,
                BAG, target.version(), carried.version(), target.rootVersion())));
        run = await(fields.move(owner, run.stamp(), new Point(13.5, 64, 7.5)));
        west.project(run);
        run = await(fields.advance(run.stamp(), 17_000));
        check(run.scene().body(scav).outcome() == FieldRun.Outcome.EXTRACTED
                && run.scene().body(pmc).outcome() == FieldRun.Outcome.DEAD, "changed terminal state");
        var ended = await(fields.advance(run.stamp(), FieldTemplate.DEPOT.durationMs()));
        check(west.reset(await(fields.beginCleanup(ended.stamp()))).phase() == FieldRun.Phase.RETIRED, "dirty field");
        teams.disconnect(pair);
        LogUtils.getLogger().info("SCAV original retrieved after search, exit 17000, PMC dead");
    }

    private void open(ServerPlayer guest) {
        player = guest;
        var account = people.account().apply(1);
        if (first) new BoundaryPlayers(server).seed(guest, 1, account);
        else BoundaryPlayers.checkHome(guest, 1, false, -.5, account);
        player.connection.send(new ClientboundSetCarriedItemPacket(2));
        player.inventoryMenu.broadcastFullState();
        session = people.login(1);
        var panel = await(store.scavs().pending(session)).orElseThrow();
        intact(first ? panel.remaining() : panel.tray());
        check(panel.sorting() != first && panel.revision() == (first ? 0 : 1)
                && panel.stash().entries().size() == 6, "wrong initial transfer");
        try {
            await(store.insurance().inbox(session));
            throw new AssertionError("Reached mail before finishing transfer");
        } catch (java.util.concurrent.CompletionException ex) {
            if (!(ex.getCause() instanceof Admission.Rejected reason)
                    || reason.reason() != Admission.Reason.TRANSFER_REQUIRED) throw ex;
        }
        desk = new TransferDesk(store, session);
        var initial = desk.current();
        var foreign = new TransferWire.Request(java.util.UUID.randomUUID(), 1, initial.revision(),
                TransferWire.Op.FINISH, null, null, java.util.List.of(), null);
        var skipped = new TransferWire.Request(initial.ticket(), 2, initial.revision(),
                TransferWire.Op.FINISH, null, null, java.util.List.of(), null);
        check(desk.accept(foreign) == null && desk.accept(skipped) == null && desk.current() == initial,
                "wrong connection or skipped sequence accepted");
        PacketDistributor.sendToPlayer(player, desk.current());
        LogUtils.getLogger().info("SCAV connected revision={} sorting={}", panel.revision(), panel.sorting());
    }

    void receive(ServerPlayer sender, TransferWire.Request message) {
        if (sender != player || desk == null || !sender.connection.isAcceptingMessages()) return;
        var page = desk.accept(message);
        if (page == null) return;
        if (!page.closing()) check(desk.accept(message) == page, "duplicate request changed result");
        if (page.error() != null) errors++;
        LogUtils.getLogger().info("SCAV {} {} serial={} rev={} active={} tray={} stash={} quote={} error={}",
                message.op(), message.action(), page.serial(), page.revision(), page.remaining().size(),
                page.tray().size(), page.stash().size(), page.quote() != null, page.error());
        PacketDistributor.sendToPlayer(player, page);
    }

    @Override public void intent(ServerPlayer sender, PeerProtocol.Intent request) {
        throw new IllegalStateException("Field movement outside the raid");
    }

    @Override public boolean test(String phase) {
        if (!ready) {
            if (!west.loaded() || !east.loaded()) return false;
            west.endInspection();
            east.endInspection();
            if (first) extract();
            ready = true;
        }
        var guest = server.getPlayerList().getPlayer(people.account().apply(1));
        if (player == null) {
            if (guest != null && guest.connection.isAcceptingMessages()) open(guest);
            return false;
        }
        if (guest == player) return false;
        var last = desk.current();
        if (first) {
            check(last.sorting() && last.revision() == 1 && last.quote() != null
                    && last.quote().instances() == 2 && errors >= 2, "did not disconnect during preview");
            intact(await(store.scavs().pending(session)).orElseThrow().tray());
        } else {
            check(last.done() && last.closing() && last.revision() == 5 && last.paid() == sell
                    && last.payment() == (sell ? 4 : 0) && errors >= 1, "incomplete handoff");
            check(await(store.scavs().balance(session)) == (sell ? 4 : 0), "unbalanced payment");
            var prep = (Admission.Preparation) await(store.view(session));
            check(prep.equipment().entries().isEmpty() && prep.stash().entries().size() == 2, "changed PMC");
            intact(prep.stash());
            CampaignClock.bind(store, CampaignClock.START + 10_800);
            check(await(store.insurance().deliver()) == 0 && await(store.insurance().inbox(session)).isEmpty(),
                    "duplicate insurance attachment");
        }
        await(store.disconnect(session));
        LogUtils.getLogger().info("SCAV disconnected rev={} rejected={} payment={} paid={}",
                last.revision(), errors, last.payment(), last.paid());
        return true;
    }
}
