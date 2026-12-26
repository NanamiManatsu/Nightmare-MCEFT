package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.environment.MapLayout;
import net.minecraft.core.BlockPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

/** Server-to-editor only. Nothing received here can change the active route or its clock. */
final class EditorChannel {
    record Preview(String name, MapLayout layout, BlockPos a, BlockPos b, boolean dirty) implements CustomPacketPayload {
        static final Type<Preview> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Mceft.ID, "map_preview"));
        static final StreamCodec<FriendlyByteBuf, Preview> CODEC = StreamCodec.of(Preview::encode, Preview::decode);
        static final Preview HIDDEN = new Preview("", null, null, null, false);

        Preview {
            if (layout != null) MapLayout.checkedName(name);
            else if (!name.isEmpty() || a != null || b != null || dirty) throw new IllegalArgumentException("Invalid preview");
        }

        private static void encode(FriendlyByteBuf buf, Preview packet) {
            buf.writeBoolean(packet.layout != null);
            if (packet.layout == null) return;
            buf.writeUtf(packet.name, 32);
            buf.writeUtf(packet.layout.json(), MapLayout.MAX_JSON_BYTES);
            buf.writeNullable(packet.a, (out, pos) -> out.writeBlockPos(pos));
            buf.writeNullable(packet.b, (out, pos) -> out.writeBlockPos(pos));
            buf.writeBoolean(packet.dirty);
        }

        private static Preview decode(FriendlyByteBuf buf) {
            if (!buf.readBoolean()) return HIDDEN;
            return new Preview(buf.readUtf(32), MapLayout.parse(buf.readUtf(MapLayout.MAX_JSON_BYTES)),
                    buf.readNullable(in -> in.readBlockPos()), buf.readNullable(in -> in.readBlockPos()),
                    buf.readBoolean());
        }

        @Override public Type<Preview> type() { return TYPE; }
    }

    static void send(ServerPlayer player, String name, MapLayout map, BlockPos a, BlockPos b, boolean dirty) {
        if (player.connection.hasChannel(Preview.TYPE)) {
            PacketDistributor.sendToPlayer(player, new Preview(name, map, a, b, dirty));
        }
    }

    static void hide(ServerPlayer player) {
        if (player.connection.hasChannel(Preview.TYPE)) PacketDistributor.sendToPlayer(player, Preview.HIDDEN);
    }

    private EditorChannel() {}
}
