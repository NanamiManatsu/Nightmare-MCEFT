package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

/** Optional map interaction. Inventory contents and item operations never travel on these channels. */
final class BagChannel {
    record State(UUID session, UUID subscription, UUID raid, long sequence, boolean open) implements CustomPacketPayload {
        static final Type<State> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Mceft.ID, "bag_state"));
        static final StreamCodec<FriendlyByteBuf, State> CODEC = StreamCodec.of((buf, packet) -> {
            buf.writeUUID(packet.session);
            buf.writeUUID(packet.subscription);
            buf.writeUUID(packet.raid);
            buf.writeVarLong(packet.sequence);
            buf.writeBoolean(packet.open);
        }, buf -> new State(buf.readUUID(), buf.readUUID(), buf.readUUID(), buf.readVarLong(), buf.readBoolean()));

        State {
            if (sequence < 1) throw new IllegalArgumentException("Invalid bag state sequence");
        }

        @Override public Type<State> type() { return TYPE; }
    }

    /** One opening heard by this recipient. Its sequence is independent of the sender's requests and steps. */
    record Sound(UUID session, UUID subscription, UUID raid, long elapsedMs, long sequence, float gain, boolean own)
            implements CustomPacketPayload {
        static final Type<Sound> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Mceft.ID, "bag_sound"));
        static final StreamCodec<FriendlyByteBuf, Sound> CODEC = StreamCodec.of((buf, packet) -> {
            buf.writeUUID(packet.session);
            buf.writeUUID(packet.subscription);
            buf.writeUUID(packet.raid);
            buf.writeVarLong(packet.elapsedMs);
            buf.writeVarLong(packet.sequence);
            buf.writeFloat(packet.gain);
            buf.writeBoolean(packet.own);
        }, buf -> new Sound(buf.readUUID(), buf.readUUID(), buf.readUUID(), buf.readVarLong(), buf.readVarLong(),
                buf.readFloat(), buf.readBoolean()));

        Sound {
            if (elapsedMs < 0 || elapsedMs > EnvironmentRounds.DURATION_MS || sequence < 1
                    || !(gain > 0 && gain <= 1) || own && gain != 1) throw new IllegalArgumentException("Invalid bag sound");
        }

        @Override public Type<Sound> type() { return TYPE; }
    }

    private BagChannel() {}
}
