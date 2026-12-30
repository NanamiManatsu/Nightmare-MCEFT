package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.audio.step.StepCadence;
import io.github.nanamimanatsu.mceft.motion.Loadout;
import io.github.nanamimanatsu.mceft.motion.MotionDriver;
import io.github.nanamimanatsu.mceft.storage.StashService;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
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
    private final MotionDriver motor;
    private final DepotSlope slope;
    private final ItemStack originalStack;
    private final int originalSlot;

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

    public static StepCadence.Sample contact(ServerPlayer player) {
        var frame = drives(player) ? current.run.frame : null;
        return frame != null && player.position().distanceToSqr(frame.feet()) < 1e-6 ? frame.contact() : null;
    }

    static void resize(EntityEvent.Size event) {
        if (current != null) current.motor.resize(event);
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
        var level = player.serverLevel();
        var ground = new DepotGround(level);
        slope = ground.prepare(run.name, run.route);
        if (Depot.CHECK && run.route == DepotRoute.GRADE) ground.checkSlope(player, slope);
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
        motor = new MotionDriver(player, run.route.carry(run.expected.grams()), 60);
        player.resetFallDistance();
    }

    private void move() {
        var input = run.input.take();
        if (Depot.POSE_RATE > 0 && !input.keys().actions().isEmpty())
            run.trace.record(run.trace.now(), "consume", input.keys().actions().toString());
        var next = motor.advance(input, run.route.carry(equippedGrams), ignored -> false, slope);
        run.trace.server(next);
        run.frame = next;
    }

    private static void close() {
        var old = current;
        current = null;
        if (old.motor.needsClearance() && eligible(old.player.server, old.player)) {
            // F8 can end a trial in a one-block tunnel. Restore vanilla dimensions in clear space.
            old.player.teleportTo(old.run.route.start(), DepotRoute.Y, .5);
        }
        old.motor.release();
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
