package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.fieldprobe.mixin.FieldHostStorage;
import io.github.nanamimanatsu.mceft.storage.Admission;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore;
import io.github.nanamimanatsu.mceft.storage.FieldRun;
import io.github.nanamimanatsu.mceft.storage.FieldTemplate;
import io.github.nanamimanatsu.mceft.storage.TrialAccounts;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.PlayerEnderChestContainer;
import net.minecraft.world.level.Level;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.util.TriState;
import net.neoforged.neoforge.event.entity.EntityTravelToDimensionEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.neoforge.event.entity.player.ItemEntityPickupEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.entity.player.PlayerXpEvent;
import net.neoforged.neoforge.event.level.BlockEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;

/** Server-thread authority. A player object and a particular placement in a raid own one return. */
public final class PlayerBoundary {
    private static final Map<UUID, PlayerBoundary> active = new HashMap<>();
    private static boolean installed;
    private final ServerPlayer player;
    private final AdmissionStore store;
    private final AdmissionStore.Session session;
    private final TrialGround site;
    private final FieldRun.Key key;
    private final UUID actor;
    private final HostState host;
    private ResourceKey<Level> movingTo;

    private PlayerBoundary(ServerPlayer player, AdmissionStore store, AdmissionStore.Session session,
                           TrialGround site, FieldRun.Key key, UUID actor) {
        this.player = player;
        this.store = store;
        this.session = session;
        this.site = site;
        this.key = key;
        this.actor = actor;
        host = new HostState(player);
    }

    static void install(IEventBus bus) {
        installed = true;
        bus.addListener((ItemEntityPickupEvent.Pre e) -> {
            if (inside(e.getPlayer())) e.setCanPickup(TriState.FALSE);
        });
        bus.addListener((PlayerXpEvent.PickupXp e) -> {
            if (inside(e.getEntity())) e.setCanceled(true);
        });
        bus.addListener((LivingIncomingDamageEvent e) -> {
            if (e.getEntity() instanceof Player p && inside(p)) e.setCanceled(true);
        });
        bus.addListener((EntityTravelToDimensionEvent e) -> {
            if (e.getEntity() instanceof ServerPlayer p && blocked(p, e.getDimension())) e.setCanceled(true);
        });
        bus.addListener((PlayerInteractEvent.RightClickBlock e) -> {
            if (inside(e.getEntity())) e.setCanceled(true);
        });
        bus.addListener((PlayerInteractEvent.EntityInteract e) -> {
            if (inside(e.getEntity())) e.setCanceled(true);
        });
        bus.addListener((BlockEvent.BreakEvent e) -> {
            if (inside(e.getPlayer())) e.setCanceled(true);
        });
    }

    private static PlayerBoundary owner(Player player) {
        if (!installed || player == null) return null;
        var entry = active.get(player.getUUID());
        return entry != null && entry.player == player ? entry : null;
    }

    public static boolean inside(Player player) { return owner(player) != null; }

    public static boolean guarded(PlayerEnderChestContainer chest) {
        if (!installed) return false;
        for (var entry : active.values()) {
            if (entry.player.getEnderChestInventory() == chest) return !entry.host.restoringEnder();
        }
        return false;
    }

    public static boolean blocked(ServerPlayer player, ResourceKey<Level> target) {
        if (!installed) return false;
        var entry = owner(player);
        if (entry == null) return FieldTemplate.SITES.contains(target.location().toString());
        return !target.equals(entry.movingTo);
    }

    public static boolean authorizeLogin(ServerPlayer player, CompoundTag file) {
        return !installed || HostState.authorizeLogin(player, file);
    }

    public static boolean deferSave(Player player) {
        var entry = owner(player);
        return entry != null && entry.host.destination() == null;
    }

    public static CompoundTag saving(Player player, CompoundTag file) {
        var entry = owner(player);
        if (entry != null) entry.host.preserve(file);
        return WaitingArea.redirect(file);
    }

    static ServerPlayer controller(FieldRun.Key key, UUID actor) {
        for (var entry : active.values()) {
            if (key.equals(entry.key) && actor.equals(entry.actor)) return entry.player;
        }
        return null;
    }

    static PlayerBoundary enter(ServerPlayer player, AdmissionStore store, AdmissionStore.Session session,
                                TrialGround site, FieldRun.Key expected) {
        return enter(player, store, session, site, expected,
                p -> ((FieldHostStorage) p.server.getPlayerList()).field$storage().save(p));
    }

    // The fixture can withhold a write, but never skip the read-back check.
    static PlayerBoundary enter(ServerPlayer player, AdmissionStore store, AdmissionStore.Session session,
                                TrialGround site, FieldRun.Key expected, Consumer<ServerPlayer> save) {
        check(installed && player.server.isSameThread() && player.server.getPlayerList().getPlayer(player.getUUID()) == player
                && !active.containsKey(player.getUUID()), "wrong connected player");
        check(await(TrialAccounts.owns(store, session, player.getUUID())), "another account");
        var live = await(store.fields().presence(session)).orElseThrow();
        var run = site.read();
        check(live.controls() && expected.equals(run.key()) && live.stamp().equals(run.stamp())
                && site.site.equals(expected.dimension()), "no control over this site");
        var body = live.self();
        check(controller(expected, body.participation()) == null, "second controller");
        site.verify(run);
        var entry = new PlayerBoundary(player, store, session, site, expected, body.participation());
        active.put(player.getUUID(), entry);
        try {
            save.accept(player);
            entry.host.verifyCheckpoint(player);
        } catch (RuntimeException | Error failure) {
            active.remove(player.getUUID(), entry);
            throw failure;
        }
        try {
            HostState.hide(player, body.health());
            var pos = body.position();
            site.actor(body.participation()).discard();
            entry.movingTo = site.level.dimension();
            player.teleportTo(site.level, pos.x(), pos.y(), pos.z(), 0, 0);
            entry.movingTo = null;
            site.verify(run);
            site.markControllers(run);
            return entry;
        } catch (RuntimeException | Error failure) {
            entry.returnHome();
            throw failure;
        }
    }

    boolean finish() {
        if (owner(player) != this) return false;
        var live = await(store.fields().presence(session));
        if (live.isPresent() && live.get().controls()) return false;
        return returnHome();
    }

    private boolean returnHome() {
        var at = host.destination();
        if (at == null) return false;
        movingTo = Level.OVERWORLD;
        try {
            FieldPilot.detach(player);
            host.restore(player, at);
        } finally {
            movingTo = null;
        }
        check(active.remove(player.getUUID(), this), "unexpected controller change");
        restoreBody();
        return true;
    }

    /** PlayerList.remove has saved the host and removed the real entity before this callback. */
    public static void removed(ServerPlayer player) {
        var entry = owner(player);
        if (entry == null) return;
        FieldPilot.suspend(player, entry.site);
        active.remove(player.getUUID(), entry);
        try {
            await(entry.store.disconnect(entry.session));
        } catch (java.util.concurrent.CompletionException error) {
            if (!(error.getCause() instanceof Admission.Rejected r && r.reason() == Admission.Reason.STALE_CONNECTION)) {
                throw error;
            }
        }
        entry.restoreBody();
    }

    private void restoreBody() {
        var run = site.read();
        if (run.phase() == FieldRun.Phase.RUNNING && key.equals(run.key()) && !site.returning(run)) {
            site.project(run);
            site.markControllers(run);
        }
    }
}
