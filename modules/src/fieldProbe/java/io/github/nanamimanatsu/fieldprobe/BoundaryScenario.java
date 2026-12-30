package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.storage.*;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletionException;

import static io.github.nanamimanatsu.fieldprobe.BoundaryPlayers.*;
import static io.github.nanamimanatsu.fieldprobe.CampaignTeams.*;
import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;
import static io.github.nanamimanatsu.fieldprobe.TrialTeams.id;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Outcome.*;

/** Two native player saves alternate control and host roles. One server, two live fields, three boots. */
final class BoundaryScenario {
    private final MinecraftServer server;
    private final AdmissionStore store;
    private final FieldStore fields;
    private final TrialGround west, east;
    private final BoundaryPlayers host;
    private final TrialTeams teams;
    private final CampaignTeams people;
    private ProbePlayer first, other;
    private TrialTeams.Pair pair;
    private PlayerBoundary initial;
    private int ticks;

    BoundaryScenario(MinecraftServer server, AdmissionStore store, TrialGround west, TrialGround east) {
        this.server = server;
        this.store = store;
        this.fields = store.fields();
        this.west = west;
        this.east = east;
        host = new BoundaryPlayers(server);
        teams = new TrialTeams(store);
        people = new CampaignTeams(store);
    }

    boolean test(String name) throws IOException {
        if (ticks == 0) {
            if (!west.loaded() || !east.loaded()) return false;
            if (HostExtension.ENABLED) HostExtension.loaded(server);
            west.endInspection();
            east.endInspection();
            CampaignClock.bind(store, CampaignClock.START);
            await(TrialAccounts.fixedPrice(store));
            if (name.equals("isolate") || name.equals("cut")) {
                isolate(name.equals("isolate"));
                ticks++;
                return false;
            }
            if (name.equals("swapRoles") || name.equals("resumeCut")) swap(name.equals("resumeCut"));
            else if (name.equals("home") || name.equals("auditCut")) audit();
            else throw new IllegalArgumentException(name);
        } else {
            if (HostEffects.ENABLED) {
                // Embedded channels are not polled by ServerConnectionListener.
                first.player.doTick();
                other.player.doTick();
            }
            if (++ticks < 21) return false;
            leaveOrCut(name.equals("cut"));
        }
        return true;
    }

    private void isolate(boolean testLogin) throws IOException {
        west.initialize();
        east.initialize();
        first = host.login(1);
        other = host.login(3);
        var a = first.player;
        var b = other.player;
        host.seed(a, 1);
        host.seed(b, 3);
        if (HostEffects.ENABLED) {
            HostEffects.seed(a, 1);
            HostEffects.seed(b, 3);
        }
        server.getPlayerList().saveAll();
        pair = people.boundary(1);
        var run = teams.enter(pair, west);
        run = await(fields.move(pair.leader(), run.stamp(), new Point(13.5, 64, 7.5)));
        west.project(run);
        refused(a, pair.partner(), run.key(), "another account");
        refused(a, pair.leader(), new Key(west.site, 2, run.key().raid()), "no control over this site");
        a.inventoryMenu.setCarried(new ItemStack(Items.PAPER));
        refused(a, pair.leader(), run.key(), "unsafe host state");
        check(a.inventoryMenu.getCarried().is(Items.PAPER), "refusal removed cursor item");
        a.inventoryMenu.setCarried(ItemStack.EMPTY);
        var access = HostTransfers.capture(a);
        access.exercise(false);
        if (testLogin) {
            a.getOffhandItem().set(DataComponents.CUSTOM_NAME, Component.literal("Latest"));
            try {
                PlayerBoundary.enter(a, store, pair.leader(), west, run.key(), unused -> {});
                throw new AssertionError("accepted an uncommitted handoff");
            } catch (IllegalStateException expected) {
                check(expected.getMessage().equals("M3 host checkpoint stale"), "unexpected checkpoint refusal " + expected);
            }
            home(a, 1, false);
            check(a.getOffhandItem().getHoverName().getString().equals("Latest")
                    && !PlayerBoundary.guarded(a.getEnderChestInventory()), "failed save changed host");
            access.exercise(false);
            west.verify(run);
            LogUtils.getLogger().info("C30 withheld write: old file rejected, host unchanged");
        }
        if (Boolean.getBoolean("mceft.field.blocked"))
            a.getOffhandItem().set(DataComponents.CUSTOM_NAME, Component.literal("BeforeCut"));
        initial = PlayerBoundary.enter(a, store, pair.leader(), west, run.key());
        access.exercise(true);
        HostTransfers.capture(a).exercise(true);
        HostTransfers.capture(b).exercise(false);
        if (HostExtension.ENABLED) HostExtension.allowed(b);
        blocked(a, west);
        check(!initial.finish(), "returned before result");
        allowed(b, west);
        home(b, 3, false);
        intact(((InRaid) await(store.view(pair.leader()))).carried());
        west.verify(run);
        if (testLogin) reconnectBlocked(run.key());
        if (HostEffects.ENABLED) {
            HostEffects.arm(first.player);
            HostEffects.arm(other.player);
        }
        server.getPlayerList().saveAll();
    }

    private void reconnectBlocked(Key key) throws IOException {
        var lobby = server.overworld();
        var original = WaitingArea.FEET.west().above();
        var waiting = WaitingArea.FEET.above();
        check(lobby.setBlockAndUpdate(original, Blocks.STONE.defaultBlockState())
                && lobby.setBlockAndUpdate(waiting, Blocks.STONE.defaultBlockState()), "blocked login fixture");
        var profile = first.player.getGameProfile();
        var folder = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
        var primary = folder.resolve(id(1) + ".dat");
        var backup = folder.resolve(id(1) + ".dat_old");
        byte[] latest = Files.readAllBytes(primary), old = Files.readAllBytes(backup);
        first.close();
        var disconnected = west.read();
        var body = disconnected.scene().bodies().getFirst().participation();
        check(!initial.finish() && west.actor(body).isAlive(), "failed to release first connection");
        other.clearPackets();
        try (var retry = new ProbePlayer(server, profile)) {
            boolean joined = retry.saw(ClientboundLoginPacket.class);
            var firstPosition = joined ? retry.first(ClientboundPlayerPositionPacket.class) : null;
            LogUtils.getLogger().info("C30 both blocked: joined={}, position={}, book={}", joined,
                    firstPosition == null ? "none" : List.of(firstPosition.getX(), firstPosition.getY(), firstPosition.getZ()),
                    retry.player.getOffhandItem().getHoverName().getString());
            check(!joined && !retry.saw(ClientboundPlayerPositionPacket.class)
                    && retry.saw(ClientboundDisconnectPacket.class) && !retry.isConnected()
                    && server.getPlayerList().getPlayer(id(1)) == null && lobby.getEntity(id(1)) == null
                    && !other.listed(profile), "entered blocked host");
        }
        check(Arrays.equals(latest, Files.readAllBytes(primary)) && Arrays.equals(old, Files.readAllBytes(backup))
                && west.read().equals(disconnected) && west.actor(body).isAlive(), "blocked login changed host or field");
        home(other.player, 3, false);
        lobby.setBlockAndUpdate(waiting, Blocks.AIR.defaultBlockState());
        try (var fallback = host.login(1)) {
            var p = fallback.player;
            var packet = fallback.first(ClientboundPlayerPositionPacket.class);
            check(packet.getX() == 0.5 && packet.getY() == 80 && packet.getZ() == 0.5
                    && p.getOffhandItem().getHoverName().getString().equals("Latest"), "missed first safe return");
            checkHome(p, 1, false, 0.5, id(1));
            check(!new HostState(p).stored(host.saved(1), id(1)), "accepted an older host receipt");
            p.getOffhandItem().set(DataComponents.CUSTOM_NAME, Component.literal("After"));
            server.getPlayerList().saveAll();
            check(!host.saved(1).contains(HostState.PENDING), "ordinary save retained a handoff");
        }
        lobby.setBlockAndUpdate(original, Blocks.AIR.defaultBlockState());
        first = host.login(1);
        checkHome(first.player, 1, false, 0.5, id(1));
        check(first.player.getOffhandItem().getHoverName().getString().equals("After"), "replayed an old receipt");
        first.player.teleportTo(lobby, -0.5, 80, 0.5, 30, 0);
        pair = new TrialTeams.Pair(pair.plan(), people.login(1), pair.partner());
        initial = PlayerBoundary.enter(first.player, store, pair.leader(), west, key);
        check(PlayerBoundary.controller(key, body) == first.player && west.level.getEntity(body) == null,
                "duplicate after cleared login");
        LogUtils.getLogger().info("C30 first fallback at 0.5,80,0.5 with Latest, ordinary save kept After, resumed one actor");
    }

    private void refused(ServerPlayer player, Session session, Key key, String message) {
        try {
            PlayerBoundary.enter(player, store, session, west, key);
            throw new AssertionError("accepted invalid placement");
        } catch (IllegalStateException expected) {
            check(expected.getMessage().equals("M3 " + message), "unexpected refusal " + expected);
        }
        home(player, 1, false);
    }

    private void leaveOrCut(boolean cut) throws IOException {
        var a = first.player;
        if (HostEffects.ENABLED) HostEffects.compare(a, other.player);
        var before = host.saved(1);
        var run = west.read();
        var actor = run.scene().bodies().getFirst().participation();
        check(west.level.getEntity(actor) == null, "proxy still present");
        run = await(fields.advance(run.stamp(), 5_000));
        if (cut) run = await(fields.sample(run.stamp(), actor, run.scene().body(actor).position(), 6));
        west.project(run);
        a.getFoodData().setFoodLevel(4);
        a.giveExperiencePoints(9);
        a.setHealth(3);
        server.getPlayerList().saveAll();
        check(a.getHealth() == 3 && a.getFoodData().getFoodLevel() == 4 && a.getInventory().isEmpty(), "save touched actor");
        var file = host.saved(1);
        check(file.get("Inventory").equals(before.get("Inventory")) && file.get("active_effects").equals(before.get("active_effects")),
                "host effects advanced while playing");
        if (cut) {
            var target = BoundaryCut.target();
            if (target == EXTRACTED) run = await(fields.advance(run.stamp(), 10_000));
            if (target == DEAD) run = await(fields.sample(run.stamp(), actor, run.scene().body(actor).position(), 14));
            var result = run.scene().body(actor);
            check(result.outcome() == target && result.recorded() == (target != ALIVE), "wrong cut");
            if (target == ALIVE) intact(((InRaid) await(store.view(pair.leader()))).carried());
            else verifyPack(pair.leader(), target == DEAD);
            BoundaryCut.stop(server, host, run);
        }
        var replacement = people.login(1);
        first.close();
        check(await(fields.presence(replacement)).orElseThrow().controls(), "old logout disconnected the new session");
        await(store.disconnect(replacement));
        check(!initial.finish() && !PlayerBoundary.inside(a) && west.actor(actor).isAlive(), "failed handoff");
        try {
            await(store.view(pair.leader()));
            throw new AssertionError("old controller kept session");
        } catch (CompletionException cause) {
            check(cause.getCause() instanceof Rejected r && r.reason() == Reason.STALE_CONNECTION, "wrong disconnection");
        }
        check(!PlayerBoundary.guarded(a.getEnderChestInventory()), "ender storage locked after disconnect");
        other.close();
        host.saved(1);
        host.saved(3);
        west.verify(run);
        LogUtils.getLogger().info("C7 native host 100, trial 20 minus 5 once, 20 ticks isolated, disconnect at 5000");
    }

    private static void rejected(Reason expected, Runnable call) {
        try {
            call.run();
            throw new AssertionError("expected " + expected);
        } catch (CompletionException failure) {
            check(failure.getCause() instanceof Rejected r && r.reason() == expected,
                    "unexpected rejection " + failure.getCause());
        }
    }

    private void swap(boolean interrupted) throws IOException {
        var run = west.read();
        if (interrupted) BoundaryCut.compare(server, host, west, run);
        var firstBody = run.scene().bodies().getFirst();
        var actor = firstBody.participation();
        var session = people.login(1);
        if (interrupted) {
            var key = run.key();
            if (firstBody.outcome() == ALIVE) {
                rejected(Reason.FIELD_UNVERIFIED, () -> await(fields.presence(session)));
                check(run.scene().elapsedMs() == 5_000 && firstBody.enteredMs() == 0, "wrong interrupted exit time");
            }
            rejected(Reason.FIELD_UNVERIFIED, () -> await(fields.subscribe(session, key)));
            BoundaryCut.challenge(west, run);
            rejected(Reason.FIELD_UNVERIFIED, () -> await(fields.subscribe(session, key)));
        }
        check(west.resume(run), "missing or conflicting bodies on restart");
        check(!west.actor(run.scene().sentry()).getPersistentData().contains(TrialGround.CONTROL),
                "left a stale controller");
        west.verify(run);
        boolean blockedRestart = interrupted && BlockedRestart.exercise(server, host, west, run);
        try (var a = host.login(1); var b = host.login(3)) {
            if (blockedRestart) BlockedRestart.checkLater(a.player);
            if (HostEffects.ENABLED) HostEffects.restored(a.player, b.player, "restart");
            home(a.player, 1, false);
            home(b.player, 3, false);
            check(!a.player.getPersistentData().contains(PlayerWriteCut.MARKER)
                    && !b.player.getPersistentData().contains(PlayerWriteCut.MARKER), "loaded uncommitted player file");
            if (firstBody.outcome() == ALIVE) {
                var current = (InRaid) await(store.view(session));
                check(current.receipt().raid().equals(run.key().raid()) && current.receipt().participation().equals(actor)
                        && west.actor(actor).isAlive(), "different participation or missing replacement");
                intact(current.carried());
                var prior = HostTransfers.capture(a.player);
                var live = PlayerBoundary.enter(a.player, store, session, west, run.key());
                prior.exercise(true);
                HostTransfers.capture(a.player).exercise(true);
                blocked(a.player, west, interrupted ? 14 : 20);
                check(a.player.distanceToSqr(13.5, 64, 7.5) < 1e-5 && west.level.getEntity(actor) == null,
                        "rejoin missed body");
                var nextRun = await(fields.advance(run.stamp(), 10_000));
                check(nextRun.scene().body(actor).outcome() == EXTRACTED && live.finish(), "live extraction");
                home(a.player, 1, false);
                prior.exercise(false);
                a.player.getInventory().setItem(9, new ItemStack(Items.APPLE, 2));
                check(!live.finish(), "double restore");
            } else {
                boolean extracted = firstBody.outcome() == EXTRACTED;
                check(interrupted && (extracted || firstBody.outcome() == DEAD) && firstBody.recorded()
                        && run.scene().elapsedMs() == (extracted ? 10_000 : 5_000) && west.level.getEntity(actor) == null
                        && await(fields.presence(session)).isEmpty(), "settled player resurrected");
                rejected(Reason.FORBIDDEN, () -> await(fields.subscribe(session, run.key())));
                a.player.getInventory().setItem(9, new ItemStack(Items.APPLE, 2));
            }
            var stale = new Stamp(run.key(), run.stamp().sequence() - 1);
            rejected(Reason.STALE_FIELD, () -> await(fields.advance(stale, 10_000)));
            home(a.player, 1, true);
            verifyPack(session, firstBody.outcome() == DEAD);
            var second = people.boundary(3);
            check(await(fields.reserve(second.leader(), second.plan())).isEmpty(), "used unverified east site");
            check(east.read().phase() == Phase.FREE && east.clean(), "unexpected east baseline");
            await(fields.verify(east.read().stamp(), true));
            var next = teams.enter(second, east);
            east.project(next);
            var earlier = HostTransfers.capture(b.player);
            b.player.teleportTo(server.overworld(), 1.85, 80, 0.5, 90, 0);
            var wall = new BlockPos(2, 81, 0);
            var lobby = server.overworld();
            check(lobby.isEmptyBlock(wall) && lobby.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState()),
                    "shoulder wall fixture");
            try {
                PlayerBoundary.enter(b.player, store, second.leader(), east, next.key());
                throw new AssertionError("accepted obstructed entry");
            } catch (IllegalStateException expected) {
                check(expected.getMessage().equals("M3 unsafe host position"), "wrong entry refusal " + expected);
            }
            checkHome(b.player, 3, false, 1.85, id(3));
            earlier.exercise(false);
            lobby.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
            b.player.setDeltaMovement(0.25, -0.1, 0);
            if (HostEffects.ENABLED) HostEffects.grantAtHome(b);
            var alt = PlayerBoundary.enter(b.player, store, second.leader(), east, next.key());
            if (HostEffects.ENABLED) HostEffects.inField(b);
            earlier.exercise(true);
            if (HostExtension.ENABLED) HostExtension.allowed(a.player);
            HostTransfers.capture(b.player).exercise(true);
            HostTransfers.capture(a.player).exercise(false);
            allowed(a.player, east);
            blocked(b.player, east);
            home(a.player, 1, true);
            lobby.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
            server.getPlayerList().saveAll();
            var file = host.saved(3);
            var savedReturn = file.get("Pos");
            var motion = file.getList("Motion", Tag.TAG_DOUBLE);
            check(savedReturn.equals(WaitingArea.position()) && motion.size() == 3 && motion.getDouble(0) == 0
                    && motion.getDouble(1) == 0 && motion.getDouble(2) == 0 && file.getBoolean("OnGround")
                    && file.getFloat("FallDistance") == 0 && !file.getBoolean("FallFlying"), "unsafe persisted return");
            var target = next.scene().bodies().getFirst();
            next = await(fields.sample(next.stamp(), target.participation(), target.position(), 20));
            check(next.scene().body(target.participation()).outcome() == DEAD, "outcome before handoff");
            noReturnYet(a.player, b.player, alt);
            check(alt.finish() && !alt.finish() && b.player.getDeltaMovement().lengthSqr() == 0, "death handoff");
            boolean blocked = lobby.getBlockCollisions(b.player, b.player.getBoundingBox()).iterator().hasNext();
            LogUtils.getLogger().info("C7 shoulder wall: saved={}, online={}, intersects={}", savedReturn, b.player.position(), blocked);
            check(!blocked && lobby.getBlockState(wall).is(Blocks.STONE), "unsafe online return");
            atFallback(b.player);
            if (HostEffects.ENABLED) {
                HostEffects.flightPacket(b, true);
                HostEffects.restored(a.player, b.player, "handoff");
            }
            earlier.exercise(false);
            if (HostExtension.ENABLED) HostExtension.allowed(b.player);
            check(((Preparation) await(store.view(second.leader()))).equipment().entries().isEmpty(), "rig recovered after death");
            check(await(store.insurance().balance(second.leader())) == 20, "wrong account charged");
            server.getPlayerList().saveAll();
        }
        for (var site : List.of(west, east)) {
            var sealed = await(fields.advance(site.read().stamp(), FieldTemplate.DEPOT.durationMs()));
            var retired = site.reset(await(fields.beginCleanup(sealed.stamp())));
            check(retired.phase() == Phase.RETIRED && site.clean(), "dirty shutdown");
        }
        LogUtils.getLogger().info("{} returned from {}, other account dies, vanilla items survive, new progress saved",
                interrupted ? "C26" : "C7", firstBody.outcome());
    }

    private void noReturnYet(ServerPlayer a, ServerPlayer b, PlayerBoundary alt) throws IOException {
        var lobby = server.overworld();
        var head = WaitingArea.FEET.above();
        var folder = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
        var primary = folder.resolve(id(3) + ".dat");
        var backup = folder.resolve(id(3) + ".dat_old");
        byte[] good = Files.readAllBytes(primary), old = Files.readAllBytes(backup);
        check(lobby.setBlockAndUpdate(head, Blocks.STONE.defaultBlockState()), "backup obstruction");
        a.getInventory().setItem(9, ItemStack.EMPTY);
        server.getPlayerList().saveAll();
        host.saved(1);
        check(!alt.finish() && !alt.finish() && b.serverLevel() == east.level && PlayerBoundary.inside(b)
                && lobby.getBlockState(head).is(Blocks.STONE), "early or unauthorized return");
        HostTransfers.capture(b).exercise(true);
        check(Arrays.equals(good, Files.readAllBytes(primary)) && Arrays.equals(old, Files.readAllBytes(backup)),
                "changed host files without an authorized point");
        a.getInventory().setItem(9, new ItemStack(Items.APPLE, 2));
        lobby.setBlockAndUpdate(head, Blocks.AIR.defaultBlockState());
        server.getPlayerList().saveAll();
        host.saved(1, id(1), true);
        check(host.saved(3).get("Pos").equals(WaitingArea.position())
                && Arrays.equals(good, Files.readAllBytes(backup)), "save retry did not rotate the last good file");
        LogUtils.getLogger().info("C7 both blocked: main and backup unchanged, peer saved, handoff deferred twice");
    }

    private void verifyPack(Session session, boolean died) {
        var result = (Preparation) await(store.view(session));
        if (!died) intact(result.equipment());
        check(result.equipment().entries().size() == (died ? 0 : 2) && result.stash().entries().isEmpty()
                && await(store.insurance().balance(session)) == 15, "wrong extracted stock");
    }

    private void audit() {
        check(west.clean() && east.clean(), "unexpected entity on restart");
        try (var a = host.login(1); var b = host.login(3)) {
            home(a.player, 1, true);
            if (HostEffects.ENABLED) HostEffects.restored(a.player, b.player, "audit");
            if (BlockedRestart.requested(server)) {
                BlockedRestart.checkLater(a.player);
                LogUtils.getLogger().info("C32 next boot preserved AfterCut");
            }
            atFallback(b.player);
            var owner = people.login(1);
            verifyPack(owner, west.read().scene().bodies().getFirst().outcome() == DEAD);
            var other = people.login(3);
            var result = (Preparation) await(store.view(other));
            check(result.equipment().entries().isEmpty() && result.stash().entries().isEmpty()
                    && await(store.insurance().balance(other)) == 20, "gear escaped or other account charged");
            HostTransfers.capture(a.player).exercise(false);
            HostTransfers.capture(b.player).exercise(false);
            allowed(a.player, west);
            allowed(b.player, east);
            home(a.player, 1, true);
            atFallback(b.player);
        }
        LogUtils.getLogger().info("Host audit: scores 100/100, trial 15/20, leader outcome {}",
                west.read().scene().bodies().getFirst().outcome());
    }
}
