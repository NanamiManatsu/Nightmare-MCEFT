package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.Round;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.Update;
import io.github.nanamimanatsu.mceft.environment.RaidEnvironment.Keyframe;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.UUID;

/** Optional channel. Only the server supplies the round, clock and weather. */
final class EnvironmentChannel {
    record Request(UUID session, UUID subscription, boolean join) implements CustomPacketPayload {
        static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Mceft.ID, "environment_request"));
        static final StreamCodec<FriendlyByteBuf, Request> CODEC = StreamCodec.of((buf, request) -> {
            buf.writeUUID(request.session);
            buf.writeUUID(request.subscription);
            buf.writeBoolean(request.join);
        }, buf -> new Request(buf.readUUID(), buf.readUUID(), buf.readBoolean()));

        @Override public Type<Request> type() { return TYPE; }
    }

    /** The first packet establishes the immutable timeline. Later pulses carry the elapsed clock only. */
    record Sync(UUID session, UUID subscription, UUID raid, long elapsedMs, Round initial) implements CustomPacketPayload {
        static final Type<Sync> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Mceft.ID, "environment_sync"));
        static final StreamCodec<FriendlyByteBuf, Sync> CODEC = StreamCodec.of(Sync::encode, Sync::decode);

        Sync {
            if (elapsedMs < 0 || elapsedMs > EnvironmentRounds.DURATION_MS
                    || initial != null && (!raid.equals(initial.id()) || elapsedMs == EnvironmentRounds.DURATION_MS)) {
                throw new IllegalArgumentException("Invalid environment sync");
            }
        }

        static Sync of(Update update, boolean initial) {
            var listener = update.listener();
            return new Sync(listener.session(), listener.subscription(), update.round().id(), update.elapsedMs(),
                    initial ? update.round() : null);
        }

        private static void encode(FriendlyByteBuf buf, Sync sync) {
            buf.writeUUID(sync.session);
            buf.writeUUID(sync.subscription);
            buf.writeUUID(sync.raid);
            buf.writeVarLong(sync.elapsedMs);
            buf.writeBoolean(sync.initial != null);
            if (sync.initial == null) return;
            buf.writeLong(sync.initial.unixSeconds());
            buf.writeVarInt(sync.initial.forecast().size());
            for (var key : sync.initial.forecast()) {
                buf.writeDouble(key.elapsedSeconds());
                buf.writeDouble(key.rain());
                buf.writeDouble(key.snow());
                buf.writeDouble(key.wind());
            }
        }

        private static Sync decode(FriendlyByteBuf buf) {
            var session = buf.readUUID();
            var subscription = buf.readUUID();
            var raid = buf.readUUID();
            long elapsed = buf.readVarLong();
            if (!buf.readBoolean()) return new Sync(session, subscription, raid, elapsed, null);
            long unix = buf.readLong();
            int size = buf.readVarInt();
            if (size < 1 || size > EnvironmentRounds.MAX_FRAMES) throw new IllegalArgumentException("Invalid forecast size");
            var frames = new ArrayList<Keyframe>(size);
            for (int i = 0; i < size; i++) {
                frames.add(new Keyframe(buf.readDouble(), buf.readDouble(), buf.readDouble(), buf.readDouble()));
            }
            return new Sync(session, subscription, raid, elapsed, new Round(raid, unix, frames));
        }

        @Override public Type<Sync> type() { return TYPE; }
    }

    private EnvironmentChannel() {}
}
