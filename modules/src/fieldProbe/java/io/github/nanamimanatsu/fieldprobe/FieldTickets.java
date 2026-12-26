package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.storage.FieldRun;
import io.github.nanamimanatsu.mceft.storage.FieldStore;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.common.world.chunk.ForcedChunkManager;
import net.neoforged.neoforge.common.world.chunk.RegisterTicketControllersEvent;
import net.neoforged.neoforge.common.world.chunk.TicketController;
import net.neoforged.neoforge.common.world.chunk.TicketHelper;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.*;
import static io.github.nanamimanatsu.mceft.storage.FieldRun.Phase.*;
import static io.github.nanamimanatsu.mceft.storage.FieldTemplate.SITES;

/** Each allocation has its own immutable raid UUID. Never restore by dimension alone. */
final class FieldTickets {
    private final TicketController controller = new TicketController(
            ResourceLocation.fromNamespaceAndPath("mceft_fields", "trials"), this::restore);
    private final Map<String, UUID> active = new HashMap<>();
    private FieldStore fields;
    int discarded;

    void register(RegisterTicketControllersEvent event) { event.register(controller); }

    void bind(FieldStore fields) { this.fields = fields; }

    private void restore(ServerLevel level, TicketHelper helper) {
        var site = level.dimension().location().toString();
        var run = SITES.contains(site) ? await(fields.inspect(site)) : null;
        helper.getBlockTickets().keySet().forEach(helper::removeAllTickets);
        helper.getEntityTickets().forEach((owner, chunks) -> {
            if (run != null && (run.phase() == RUNNING || run.phase() == SEALED) && owner.equals(run.key().raid())
                    && chunks.nonTicking().isEmpty() && chunks.ticking().size() == 1
                    && chunks.ticking().contains(ChunkPos.asLong(0, 0))) {
                active.put(site, owner);
            } else {
                helper.removeAllTickets(owner);
                discarded++;
            }
        });
    }

    boolean holds(ServerLevel level, FieldRun run) {
        return run.key().raid() != null && run.key().raid().equals(active.get(run.key().dimension()))
                && ForcedChunkManager.hasForcedChunks(level);
    }

    void hold(ServerLevel level, FieldRun run) {
        var key = run.key();
        check(!active.containsKey(key.dimension()) && !ForcedChunkManager.hasForcedChunks(level), "site already held");
        check(controller.forceChunk(level, key.raid(), 0, 0, true, true), "ticket creation failed");
        active.put(key.dimension(), key.raid());
    }

    boolean release(ServerLevel level, FieldRun run) {
        var key = run.key();
        if (holds(level, run)) {
            if (!controller.forceChunk(level, key.raid(), 0, 0, false, true)) return false;
            active.remove(key.dimension(), key.raid());
        }
        return !ForcedChunkManager.hasForcedChunks(level);
    }

    void injectStale(ServerLevel level) {
        check(controller.forceChunk(level, UUID.randomUUID(), 0, 0, true, true), "stale ticket fixture failed");
    }
}
