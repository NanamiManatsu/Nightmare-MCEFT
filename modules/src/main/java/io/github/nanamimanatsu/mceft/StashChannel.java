package io.github.nanamimanatsu.mceft;

import com.google.gson.Gson;
import io.github.nanamimanatsu.mceft.storage.StashService.Reply;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.UUID;

/** Version 4. No profile ID, item definitions or trusted quantities in requests. */
public final class StashChannel {
    private static final Gson JSON = new Gson();
    public static final int COMMAND_LIMIT = 256;
    private static final int VIEW_LIMIT = 128 * 1024;

    public record Request(UUID request, UUID session, long version, String command) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Mceft.ID, "stash_request"));
        public static final StreamCodec<FriendlyByteBuf, Request> CODEC = StreamCodec.of((buf, value) -> {
            buf.writeUUID(value.request);
            buf.writeUUID(value.session);
            buf.writeLong(value.version);
            buf.writeUtf(value.command, COMMAND_LIMIT);
        }, buf -> new Request(buf.readUUID(), buf.readUUID(), buf.readLong(), buf.readUtf(COMMAND_LIMIT)));

        @Override public Type<Request> type() { return TYPE; }
    }

    public record Response(UUID request, Reply reply) implements CustomPacketPayload {
        public static final Type<Response> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Mceft.ID, "stash_view"));
        public static final StreamCodec<FriendlyByteBuf, Response> CODEC = StreamCodec.of((buf, value) -> {
            buf.writeUUID(value.request);
            buf.writeUtf(JSON.toJson(value.reply), VIEW_LIMIT);
        }, buf -> new Response(buf.readUUID(), JSON.fromJson(buf.readUtf(VIEW_LIMIT), Reply.class)));

        @Override public Type<Response> type() { return TYPE; }
    }

    private StashChannel() {}
}
