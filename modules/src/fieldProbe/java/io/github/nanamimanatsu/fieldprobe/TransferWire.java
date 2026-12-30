package io.github.nanamimanatsu.fieldprobe;

import com.google.gson.Gson;
import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.domain.Size;
import io.github.nanamimanatsu.mceft.storage.Admission.Reason;
import io.github.nanamimanatsu.mceft.storage.Scav;
import io.github.nanamimanatsu.mceft.storage.Scav.Action;
import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** The host binds each ticket to the signed-in player and pending handoff. No client-authored inventory. */
final class TransferWire {
    private static final Gson JSON = new Gson();
    private static final int MAX_ITEMS = 128;
    private static final int MAX_CHARS = 128 * 1024;

    static boolean enabled(String phase) {
        return "scav".equals(phase) || "sort".equals(phase) || "scrap".equals(phase) || ReturnWire.enabled(phase);
    }

    static void register(RegisterPayloadHandlersEvent event, BiConsumer<ServerPlayer, Request> host,
                         Consumer<Page> receiver) {
        var wire = event.registrar("1");
        wire.playToServer(Request.TYPE, Request.CODEC, (msg, ctx) -> host.accept((ServerPlayer) ctx.player(), msg));
        wire.playToClient(Page.TYPE, Page.CODEC, (msg, ctx) -> receiver.accept(msg));
    }

    enum Op { CHANGE, CANCEL, COLLECT, FINISH }

    record Request(UUID ticket, int serial, long revision, Op op, UUID request,
                   Action action, List<UUID> selection, UUID confirmation) implements CustomPacketPayload {
        static final Type<Request> TYPE = new Type<>(ResourceLocation.parse("mceft_fields:transfer_input"));
        static final StreamCodec<FriendlyByteBuf, Request> CODEC = StreamCodec.of((b, m) -> {
            b.writeUUID(m.ticket);
            b.writeVarInt(m.serial);
            b.writeVarLong(m.revision);
            b.writeEnum(m.op);
            if (m.op == Op.CHANGE) {
                b.writeUUID(m.request);
                b.writeEnum(m.action);
                b.writeVarInt(m.selection.size());
                m.selection.forEach(b::writeUUID);
            }
            b.writeBoolean(m.confirmation != null);
            if (m.confirmation != null) b.writeUUID(m.confirmation);
        }, b -> {
            var ticket = b.readUUID();
            int serial = b.readVarInt();
            long revision = b.readVarLong();
            var op = b.readEnum(Op.class);
            UUID request = null;
            Action action = null;
            var selection = new ArrayList<UUID>();
            if (op == Op.CHANGE) {
                request = b.readUUID();
                action = b.readEnum(Action.class);
                int size = b.readVarInt();
                if (size < 0 || size > MAX_ITEMS) throw new IllegalArgumentException("Invalid selection size");
                for (int i = 0; i < size; i++) selection.add(b.readUUID());
            }
            return new Request(ticket, serial, revision, op, request, action, selection, b.readBoolean() ? b.readUUID() : null);
        });

        Request {
            Objects.requireNonNull(ticket);
            Objects.requireNonNull(op);
            selection = List.copyOf(selection);
            if (serial <= 0 || revision < 0 || selection.size() > MAX_ITEMS || new HashSet<>(selection).size() != selection.size())
                throw new IllegalArgumentException("Invalid transfer input");
            if (op == Op.CHANGE) {
                if (request == null || action == null || action.whole() != selection.isEmpty()
                        || confirmation != null && !action.irreversible())
                    throw new IllegalArgumentException("Invalid transfer action");
            } else if (request != null || action != null || !selection.isEmpty() || (op == Op.CANCEL) != (confirmation != null)) {
                throw new IllegalArgumentException("Unexpected transfer data");
            }
        }

        Scav.Command command(UUID actor) {
            if (op != Op.CHANGE) throw new IllegalStateException("No change requested");
            return new Scav.Command(request, actor, revision, action, selection.stream().map(ItemId::new).toList());
        }

        Request repeat(int next, UUID token) {
            return new Request(ticket, next, revision, op, request, action, selection, token);
        }

        @Override public Type<Request> type() { return TYPE; }
    }

    record Page(UUID ticket, int serial, long revision, Size grid, List<Entry> remaining, List<Entry> tray,
                List<Entry> stash, Scav.Confirmation quote, Reason error, long payment, boolean paid,
                boolean closing) implements CustomPacketPayload {
        static final Type<Page> TYPE = new Type<>(ResourceLocation.parse("mceft_fields:transfer"));
        static final StreamCodec<FriendlyByteBuf, Page> CODEC = StreamCodec.of(
                (buf, page) -> buf.writeUtf(JSON.toJson(page), MAX_CHARS),
                buf -> Objects.requireNonNull(JSON.fromJson(buf.readUtf(MAX_CHARS), Page.class)));

        Page {
            Objects.requireNonNull(ticket);
            Objects.requireNonNull(grid);
            remaining = List.copyOf(remaining);
            tray = List.copyOf(tray);
            stash = List.copyOf(stash);
            var ids = new HashSet<UUID>();
            if (serial < 0 || revision < 0 || payment < 0 || paid && payment == 0 || grid.width() > 32 || grid.height() > 256
                    || (payment > 0 || closing) && (!remaining.isEmpty() || !tray.isEmpty())
                    || quote != null && (quote.token() == null || quote.instances() <= 0 || quote.proceeds() < 0 || error != null))
                throw new IllegalArgumentException("Invalid transfer state");
            for (var items : List.of(remaining, tray, stash)) {
                if (items.size() > MAX_ITEMS) throw new IllegalArgumentException("Transfer page too large");
                var members = new HashMap<UUID, Entry>();
                for (var item : items) {
                    if (item.id() == null || !ids.add(item.id()) || item.template() == null
                            || item.quantity() < 1 || item.quantity() > item.template().maxStack()
                            || item.charge() < -1 || item.charge() > 100
                            || item.remaining() < 0 || item.remaining() > item.template().capacity()
                            || item.durability() < 0 || item.durability() > item.template().maxDurability())
                        throw new IllegalArgumentException("Invalid transfer item");
                    members.put(item.id(), item);
                }
                for (var item : items) {
                    var parent = item.container();
                    int depth = 0;
                    while (parent != null) {
                        if (++depth >= items.size() || !members.containsKey(parent))
                            throw new IllegalArgumentException("Unreachable transfer item");
                        parent = members.get(parent).container();
                    }
                }
            }
            var occupied = new BitSet();
            for (var item : stash) {
                if (item.container()!=null) continue;
                var pos=item.grid();
                if (pos==null || !pos.name().equals("main") || item.slot()!=null)
                    throw new IllegalArgumentException("Missing stash position");
                var span=item.template().footprint(pos.rotation());
                if (pos.x()>grid.width()-span.width() || pos.y()>grid.height()-span.height())
                    throw new IllegalArgumentException("Item outside stash");
                for (int y=pos.y(); y<pos.y()+span.height(); y++) {
                    for (int x=pos.x(); x<pos.x()+span.width(); x++) {
                        int cell=y*grid.width()+x;
                        if (occupied.get(cell)) throw new IllegalArgumentException("Overlapping stash items");
                        occupied.set(cell);
                    }
                }
            }
        }

        boolean sorting() { return !tray.isEmpty(); }
        boolean done() { return remaining.isEmpty() && !sorting(); }
        boolean follows(Page old) {
            return old == null ? serial == 0 : ticket.equals(old.ticket) && serial == old.serial + 1
                    && revision >= old.revision && !old.closing;
        }
        @Override public Type<Page> type() { return TYPE; }
    }
}
