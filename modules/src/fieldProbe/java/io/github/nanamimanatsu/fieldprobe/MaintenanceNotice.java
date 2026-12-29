package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.storage.Maintenance;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;

import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.*;

/** Once per live subscription. Subsequent time comes from its ordered field views, never the client clock. */
record MaintenanceNotice(UUID connection, UUID token, UUID raid, long announcedMs, long deadlineMs)
        implements CustomPacketPayload {
    private static final Type<MaintenanceNotice> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(
            "mceft_fields", "maintenance"));
    static final StreamCodec<FriendlyByteBuf, MaintenanceNotice> CODEC = StreamCodec.of((b, n) -> {
        b.writeUUID(n.connection);
        b.writeUUID(n.token);
        b.writeUUID(n.raid);
        b.writeVarLong(n.announcedMs);
        b.writeVarLong(n.deadlineMs);
    }, b -> new MaintenanceNotice(b.readUUID(), b.readUUID(), b.readUUID(), b.readVarLong(), b.readVarLong()));

    MaintenanceNotice {
        Objects.requireNonNull(connection);
        Objects.requireNonNull(token);
        Objects.requireNonNull(raid);
        if (announcedMs < 0 || deadlineMs <= announcedMs || deadlineMs - announcedMs > Maintenance.LIMIT_MS)
            throw new IllegalArgumentException("Invalid maintenance cutoff");
    }

    @Override public Type<MaintenanceNotice> type() { return TYPE; }

    static void register(RegisterPayloadHandlersEvent event, Consumer<MaintenanceNotice> receive) {
        event.registrar("1").playToClient(TYPE, CODEC, (message, context) -> receive.accept(message));
    }

    long remaining(Bind bind, Update view) {
        if (bind == null || view == null || !connection.equals(bind.connection()) || !token.equals(bind.token())
                || !raid.equals(bind.raid()) || !view.current(bind, announcedMs) || view.ms() >= deadlineMs)
            return 0;
        var cue = view.cue();
        return cue == Cue.RUN || cue == Cue.RESUME || cue.ordinal() >= Cue.ENTER.ordinal()
                && cue.ordinal() < Cue.RETURN.ordinal() ? deadlineMs - view.ms() : 0;
    }

    static final class Clock {
        private MaintenanceNotice current;
        private long observedMs = -1;

        void receive(MaintenanceNotice candidate, Bind bind, Update view) {
            if (current == null && candidate.remaining(bind, view) > 0) {
                current = candidate;
                observedMs = view.ms();
            }
        }

        long remaining(Bind bind, Update view) {
            if (current == null || view == null || view.ms() < observedMs) return 0;
            long left = current.remaining(bind, view);
            if (left > 0 || view.current(bind, current.deadlineMs) && current.token.equals(view.token()))
                observedMs = view.ms();
            return left;
        }

        void clear() {
            current = null;
            observedMs = -1;
        }
    }
}
