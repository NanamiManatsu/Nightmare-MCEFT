package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.storage.AdmissionStore.Session;
import io.github.nanamimanatsu.mceft.storage.FieldRun;
import io.github.nanamimanatsu.mceft.storage.FieldRun.*;
import io.github.nanamimanatsu.mceft.storage.FieldStore;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.world.chunk.ForcedChunkManager;

import java.util.*;
import java.util.function.Predicate;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Outcome.ALIVE;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Phase.*;
import static io.github.nanamimanatsu.mceft.storage.FieldTemplate.*;

/** Projection and census of the entire managed volume. Only these test dimensions are writable. */
final class TrialGround {
    private static final TicketType<ChunkPos> INSPECT = TicketType.create("field_inspect", Comparator.comparingLong(ChunkPos::toLong));
    private static final ChunkPos CHUNK = new ChunkPos(0, 0);
    private final FieldStore fields;
    private final FieldTickets tickets;
    final ServerLevel level;
    final String site;
    final BlockPos door, window, crate, guard;
    final Map<UUID, FieldPilot.Rest> resting = new HashMap<>();

    private final boolean route;

    TrialGround(ServerLevel level, FieldStore fields, FieldTickets tickets, boolean route) {
        this.route = route;
        this.level = level;
        this.fields = fields;
        this.tickets = tickets;
        site = level.dimension().location().toString();
        var layout = DEPOT.bind(site);
        door = corner(layout, "front");
        window = corner(layout, "glass");
        crate = corner(layout, "crate");
        guard = corner(layout, "guard");
        // A synchronous getChunk alone expires before the persistent entity sections arrive.
        level.getChunkSource().addRegionTicket(INSPECT, CHUNK, 2, CHUNK);
    }

    private static BlockPos corner(MapLayout map, String id) {
        var box = map.zones().stream().filter(z -> z.id().equals(id)).findFirst().orElseThrow().box();
        return new BlockPos(box.x0(), box.y0(), box.z0());
    }

    FieldRun read() { return await(fields.inspect(site)); }
    boolean loaded() { return level.areEntitiesLoaded(CHUNK.toLong()); }
    void endInspection() { level.getChunkSource().removeRegionTicket(INSPECT, CHUNK, 2, CHUNK); }

    private void requireCurrent(FieldRun run) {
        check(run.equals(read()) && loaded(), "stale batch or unloaded field");
    }

    private Iterable<BlockPos> volume() {
        return BlockPos.betweenClosed(AREA.x0(), AREA.y0() - 1, AREA.z0(), AREA.x1() - 1, AREA.y1() - 1, AREA.z1() - 1);
    }

    private BlockState expected(BlockPos p, Scene scene) {
        if (route) {
            if (p.getY() < AREA.y0() && p.getX() >= 3 && p.getX() <= 10) return Blocks.OAK_PLANKS.defaultBlockState();
            if (p.getZ() == door.getZ()) {
                if (p.getX() >= 7 && p.getX() <= 8 && p.getY() == 65)
                    return Blocks.SMOOTH_STONE_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP);
                if (p.getX() == 10 && p.getY() == 64) return Blocks.OAK_SLAB.defaultBlockState();
            }
        }
        if (p.getY() < AREA.y0()) return Blocks.STONE.defaultBlockState();
        if (p.equals(door) || p.equals(door.above())) {
            return Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, route ? Direction.EAST : Direction.NORTH)
                    .setValue(DoorBlock.OPEN, scene != null && scene.open())
                    .setValue(DoorBlock.HALF, p.equals(door) ? DoubleBlockHalf.LOWER : DoubleBlockHalf.UPPER);
        }
        if (p.equals(window)) return (scene != null && scene.broken() ? Blocks.AIR : Blocks.GLASS).defaultBlockState();
        if (p.equals(crate)) return Blocks.BARREL.defaultBlockState();
        return (p.getX() == door.getX() ? Blocks.STONE_BRICKS : Blocks.AIR).defaultBlockState();
    }

    private void place(BlockPos p, Scene scene) {
        level.setBlock(p, expected(p, scene), Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }

    private BarrelBlockEntity barrel() { return (BarrelBlockEntity) level.getBlockEntity(crate); }

    private static ItemStack sample(Scene scene) {
        if (scene == null || scene.taken()) return ItemStack.EMPTY;
        var item = new ItemStack(Items.AMETHYST_SHARD);
        item.set(DataComponents.CUSTOM_NAME, Component.literal(scene.loot().toString()));
        return item;
    }

    private boolean matches(Scene scene) {
        if (!loaded()) return false;
        for (var p : volume()) if (level.getBlockState(p) != expected(p, scene)) return false;
        var barrel = barrel();
        if (barrel == null || !ItemStack.matches(barrel.getItem(0), sample(scene))) return false;
        for (int i = 1; i < barrel.getContainerSize(); i++) if (!barrel.getItem(i).isEmpty()) return false;
        return true;
    }

    private List<Entity> actors() {
        var result = new ArrayList<Entity>();
        level.getAllEntities().forEach(result::add);
        return result;
    }

    boolean clean() {
        return matches(null) && actors().isEmpty() && level.players().isEmpty() && !ForcedChunkManager.hasForcedChunks(level);
    }

    void initialize() {
        var initial = read();
        check(initial.phase() == FREE && loaded() && actors().isEmpty(), "field not fresh");
        for (var p : volume()) check(level.isEmptyBlock(p), "unexpected terrain in fresh world");
        for (var p : volume()) place(p, null);
        check(clean(), "initial baseline");
        await(fields.verify(initial.stamp(), true));
    }

    void prepare(FieldRun allocation) {
        requireCurrent(allocation);
        check(allocation.phase() == PREPARING && clean(), "unclean reservation");
        tickets.hold(level, allocation);
        check(tickets.holds(level, allocation) && matches(null), "field preflight");
        await(fields.verify(allocation.stamp(), true));
    }

    private static String tag(FieldRun run) { return "trial." + run.key().raid(); }

    private Villager spawn(FieldRun run, UUID id, Point at) {
        var entity = new Villager(EntityType.VILLAGER, level);
        entity.setUUID(id);
        entity.setNoAi(true);
        entity.setSilent(true);
        entity.setNoGravity(true);
        entity.setPersistenceRequired();
        entity.addTag(tag(run));
        entity.moveTo(at.x(), at.y(), at.z(), 0, 0);
        check(level.addFreshEntity(entity), "duplicate field actor");
        return entity;
    }

    Villager actor(UUID id) { return (Villager) Objects.requireNonNull(level.getEntity(id), "Missing actor"); }

    private Point sentry() { return new Point(guard.getX() + 0.5, guard.getY(), guard.getZ() + 0.5); }

    // Capture before the first pilot moves. Reading another live entity half-way through this
    // tick would let seat order decide whether the second pilot still sees a clear destination.
    private Stamp occupancyStamp;
    private Map<UUID, AABB> occupancy = Map.of();

    Predicate<AABB> occupiedByOthers(FieldRun run, UUID self) {
        check(run.key().dimension().equals(site) && run.phase() == RUNNING, "wrong field for body check");
        if (!run.stamp().equals(occupancyStamp)) {
            var boxes = new HashMap<UUID, AABB>();
            for (var b : run.scene().bodies()) {
                if (b.outcome() != ALIVE) continue;
                var id = b.participation();
                var live = PlayerBoundary.controller(run.key(), id);
                Entity person = live != null ? live : actor(id);
                check(person.level() == level && person.isAlive(), "missing body for occupancy");
                var p = b.position();
                boxes.put(id, person.getBoundingBox().move(
                        p.x() - person.getX(), p.y() - person.getY(), p.z() - person.getZ()));
            }
            occupancy = Map.copyOf(boxes);
            occupancyStamp = run.stamp();
        }
        var snapshot = occupancy;
        check(snapshot.containsKey(self), "unknown body for occupancy");
        return box -> {
            for (var e : snapshot.entrySet()) if (!e.getKey().equals(self) && e.getValue().intersects(box)) return true;
            return false;
        };
    }

    /**
     * The ledger settles all bodies in one transaction. Native players leave one at a time on the
     * server thread. Until the last one leaves, their entities must not be projected as live again.
     */
    boolean returning(FieldRun run) {
        if (run.scene() == null) return false;
        boolean pending = false;
        for (var body : run.scene().bodies()) {
            if (body.outcome() == ALIVE) continue;
            var player = PlayerBoundary.controller(run.key(), body.participation());
            if (player == null) continue;
            check(body.recorded() && player.serverLevel() == level && level.getEntity(player.getUUID()) == player
                    && level.getEntity(body.participation()) == null, "invalid pending return");
            pending = true;
        }
        return pending;
    }

    /** Commit all physical bodies and advance the clock in the same field transaction. */
    FieldRun drive(FieldRun run, Map<Session, Point> measured) {
        check(!returning(run), "movement before completed returns");
        if (resting.isEmpty()) return await(fields.drive(run.stamp(), measured));
        requireCurrent(run);
        var proxies = new LinkedHashMap<UUID, Point>();
        for (var entry : resting.entrySet()) {
            var id = entry.getKey();
            var saved = entry.getValue();
            var body = run.scene().body(id);
            if (body.outcome() != ALIVE) continue;
            check(run.key().equals(saved.key()) && saved.atMs() == run.scene().elapsedMs()
                    && PlayerBoundary.controller(run.key(), id) == null
                    && actorMatches(run, id, body.position(), body.health()), "stale disconnected body");
            var pos = saved.body().advance(actor(id), occupiedByOthers(run, id));
            proxies.put(id, new Point(pos.x, pos.y, pos.z));
        }
        var next = await(fields.drive(run.stamp(), measured, proxies));
        resting.entrySet().removeIf(e -> next.scene().body(e.getKey()).outcome() != ALIVE);
        resting.replaceAll((id, saved) -> new FieldPilot.Rest(next.key(), next.scene().elapsedMs(), saved.body()));
        if (next.phase() == RUNNING && !returning(next)) project(next);
        return next;
    }

    void project(FieldRun run) {
        requireCurrent(run);
        check(run.phase() == RUNNING && tickets.holds(level, run), "missing running ticket");
        var scene = run.scene();
        for (var p : List.of(door, door.above(), window)) place(p, scene);
        barrel().setItem(0, sample(scene));
        barrel().setChanged();
        if (level.getEntity(scene.sentry()) == null) spawn(run, scene.sentry(), sentry());
        for (var b : scene.bodies()) {
            var entity = level.getEntity(b.participation());
            var online = PlayerBoundary.controller(run.key(), b.participation());
            if (online != null) {
                check(entity == null && b.outcome() == ALIVE && online.serverLevel() == level, "overlapping field bodies");
                var point = b.position();
                online.setPos(point.x(), point.y(), point.z());
                online.setHealth(b.health());
                continue;
            }
            if (b.outcome() != ALIVE) {
                resting.remove(b.participation());
                if (entity != null && entity.getTags().contains(tag(run))) entity.discard();
                continue;
            }
            var actor = entity == null ? spawn(run, b.participation(), b.position()) : actor(b.participation());
            check(actor.getTags().contains(tag(run)), "wrong actor owner");
            actor.setPos(b.position().x(), b.position().y(), b.position().z());
            actor.setHealth(b.health());
            var saved = resting.get(b.participation());
            if (saved != null) saved.body().project(actor);
        }
        verify(run);
    }

    private boolean actorMatches(FieldRun run, UUID id, Point at, int health) {
        var p = PlayerBoundary.controller(run.key(), id);
        if (p != null) return level.getEntity(id) == null && level.getEntity(p.getUUID()) == p && p.isAlive()
                && p.getHealth() == health && p.distanceToSqr(at.x(), at.y(), at.z()) < 1e-6;
        return level.getEntity(id) instanceof Villager v && v.getTags().contains(tag(run)) && v.isAlive()
                && v.getHealth() == health && v.distanceToSqr(at.x(), at.y(), at.z()) < 1e-6;
    }

    // Only the managed sentry shares the lifetime and entity storage of this allocation's stand-ins.
    // It carries participation IDs, never host items, profiles, positions, or the recovery test's witness.
    static final String CONTROL = "mceft_fields:control";

    private static CompoundTag seats(FieldRun run, Set<UUID> actors) {
        var data = new CompoundTag();
        data.putString("Site", run.key().dimension());
        data.putLong("Batch", run.key().batch());
        data.putUUID("Raid", run.key().raid());
        for (var id : actors) data.putBoolean(id.toString(), true);
        return data;
    }

    /** Called only after a verified handover, including normal logout. */
    void markControllers(FieldRun run) {
        var controlled = new HashSet<UUID>();
        for (var b : run.scene().bodies()) {
            if (b.outcome() == ALIVE && PlayerBoundary.controller(run.key(), b.participation()) != null)
                controlled.add(b.participation());
        }
        var metadata = actor(run.scene().sentry()).getPersistentData();
        if (controlled.isEmpty()) metadata.remove(CONTROL);
        else metadata.put(CONTROL, seats(run, controlled));
    }

    /** Before any connection can enter this field. Never repair terrain, foreign entities or missing NPCs. */
    boolean resume(FieldRun run) {
        requireCurrent(run);
        check(run.phase() == RUNNING && level.players().isEmpty() && resting.isEmpty(), "not a cold field");
        await(fields.verify(run.stamp(), false));
        var scene = run.scene();
        if (!(level.getEntity(scene.sentry()) instanceof Villager guard)) return false;
        var metadata = guard.getPersistentData();
        var missing = new HashSet<UUID>();
        if (metadata.contains(CONTROL)) {
            var saved = metadata.getCompound(CONTROL);
            var controlled = new HashSet<UUID>();
            for (var b : scene.bodies()) {
                var id = b.participation();
                if (saved.getBoolean(id.toString())) {
                    controlled.add(id);
                    if (b.outcome() == ALIVE) missing.add(id);
                }
            }
            if (controlled.isEmpty() || !saved.equals(seats(run, controlled))) return false;
        }
        if (!matchesActors(run, missing)) return false;
        for (var id : missing) {
            var body = scene.body(id);
            spawn(run, id, body.position()).setHealth(body.health());
        }
        verify(run);
        metadata.remove(CONTROL);
        return true;
    }

    private boolean matchesActors(FieldRun run, Set<UUID> absent) {
        var scene = run.scene();
        if (!tickets.holds(level, run) || !matches(scene) || !actorMatches(run, scene.sentry(), sentry(), 20))
            return false;
        int expected = 1;
        for (var b : scene.bodies()) {
            var id = b.participation();
            if (b.outcome() == ALIVE && !absent.contains(id)) {
                expected++;
                if (!actorMatches(run, id, b.position(), b.health())) return false;
            } else if (level.getEntity(id) != null || PlayerBoundary.controller(run.key(), id) != null) return false;
        }
        return actors().size() == expected;
    }

    void verify(FieldRun run) {
        requireCurrent(run);
        boolean ok = matchesActors(run, Set.of());
        await(fields.verify(run.stamp(), ok));
        check(ok, "field differs from committed scene " + site);
    }

    FieldRun hit(FieldRun run, UUID id, int damage) {
        requireCurrent(run);
        var body = actor(id);
        check(body.getTags().contains(tag(run)) && body.hurt(level.damageSources().generic(), damage),
                "offline hit did not reach body");
        int lost = run.scene().body(id).health() - (int) body.getHealth();
        check(lost == damage, "unexpected damage to fixture");
        var position = new Point(body.getX(), body.getY(), body.getZ());
        var next = await(fields.sample(run.stamp(), id, position, lost));
        project(next);
        return next;
    }

    FieldRun reset(FieldRun request) {
        requireCurrent(request);
        check(request.phase() == CLEANING, "cleanup not authorized");
        resting.clear();
        occupancyStamp = null;
        occupancy = Map.of();
        for (var entity : actors()) if (entity.getTags().contains(tag(request))) entity.discard();
        for (var p : List.of(door, door.above(), window)) place(p, null);
        if (level.getBlockEntity(crate) instanceof BarrelBlockEntity barrel) {
            barrel.clearContent();
            barrel.setChanged();
        }
        boolean ok = tickets.release(level, request) && clean();
        return await(fields.finishCleanup(request.stamp(), ok));
    }
}
