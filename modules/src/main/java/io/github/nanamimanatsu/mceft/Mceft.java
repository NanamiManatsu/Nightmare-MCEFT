package io.github.nanamimanatsu.mceft;

import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.audio.step.StepCadence;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.environment.MapLibrary;
import io.github.nanamimanatsu.mceft.storage.StashService;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.Util;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import org.slf4j.Logger;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Mod(Mceft.ID)
public final class Mceft {
    public static final String ID = "mceft";
    private static final Logger LOG = LogUtils.getLogger();
    private volatile ItemCatalog catalog;

    static final StashInbox INBOX = new StashInbox();
    static final EnvironmentInbox ENVIRONMENT = new EnvironmentInbox();
    static final MapInbox MAP = new MapInbox();
    private StashService stashes;
    private EnvironmentRounds rounds;
    static EditorChannel.Preview PREVIEW;
    private MapLibrary maps;
    private MapTrials trials;
    private final MapEditor editor = new MapEditor(() -> maps);

    public Mceft(IEventBus modBus) {
        modBus.addListener(this::register);
        NeoForge.EVENT_BUS.addListener(editor::register);
        NeoForge.EVENT_BUS.addListener(this::logout);
        NeoForge.EVENT_BUS.addListener(this::start);
        NeoForge.EVENT_BUS.addListener(this::stop);
        NeoForge.EVENT_BUS.addListener(this::tick);
        LOG.info("MCEFT initialized");
    }

    private void register(RegisterPayloadHandlersEvent event) {
        var map = event.registrar("1").optional();
        map.playToServer(MapChannel.Start.TYPE, MapChannel.Start.CODEC, (packet, context) ->
                subscribe(new EnvironmentChannel.Request(packet.session(), packet.subscription(), true), context, ""));
        map.playToServer(MapChannel.Join.TYPE, MapChannel.Join.CODEC, (packet, context) ->
                subscribe(new EnvironmentChannel.Request(packet.session(), packet.subscription(), true), context, packet.name()));
        map.playToClient(EditorChannel.Preview.TYPE, EditorChannel.Preview.CODEC,
                (packet, context) -> PREVIEW = packet.layout() == null ? null : packet);
        map.playToClient(MapChannel.Layout.TYPE, MapChannel.Layout.CODEC, (packet, context) -> {
            var view = INBOX.view();
            if (view != null) MAP.accept(view.session(), ENVIRONMENT.read(view.session(), Util.getMillis()), packet);
        });
        map.playToClient(MapChannel.Portals.TYPE, MapChannel.Portals.CODEC, (packet, context) -> {
            var view = INBOX.view();
            if (view != null) MAP.accept(view.session(), ENVIRONMENT.read(view.session(), Util.getMillis()), packet);
        });
        map.playToClient(MapChannel.State.TYPE, MapChannel.State.CODEC, (packet, context) -> {
            var view = INBOX.view();
            if (view != null && MAP.accept(view.session(), ENVIRONMENT.read(view.session(), Util.getMillis()), packet)
                    && context.listener().hasChannel(StepChannel.TYPE)) MAP.bindSteps(context.player().getUUID());
        });
        map.playToClient(StepChannel.TYPE, StepChannel.CODEC, (packet, context) -> {
            var view = INBOX.view();
            if (view != null) MAP.accept(view.session(), ENVIRONMENT.read(view.session(), Util.getMillis()), packet);
        });
        map.playToServer(BagChannel.State.TYPE, BagChannel.State.CODEC, (packet, context) -> {
            var player = context.player();
            if (trials != null && stashes != null && context.listener().hasChannel(BagChannel.Sound.TYPE)
                    && stashes.hasSession(player.getUUID(), packet.session())) {
                trials.bagState(player.getUUID(), packet);
            }
        });
        map.playToClient(BagChannel.Sound.TYPE, BagChannel.Sound.CODEC, (packet, context) -> {
            var view = INBOX.view();
            if (view != null) MAP.accept(view.session(), ENVIRONMENT.read(view.session(), Util.getMillis()), packet);
        });
        var environment = event.registrar("1").optional();
        environment.playToServer(EnvironmentChannel.Request.TYPE, EnvironmentChannel.Request.CODEC,
                (packet, context) -> subscribe(packet, context, null));
        environment.playToClient(EnvironmentChannel.Sync.TYPE, EnvironmentChannel.Sync.CODEC, (packet, context) -> {
            var view = INBOX.view();
            if (view != null) ENVIRONMENT.accept(view.session(), packet, Util.getMillis());
        });
        var registrar = event.registrar("3").optional();
        registrar.playToServer(StashChannel.Request.TYPE, StashChannel.Request.CODEC, this::request);
        registrar.playToClient(StashChannel.Response.TYPE, StashChannel.Response.CODEC, (packet, context) -> {
            if (!INBOX.accept(packet) || INBOX.screenReply() || packet.reply().status().equals("closed")) return;
            var reply = packet.reply();
            var view = reply.view();
            var player = context.player();
            player.displayClientMessage(Component.literal("MCEFT " + reply.status()
                    + (view == null ? "" : " v" + view.version() + " · " + view.items().size() + " 件")), false);
            if (view != null) for (var entry : view.items()) {
                var grid = entry.grid();
                player.displayClientMessage(Component.literal(entry.template().key() + " ×" + entry.quantity()
                        + " " + entry.id() + " → " + (entry.container() == null ? "root" : entry.container())
                        + " " + (grid == null ? entry.slot() : grid.name() + " " + grid.x() + "," + grid.y() + " " + grid.rotation())), false);
            }
        });
    }

    private void subscribe(EnvironmentChannel.Request packet, IPayloadContext context, String mapName) {
        var player = (ServerPlayer) context.player();
        if (rounds == null || !player.connection.hasChannel(EnvironmentChannel.Sync.TYPE)
                || mapName != null && !player.connection.hasChannel(MapChannel.State.TYPE)
                || mapName != null && !mapName.isEmpty() && !player.connection.hasChannel(MapChannel.Layout.TYPE)
                || !stashes.hasSession(player.getUUID(), packet.session())) return;
        var listener = new EnvironmentRounds.Listener(player.getUUID(), packet.session(), packet.subscription());
        if (!packet.join()) {
            rounds.leave(listener);
            trials.leave(listener);
            return;
        }
        long now = Util.getMillis();
        syncEnvironment(player.server, now);
        var update = rounds.join(listener, now, Instant.now().getEpochSecond());
        context.reply(EnvironmentChannel.Sync.of(update, true));
        if (mapName == null) {
            trials.disconnect(player.getUUID());
            return;
        }
        if (player.isAlive() && !player.isSpectator()) {
            try {
                var snapshot = trials.join(mapName, listener, update.round().id(), feet(player));
                if (snapshot != null) context.reply(snapshot);
                return;
            } catch (IOException ex) {
                player.displayClientMessage(Component.literal("无法加入地图 · " + ex.getMessage()), false);
            }
        }
        trials.disconnect(player.getUUID());
        context.reply(MapChannel.State.of(listener, update.round().id(), update.elapsedMs(), null, null));
    }

    private static MapTrial.Feet feet(ServerPlayer player) {
        return new MapTrial.Feet(player.level().dimension().location(), player.getX(), player.getY(), player.getZ());
    }

    private void tick(ServerTickEvent.Post event) {
        if (rounds != null) syncEnvironment(event.getServer(), Util.getMillis());
    }

    private void syncEnvironment(MinecraftServer server, long now) {
        var updates = rounds.tick(now);
        // Resolve an exact-deadline exit before delivering the final clock pulse.
        if (!trials.empty()) {
            trials.tick(rounds.elapsedMs(), new MapTrial.Players() {
                private ServerPlayer connected(EnvironmentRounds.Listener listener) {
                    var player = server.getPlayerList().getPlayer(listener.player());
                    return player != null && player.connection.hasChannel(MapChannel.State.TYPE)
                            && stashes.hasSession(listener.player(), listener.session()) ? player : null;
                }

                @Override public MapTrial.Feet locate(EnvironmentRounds.Listener listener) {
                    var player = connected(listener);
                    return player == null || !player.isAlive() || player.isSpectator() ? null : feet(player);
                }

                @Override public StepCadence.Sample motion(EnvironmentRounds.Listener listener, MapTrial.Feet feet) {
                    var p = connected(listener);
                    if (p == null || !p.connection.hasChannel(StepChannel.TYPE)) return null;
                    boolean excluded = p.isPassenger() || p.isSwimming() || p.isUnderWater() || p.isFallFlying()
                            || p.getAbilities().flying || p.isSleeping() || p.isSilent();
                    return new StepCadence.Sample(feet.x(), feet.y(), feet.z(), p.getYRot(), !excluded && StepSurface.grounded(p),
                            p.isSprinting(), p.isCrouching(), excluded);
                }

                @Override public Surface surface(EnvironmentRounds.Listener listener, List<MapLayout.Marker> overrides) {
                    var p = connected(listener);
                    return p == null ? null : StepSurface.at(p, overrides);
                }

                @Override public void send(EnvironmentRounds.Listener listener, StepChannel step) {
                    var player = connected(listener);
                    if (player != null && player.connection.hasChannel(StepChannel.TYPE)) {
                        PacketDistributor.sendToPlayer(player, step);
                    }
                }

                @Override public void send(EnvironmentRounds.Listener listener, BagChannel.Sound sound) {
                    var player = connected(listener);
                    if (player != null && player.connection.hasChannel(BagChannel.Sound.TYPE)) {
                        PacketDistributor.sendToPlayer(player, sound);
                    }
                }

                @Override public Map<String, Integer> sample(EnvironmentRounds.Listener listener, PortalSensors sensors) {
                    var player = connected(listener);
                    return player == null ? Map.of() : sensors.sample(player.serverLevel());
                }

                @Override public void send(EnvironmentRounds.Listener listener, MapChannel.Portals packet) {
                    var player = connected(listener);
                    if (player != null && player.connection.hasChannel(MapChannel.Portals.TYPE)) {
                        PacketDistributor.sendToPlayer(player, packet);
                    }
                }

                @Override public void send(EnvironmentRounds.Listener listener, MapChannel.State state) {
                    var player = connected(listener);
                    if (player != null) PacketDistributor.sendToPlayer(player, state);
                }
            });
        }
        for (var update : updates) {
            var listener = update.listener();
            var player = server.getPlayerList().getPlayer(listener.player());
            if (player == null || !stashes.hasSession(listener.player(), listener.session())
                    || !player.connection.hasChannel(EnvironmentChannel.Sync.TYPE)) {
                rounds.leave(listener);
                continue;
            }
            PacketDistributor.sendToPlayer(player, EnvironmentChannel.Sync.of(update, false));
        }
    }

    private void request(StashChannel.Request packet, IPayloadContext context) {
        var player = (ServerPlayer) context.player();
        if (!player.connection.hasChannel(StashChannel.Response.TYPE)) return;
        StashService.Reply result = new StashService.Reply("unavailable", null);
        if (stashes != null) {
            if ("leave".equals(packet.command()) && stashes.hasSession(player.getUUID(), packet.session())) {
                rounds.disconnect(player.getUUID());
                trials.disconnect(player.getUUID());
            }
            try {
                result = stashes.handle(player.getUUID(), player.hasPermissions(2), packet.session(),
                        packet.version(), packet.command());
            } catch (IOException | RuntimeException ex) {
                LOG.error("MCEFT stash unavailable", ex);
            }
        }
        context.reply(new StashChannel.Response(packet.request(), result));
    }

    private void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        editor.disconnect(player.getUUID());
        if (stashes == null) return;
        rounds.disconnect(player.getUUID());
        trials.disconnect(player.getUUID());
        try { stashes.disconnect(player.getUUID()); }
        catch (IOException ex) { LOG.error("MCEFT failed to close stash", ex); }
    }

    /**
     * Server thread only. Query the pinned named map once when preparing a feature for this round.
     * Empty optional means no matching active map. A present empty list means no markers of this type.
     * Resolving profiles and actually spawning entities or items belongs to each consuming system.
     */
    public Optional<List<MapLayout.Marker>> markers(UUID raid, String mapName, String type) {
        return trials == null ? Optional.empty() : trials.markers(raid, mapName, type);
    }

    public Optional<ItemCatalog> catalog() {
        return Optional.ofNullable(catalog);
    }

    private void start(ServerStartingEvent event) {
        maps = new MapLibrary(event.getServer().getWorldPath(LevelResource.ROOT).resolve(ID).resolve("maps"));
        trials = new MapTrials(maps);
        StepRouting.trials = trials;
        catalog = null;
        try {
            var loaded = ItemCatalog.load(FMLPaths.CONFIGDIR.get().resolve(ID).resolve("items"));
            catalog = loaded;
            stashes = new StashService(event.getServer().getWorldPath(LevelResource.ROOT)
                    .resolve(ID).resolve("stashes"), loaded);
            rounds = new EnvironmentRounds();
            LOG.info("MCEFT loaded {} template revisions", loaded.revisionCount());
        } catch (IOException | UncheckedIOException ex) {
            LOG.error("MCEFT catalog unavailable. Fix configuration and restart: {}", ex.getMessage(), ex);
        }
    }

    private void stop(ServerStoppedEvent event) {
        catalog = null;
        rounds = null;
        StepRouting.trials = null;
        trials = null;
        editor.clear();
        maps = null;
        try {
            if (stashes != null) stashes.close();
        } catch (IOException ex) {
            LOG.error("MCEFT failed to close stashes", ex);
        } finally {
            stashes = null;
        }
    }
}
