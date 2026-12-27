package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.DepotBridge;
import io.github.nanamimanatsu.mceft.motion.Loadout;
import io.github.nanamimanatsu.mceft.motion.MotionBody;
import io.github.nanamimanatsu.mceft.storage.StashService;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.entity.EntityEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.UUID;

/** Owns the movement step in the isolated integrated world. The client never supplies a position. */
public final class DepotServer {
    private static DepotServer current;
    private static StashService.View view;
    private static UUID owner;
    private static int equippedGrams;
    private final DepotSession run;
    private final ServerPlayer player;
    private final MotionBody body;
    private final Avatar avatar;
    private final ItemStack originalStack;
    private final int originalSlot;
    private double distance;
    private int tick;

    // Observe accepted versions on the server thread, including changes made in the open bag.
    public static void observe(UUID player, StashService.Reply reply) {
        owner = player;
        view = reply.view();
        equippedGrams = view == null ? 0 : Loadout.equippedGrams(view.items());
    }

    /** Vanilla travel would apply gravity a second time and discard the support used by StepSurface. */
    public static boolean drives(ServerPlayer player) {
        return current != null && player == current.player && current.run.active && !current.run.cancelled;
    }

    static void resize(EntityEvent.Size event) {
        if (current != null) current.avatar.resize(event);
    }

    static void tick(ServerTickEvent.Pre event) {
        var server = event.getServer();
        var request = Depot.session;
        if (current != null && (request != current.run || request.cancelled
                || !eligible(server, current.player))) close();
        if (request == null || request.cancelled || request.error != null) return;
        var player = server.getPlayerList().getPlayer(request.owner);
        if (!eligible(server, player) || !player.getUUID().equals(owner) || view == null) {
            request.error = "Lost the solo player or equipment session";
            return;
        }
        if (current == null) {
            try {
                current = new DepotServer(request, player);
                request.ready = true;
            } catch (IOException ex) {
                throw new UncheckedIOException(ex);
            }
        } else if (request.active) {
            current.move();
        }
    }

    private static boolean eligible(MinecraftServer server, ServerPlayer player) {
        return player != null && player.isAlive() && !player.isRemoved() && !player.isPassenger()
                && player.level() == server.overworld() && !player.isSpectator()
                && !server.isDedicatedServer() && !server.isPublished() && server.getPlayerCount() == 1
                && server.isSingleplayerOwner(player.getGameProfile())
                && server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().equals(Depot.SAVE);
    }

    private DepotServer(DepotSession run, ServerPlayer player) throws IOException {
        if (!Loadout.from(view).equals(run.expected)) throw new IllegalStateException("Stale equipment");
        this.run = run;
        this.player = player;
        avatar = new Avatar(player);
        body = new MotionBody(run.route.carry(run.expected.grams()), 60);
        var level = player.serverLevel();
        new DepotGround(level).prepare(run.name, run.route.hall());
        var inventory = player.getInventory();
        originalSlot = inventory.selected;
        originalStack = inventory.getItem(originalSlot);
        inventory.setItem(originalSlot, run.route == DepotRoute.ITEM ? new ItemStack(Items.STICK) : ItemStack.EMPTY);
        player.inventoryMenu.broadcastChanges();
        player.setSprinting(false);
        player.setShiftKeyDown(false);
        player.setDeltaMovement(Vec3.ZERO);
        player.teleportTo(level, run.route.start(), DepotRoute.Y, .5,
                run.route == DepotRoute.WEST ? 90 : -90, 0);
        player.resetFallDistance();
    }

    private void move() {
        var sample = run.input.take();
        var carry = run.route.carry(equippedGrams);
        var move = body.advance(carry, sample.keys(), avatar::fits);
        player.setYRot(sample.yaw());
        player.setXRot(sample.pitch());
        avatar.apply(move.height(), move.sprint());

        var start = player.position();
        var impulse = player.getDeltaMovement();
        var local = new Vec3(-move.right(), 0, move.forward()).yRot((float) -Math.toRadians(sample.yaw()));
        // Keep external velocity and gravity independent of the gate on voluntary movement.
        var step = local.add(impulse.x, impulse.y - .08, impulse.z);
        player.move(MoverType.SELF, step);
        player.setDeltaMovement(player.horizontalCollision ? 0 : impulse.x * .7,
                player.verticalCollision ? 0 : step.y * .98, player.horizontalCollision ? 0 : impulse.z * .7);
        var delta = player.position().subtract(start);
        player.setKnownMovement(delta);
        player.connection.resetPosition();
        player.serverLevel().getChunkSource().move(player);
        double travelled = delta.horizontalDistance();
        distance += travelled;
        double lean = Avatar.limit(player, player.getEyePosition(), player.getYRot(), move.lean());
        var state = body.finish(carry, travelled, lean);
        run.frame = new DepotSession.Frame(++tick, player.position(), DepotBridge.stepSupport(player), distance, travelled * 20,
                player.getEyeHeight(), player.getBoundingBox().getYsize(),
                !player.level().noCollision(player, player.getBoundingBox().deflate(1e-6)), carry, sample.keys(), state);
        run.trace.server(run.frame);
    }

    private static void close() {
        var old = current;
        current = null;
        old.avatar.release();
        old.player.connection.resetPosition();
        old.player.getInventory().selected = old.originalSlot;
        old.player.getInventory().setItem(old.originalSlot, old.originalStack);
        old.player.inventoryMenu.broadcastChanges();
        old.run.released = true;
    }

    static void stop() {
        if (current != null) close();
        owner = null;
        view = null;
        equippedGrams = 0;
    }
}
