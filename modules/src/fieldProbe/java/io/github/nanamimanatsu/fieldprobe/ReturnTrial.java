package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.storage.*;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundSetCarriedItemPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.List;
import java.util.concurrent.CompletionException;

import static io.github.nanamimanatsu.fieldprobe.CampaignTeams.*;
import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;

/** Two independent scenarios, with a controlled UTC clock. No request can advance the clock in the service. */
final class ReturnTrial implements PeerHost {
    private static final long SENT = CampaignClock.START + 10_800;
    private static final long END = SENT + Insurance.Trader.JAEGER.retentionSeconds;
    private final MinecraftServer server;
    private final AdmissionStore store;
    private final TrialGround west, east;
    private final CampaignTeams people;
    private final boolean resume, direct;
    private boolean ready, expired, failed;
    private ServerPlayer player;
    private AdmissionStore.Session session;
    private ReturnDesk desk;

    ReturnTrial(MinecraftServer server, String phase, AdmissionStore store, TrialGround west, TrialGround east) {
        this.server = server;
        this.store = store;
        this.west = west;
        this.east = east;
        people = PeerHost.accounts(store, phase);
        resume = phase.equals("reclaim");
        direct = phase.equals("postal");
    }

    private void deliver() {
        west.initialize();
        east.initialize();
        var teams = new TrialTeams(store);
        var pair = people.pair(1, 1);
        var owner = pair.leader();
        var fields = store.fields();
        var run = teams.enter(pair, west);
        var actor = ((Admission.InRaid) await(store.view(owner))).receipt().participation();
        run = await(fields.move(owner, run.stamp(), new FieldRun.Point(6.5, 64, 7.5)));
        west.project(run);
        run = west.hit(run, actor, 20);
        run = await(fields.advance(run.stamp(), FieldTemplate.DEPOT.durationMs()));
        check(west.reset(await(fields.beginCleanup(run.stamp()))).phase() == FieldRun.Phase.RETIRED, "dirty field");
        var mail = store.insurance();
        check(await(mail.mailbox(owner)).letters().isEmpty(), "revealed a pending shipment");
        CampaignClock.bind(store, SENT);
        check(await(mail.deliver()) == 1 && await(mail.deliver()) == 0, "wrong number of batches");
        check(await(mail.mailbox(pair.partner())).letters().isEmpty(), "exposed the owner's return");
        var ship = await(mail.mailbox(owner)).letters().getFirst();
        check(ship.ready().size() == 2 && ship.expires() == END, "incomplete shipment");
        try {
            await(mail.preview(pair.partner(), new Insurance.Claim(TrialTeams.id(1827), ship.batch(), List.of(BAG))));
            throw new AssertionError("Foreign recipient could quote");
        } catch (CompletionException ex) {
            if (!(ex.getCause() instanceof Admission.Rejected reason)
                    || reason.reason() != Admission.Reason.FORBIDDEN) throw ex;
        }
        teams.disconnect(pair);
    }

    private void open(ServerPlayer guest) {
        player = guest;
        var account = people.account().apply(1);
        if (resume) BoundaryPlayers.checkHome(guest, 1, false, -.5, account);
        else new BoundaryPlayers(server).seed(guest, 1, account);
        player.connection.send(new ClientboundSetCarriedItemPacket(2));
        player.inventoryMenu.broadcastFullState();
        session = people.login(1);
        if (resume) check(await(store.insurance().deliver()) == 0, "shipment resent");
        desk = new ReturnDesk(store, session);
        check(resume == (desk.current() instanceof TransferWire.Page), "wrong entry page");
        PacketDistributor.sendToPlayer(player, desk.current());
    }

    void receive(ServerPlayer sender, CustomPacketPayload message) {
        if (sender != player || !sender.connection.isAcceptingMessages() || desk == null) return;
        try {
            CustomPacketPayload result;
            if (message instanceof ReturnWire.Input input) {
                result = desk.accept(input);
                if (result != null) check(desk.accept(input) == result, "duplicate mail mutation");
            } else if (message instanceof TransferWire.Request request) result = desk.sort(request);
            else throw new AssertionError("Unknown mail action");
            if (result == null) return;
            if (result instanceof ReturnWire.Page page) {
                var d = page.letter();
                LogUtils.getLogger().info("Mail serial={} ready={} claimed={} expired={} offer={} error={}",
                        page.serial(), d.items().size(), d.claimed(), d.expired(), page.offer()!=null, page.error());
                if (direct && d.claimed()==1 && page.offer()!=null && !expired) {
                    // One second elapses while the last modal is still open.
                    CampaignClock.bind(store, END);
                    expired = true;
                }
            } else if (result instanceof TransferWire.Page page) {
                LogUtils.getLogger().info("Mail tray revision={} contents={} error={}",
                        page.revision(), page.tray().size(), page.error());
            }
            PacketDistributor.sendToPlayer(player, result);
        } catch (RuntimeException | AssertionError bad) {
            failed = true;
            throw bad;
        }
    }

    @Override public void intent(ServerPlayer player, PeerProtocol.Intent message) {
        throw new IllegalStateException("Field movement in mail");
    }

    @Override public boolean test(String phase) {
        check(!failed, "return request failed");
        if (!ready) {
            if (!west.loaded() || !east.loaded()) return false;
            west.endInspection();
            east.endInspection();
            if (!resume) deliver();
            CampaignClock.bind(store, resume ? END : END - 1);
            ready = true;
        }
        var guest = server.getPlayerList().getPlayer(people.account().apply(1));
        if (player == null) {
            if (guest != null && guest.connection.isAcceptingMessages()) open(guest);
            return false;
        }
        if (guest == player) return false;
        var pending = await(store.scavs().pending(session));
        if (!direct && !resume) {
            var tray = pending.orElseThrow();
            check(tray.fromMail() && tray.revision()==1 && tray.tray().entries().size()==1
                    && find(tray.tray(), CELL).item().chargePercent().orElseThrow()==72,
                    "lost overflow before disconnect");
        } else {
            check(pending.isEmpty() && desk.current() instanceof ReturnWire.Page p && p.closed()
                    && (!direct || expired), "did not return to inbox");
            var box = await(store.insurance().mailbox(session));
            var ship = box.letters().getFirst();
            check(box.now()==END && ship.expires()==END && ship.claimed()==1 && ship.expired()==1
                    && ship.ready().isEmpty(), "changed final expiry");
            var prep = (Admission.Preparation) await(store.view(session));
            check(prep.equipment().entries().isEmpty() && prep.stash().entries().size()==1
                    && find(prep.stash(), CELL).item().chargePercent().orElseThrow()==72, "missing original");
            check(await(store.scavs().balance(session))==0, "mail paid as SCAV");
        }
        await(store.disconnect(session));
        return true;
    }
}
