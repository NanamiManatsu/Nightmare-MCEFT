package io.github.nanamimanatsu.fieldprobe;

import com.google.gson.Gson;
import io.github.nanamimanatsu.mceft.domain.ItemTemplate;
import io.github.nanamimanatsu.mceft.storage.Admission.Reason;
import io.github.nanamimanatsu.mceft.storage.Insurance.Trader;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Display one delivered batch at a time. The client never receives the raid, escrow or claim command. */
final class ReturnWire {
    private static final Gson JSON = new Gson();
    private static final int MAX_CHARACTERS = 256 * 1024;
    private static final int LIMIT = 128;

    static boolean enabled(String phase) {
        return "mail".equals(phase) || "reclaim".equals(phase) || "postal".equals(phase);
    }

    static void register(RegisterPayloadHandlersEvent event, BiConsumer<ServerPlayer, Input> host,
                         Consumer<Page> receiver) {
        var wire = event.registrar("1");
        wire.playToServer(Input.TYPE, Input.CODEC, (msg, ctx) -> host.accept((ServerPlayer) ctx.player(), msg));
        wire.playToClient(Page.TYPE, Page.CODEC, (msg, ctx) -> receiver.accept(msg));
    }

    enum Op { BROWSE, PREVIEW, CANCEL, CONFIRM, CLOSE }

    record Input(UUID ticket, int serial, Op op, int index, UUID reference, List<UUID> items)
            implements CustomPacketPayload {
        static final Type<Input> TYPE = new Type<>(ResourceLocation.parse("mceft_fields:mail_input"));
        static final StreamCodec<FriendlyByteBuf, Input> CODEC = StreamCodec.of((b, m) -> {
            b.writeUUID(m.ticket);
            b.writeVarInt(m.serial);
            b.writeEnum(m.op);
            if (m.op == Op.BROWSE) b.writeVarInt(m.index);
            if (m.reference != null) b.writeUUID(m.reference);
            if (m.op == Op.PREVIEW) {
                b.writeVarInt(m.items.size());
                m.items.forEach(b::writeUUID);
            }
        }, b -> {
            var ticket = b.readUUID();
            int serial = b.readVarInt();
            var op = b.readEnum(Op.class);
            int index = op == Op.BROWSE ? b.readVarInt() : 0;
            UUID ref = op == Op.BROWSE || op == Op.CLOSE ? null : b.readUUID();
            var items = new ArrayList<UUID>();
            if (op == Op.PREVIEW) {
                int size = b.readVarInt();
                if (size < 1 || size > LIMIT) throw new IllegalArgumentException("Invalid mail selection size");
                for (int i = 0; i < size; i++) items.add(b.readUUID());
            }
            return new Input(ticket, serial, op, index, ref, items);
        });

        Input {
            Objects.requireNonNull(ticket);
            Objects.requireNonNull(op);
            items = List.copyOf(items);
            if (serial <= 0 || index < 0 || index != 0 && op != Op.BROWSE
                    || (reference == null) != (op == Op.BROWSE || op == Op.CLOSE)
                    || (op == Op.PREVIEW) != !items.isEmpty() || items.size() > LIMIT
                    || new HashSet<>(items).size() != items.size())
                throw new IllegalArgumentException("Invalid mail request");
        }
        @Override public Type<Input> type() { return TYPE; }
    }

    record Piece(UUID id, ItemTemplate template, int quantity, int charge, int remaining, int durability) {
        Piece {
            Objects.requireNonNull(id);
            Objects.requireNonNull(template);
            if (quantity < 1 || quantity > template.maxStack() || charge < -1 || charge > 100
                    || remaining < 0 || remaining > template.capacity()
                    || durability < 0 || durability > template.maxDurability())
                throw new IllegalArgumentException("Invalid return");
        }
    }

    record Letter(UUID batch, Trader trader, long sent, long expires, int claimed, int expired, List<Piece> items) {
        Letter {
            Objects.requireNonNull(batch);
            Objects.requireNonNull(trader);
            items = List.copyOf(items);
            if (sent < 1 || expires <= sent || expires - sent != trader.retentionSeconds
                    || claimed < 0 || expired < 0 || (long) claimed + expired + items.size() < 1
                    || expired > 0 && !items.isEmpty() || items.size() > LIMIT
                    || items.stream().map(Piece::id).distinct().count() != items.size())
                throw new IllegalArgumentException("Invalid return letter");
        }
    }

    record Offer(UUID token, int stored, int overflow) {
        Offer {
            Objects.requireNonNull(token);
            if (stored < 0 || overflow < 0 || (long) stored + overflow > LIMIT || stored + overflow == 0)
                throw new IllegalArgumentException("Invalid return offer");
        }
    }

    record Page(UUID ticket, int serial, long now, int index, int count, Letter letter, Offer offer,
                int stored, Reason error, boolean closed) implements CustomPacketPayload {
        static final Type<Page> TYPE = new Type<>(ResourceLocation.parse("mceft_fields:mail"));
        static final StreamCodec<FriendlyByteBuf, Page> CODEC = StreamCodec.of(
                (b, page) -> b.writeUtf(JSON.toJson(page), MAX_CHARACTERS),
                b -> Objects.requireNonNull(JSON.fromJson(b.readUtf(MAX_CHARACTERS), Page.class)));

        Page {
            Objects.requireNonNull(ticket);
            if (serial < 0 || now < 1 || count < 0 || index < 0 || index >= Math.max(count, 1)
                    || (count == 0) != (letter == null)
                    || stored < 0 || stored > LIMIT || stored > 0 && (closed || error != null || offer != null)
                    || closed && error != null
                    || letter != null && (letter.sent > now || letter.expires <= now && !letter.items.isEmpty()
                                           || letter.expires > now && letter.expired > 0)
                    || offer != null && (letter == null || error != null || closed
                                         || offer.stored + offer.overflow > letter.items.size()))
                throw new IllegalArgumentException("Invalid mail page");
        }

        boolean follows(Page old) {
            return old == null ? serial == 0 : !old.closed && ticket.equals(old.ticket)
                    && serial == old.serial + 1;
        }

        @Override public Type<Page> type() { return TYPE; }
    }
}
