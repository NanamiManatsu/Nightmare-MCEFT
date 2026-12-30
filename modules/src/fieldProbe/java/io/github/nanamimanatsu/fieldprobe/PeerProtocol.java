package io.github.nanamimanatsu.fieldprobe;


import io.github.nanamimanatsu.mceft.FieldFootsteps.Contact;
import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.domain.Placement;
import io.github.nanamimanatsu.mceft.storage.Loot.Rearrange;
import io.github.nanamimanatsu.mceft.motion.MotionInput;
import io.github.nanamimanatsu.mceft.motion.Traversal;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Development clients have the test script locally. The host only announces the current checkpoint. */
final class PeerProtocol {
    enum Cue { LOBBY, ENTER, CLOSED, APPROACH, REVEAL, TAKE, CROSS, OBSERVE, RETURN, HOME, DONE, HOST, RUN, BACK, RESUME, SWAP }
    enum Op { SAMPLE, READY, OPEN, DROP, SEARCH, TAKE, SEEN, BAG, LEAVE }

    static void register(RegisterPayloadHandlersEvent event, BiConsumer<ServerPlayer, Intent> server,
                         Consumer<Bind> bind, Consumer<Update> client, Consumer<Sound> steps, Consumer<CarriedGear> gear) {
        var wire = event.registrar("7");
        event.registrar("9").playToServer(Intent.TYPE, Intent.CODEC, (msg, context) -> server.accept((ServerPlayer) context.player(), msg));
        wire.playToClient(Bind.TYPE, Bind.CODEC, (msg, context) -> bind.accept(msg));
        // The two movement flag bytes now also carry the owner's confirmed jump stage.
        event.registrar("10").playToClient(Update.TYPE, Update.CODEC, (msg, context) -> client.accept(msg));
        // Only the contact payload carries the additional primary, secondary and equipment levels.
        event.registrar("13").playToClient(Sound.TYPE, Sound.CODEC, (msg, context) -> steps.accept(msg));
        event.registrar("1").playToServer(GridMove.TYPE, GridMove.CODEC,
                (msg, context) -> FieldPilot.rearrange((ServerPlayer) context.player(), msg));
        wire.playToClient(CarriedGear.TYPE, CarriedGear.CODEC, (msg, context) -> gear.accept(msg));
    }

    private static <T extends CustomPacketPayload> CustomPacketPayload.Type<T> key(String id) {
        return new CustomPacketPayload.Type<>(ResourceLocation.fromNamespaceAndPath("mceft_fields", id));
    }

    record Bind(UUID connection, UUID token, UUID actor, UUID raid, String dimension) implements CustomPacketPayload {
        static final Type<Bind> TYPE = key("bind");
        static final StreamCodec<FriendlyByteBuf, Bind> CODEC = StreamCodec.of((b, m) -> {
            b.writeUUID(m.connection);
            b.writeUUID(m.token);
            b.writeUUID(m.actor);
            b.writeUUID(m.raid);
            b.writeUtf(m.dimension, 64);
        }, b -> new Bind(b.readUUID(), b.readUUID(), b.readUUID(), b.readUUID(), b.readUtf(64)));

        @Override public Type<Bind> type() { return TYPE; }
    }

    /** Only the current subscription and one typed cell address. Never accept a lobby command. */
    record GridMove(UUID token, Rearrange change) implements CustomPacketPayload {
        static final Type<GridMove> TYPE = key("grid_move");
        static final StreamCodec<FriendlyByteBuf, GridMove> CODEC = StreamCodec.of((b, m) -> {
            var step = m.change;
            var cell = step.target();
            b.writeUUID(m.token);
            b.writeVarLong(step.carriedVersion());
            b.writeUUID(step.item().value());
            b.writeUUID(step.destination().value());
            b.writeUtf(cell.name(), 64);
            b.writeVarInt(cell.x());
            b.writeVarInt(cell.y());
            b.writeEnum(cell.rotation());
        }, b -> new GridMove(b.readUUID(), new Rearrange(b.readVarLong(), new ItemId(b.readUUID()),
                new ItemId(b.readUUID()), new Placement.Grid(b.readUtf(64), b.readVarInt(), b.readVarInt(),
                b.readEnum(Placement.Rotation.class)))));

        @Override public Type<GridMove> type() { return TYPE; }
    }

    record Sound(Contact contact) implements CustomPacketPayload {
        static final Type<Sound> TYPE = key("contact");
        static final StreamCodec<FriendlyByteBuf, Sound> CODEC = Contact.CODEC.map(Sound::new, Sound::contact);
        @Override public Type<Sound> type() { return TYPE; }
    }

    /** The two-seat trial has at most one other tracked body. Zero means no observer access. */
    record Posture(int entity, float height, boolean ground) {
        static final Posture NONE = new Posture(0, 1, true);

        Posture {
            if (entity < 0 || !Float.isFinite(height) || height < 0 || height > 1
                    || entity == 0 && (height != 1 || !ground)) throw new IllegalArgumentException("Invalid posture");
        }

        void write(FriendlyByteBuf b) {
            b.writeVarInt(entity);
            if (entity != 0) {
                b.writeFloat(height);
                b.writeBoolean(ground);
            }
        }

        static Posture read(FriendlyByteBuf b) {
            int id = b.readVarInt();
            return id == 0 ? NONE : new Posture(id, b.readFloat(), b.readBoolean());
        }
    }

    enum JumpStage { NONE, WINDUP, AIR, LAND, FALL }

    /** Relative pace and stamina capacity are computed with the pilot's actual skill and load. */
    record Gauges(float capacity, float hands, float handsCapacity, float pace, boolean prone, boolean sprint,
                  JumpStage jump) {
        private static final JumpStage[] STAGES = JumpStage.values();
        static final Gauges NONE = new Gauges(0, 0, 0, 0, false, false);

        Gauges(float capacity, float hands, float handsCapacity, float pace, boolean prone, boolean sprint) {
            this(capacity, hands, handsCapacity, pace, prone, sprint, JumpStage.NONE);
        }

        Gauges {
            if (!Float.isFinite(capacity) || capacity < 0 || !Float.isFinite(pace) || pace < 0 || pace > 1
                    || !Float.isFinite(hands) || !Float.isFinite(handsCapacity) || hands < 0 || hands > handsCapacity
                    || (capacity == 0) != (handsCapacity == 0) || prone && sprint
                    || jump == null || prone && jump != JumpStage.NONE
                    || capacity == 0 && (pace != 0 || prone || sprint || jump != JumpStage.NONE))
                throw new IllegalArgumentException("Invalid movement gauges");
        }

        static Gauges from(io.github.nanamimanatsu.mceft.motion.MotionDriver.Frame frame) {
            var body = frame.body();
            var arms = frame.traversal();
            var jump = switch (arms.phase()) {
                case WINDUP -> JumpStage.WINDUP;
                case JUMP -> JumpStage.AIR;
                case FREE -> {
                    if (body.prone()) yield JumpStage.NONE;
                    if (!frame.ground()) yield JumpStage.FALL;
                    yield arms.slowTicks() == Traversal.LANDING_TICKS ? JumpStage.LAND : JumpStage.NONE;
                }
                default -> JumpStage.NONE;
            };
            return new Gauges((float) body.capacity(), (float) arms.hands(), (float) arms.handsCapacity(),
                    (float) Math.clamp(body.walkSpeed() / frame.carry().walkBase(), 0, 1), body.prone(), body.sprint(), jump);
        }

        void write(FriendlyByteBuf b) {
            b.writeFloat(capacity);
            b.writeFloat(hands);
            b.writeFloat(handsCapacity);
            b.writeFloat(pace);
            b.writeByte((prone ? 1 : 0) | (sprint ? 2 : 0));
            b.writeEnum(jump);
        }

        static Gauges read(FriendlyByteBuf b) {
            float capacity = b.readFloat(), hands = b.readFloat(), handsCapacity = b.readFloat(), pace = b.readFloat();
            int flags = b.readUnsignedByte(), stage = b.readVarInt();
            if (flags > 2 || stage < 0 || stage >= STAGES.length)
                throw new IllegalArgumentException("Invalid movement flags");
            return new Gauges(capacity, hands, handsCapacity, pace, flags == 1, flags == 2, STAGES[stage]);
        }
    }

    /** Per-player view. No peer coordinates, private inventories or unsearched child properties. */
    record Update(UUID token, Cue cue, long ms, double x, double y, double z, float yaw, float pitch,
                  float height, float lean, float stamina, int grams, int charge, long version,
                  boolean door, boolean start, int exitMs, Posture observed,
                  CarriedNavigation navigation, Gauges gauges) implements CustomPacketPayload {
        Update {
            if (!Float.isFinite(stamina) || stamina < 0 || stamina > gauges.capacity())
                throw new IllegalArgumentException("Body stamina outside current capacity");
            if (observed.entity() != 0 && !(cue.ordinal() >= Cue.ENTER.ordinal() && cue.ordinal() < Cue.RETURN.ordinal()))
                throw new IllegalArgumentException("Posture outside a two-seat field");
        }

        boolean current(Bind binding, long last) {
            return binding != null && binding.token().equals(token) && ms >= last;
        }

        boolean visibleTo(Bind binding, String dimension, int self) {
            return observed.entity() != 0 && observed.entity() != self && binding != null
                    && binding.token().equals(token) && binding.dimension().equals(dimension);
        }

        static final Type<Update> TYPE = key("view");
        static final StreamCodec<FriendlyByteBuf, Update> CODEC = StreamCodec.of((b, m) -> {
            b.writeUUID(m.token);
            b.writeEnum(m.cue);
            b.writeVarLong(m.ms);
            b.writeDouble(m.x); b.writeDouble(m.y); b.writeDouble(m.z);
            b.writeFloat(m.yaw); b.writeFloat(m.pitch);
            b.writeFloat(m.height); b.writeFloat(m.lean); b.writeFloat(m.stamina);
            b.writeVarInt(m.grams); b.writeByte(m.charge); b.writeVarLong(m.version);
            b.writeBoolean(m.door); b.writeBoolean(m.start); b.writeVarInt(m.exitMs);
            m.observed.write(b);
            b.writeEnum(m.navigation.chart()); b.writeByte(m.navigation.compassSlot());
            m.gauges.write(b);
        }, b -> new Update(b.readUUID(), b.readEnum(Cue.class), b.readVarLong(), b.readDouble(), b.readDouble(),
                b.readDouble(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(), b.readFloat(),
                b.readVarInt(), b.readByte(), b.readVarLong(), b.readBoolean(), b.readBoolean(), b.readVarInt(),
                Posture.read(b), new CarriedNavigation(b.readEnum(CarriedNavigation.Chart.class), b.readByte()), Gauges.read(b)));

        static Update lobby(UUID token, Cue cue) {
            return new Update(token, cue, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, -1, 0, false, false, 0, Posture.NONE, CarriedNavigation.EMPTY, Gauges.NONE);
        }

        @Override public Type<Update> type() { return TYPE; }
    }

    /** The transport never accepts a location, item, time of day or chosen character from the client. */
    record Intent(UUID token, Cue cue, long serial, MotionInput input, float yaw, float pitch,
                  Op op, long version) implements CustomPacketPayload {
        static final int MAX_EDGES = 8;
        static final Type<Intent> TYPE = key("intent");
        static final StreamCodec<FriendlyByteBuf, Intent> CODEC = StreamCodec.of((b, m) -> {
            b.writeUUID(m.token);
            b.writeEnum(m.cue);
            b.writeVarLong(m.serial);
            b.writeByte(m.input.forward()); b.writeByte(m.input.right()); b.writeByte(m.input.fineLean());
            b.writeBoolean(m.input.blocked());
            b.writeVarInt(m.input.actions().size());
            for (var action : m.input.actions()) b.writeEnum(action);
            b.writeVarInt(m.input.space().size());
            for (var edge : m.input.space()) {
                b.writeVarLong(edge.id());
                b.writeEnum(edge.phase());
                if (edge.phase() == MotionInput.Phase.UP) b.writeVarInt((int) edge.millis());
            }
            b.writeFloat(m.yaw); b.writeFloat(m.pitch);
            b.writeEnum(m.op); b.writeVarLong(m.version);
        }, b -> {
            var token = b.readUUID();
            var cue = b.readEnum(Cue.class);
            long n = b.readVarLong();
            int forward = b.readByte(), right = b.readByte(), fine = b.readByte();
            boolean stopped = b.readBoolean();
            int count = b.readVarInt();
            if (count < 0 || count > MAX_EDGES) throw new IllegalArgumentException("Too many edges");
            var edges = new MotionInput.Action[count];
            for (int i = 0; i < count; i++) edges[i] = b.readEnum(MotionInput.Action.class);
            int size = b.readVarInt();
            if (size < 0 || size > MAX_EDGES - count) throw new IllegalArgumentException("Too many Space edges");
            var space = new MotionInput.Space[size];
            for (int i = 0; i < size; i++) {
                long id = b.readVarLong();
                var phase = b.readEnum(MotionInput.Phase.class);
                int held = phase == MotionInput.Phase.UP ? b.readVarInt() : 0;
                if (held > PeerPresses.LONG) throw new IllegalArgumentException("Invalid Space duration");
                space[i] = new MotionInput.Space(id, phase, held);
            }
            var input = new MotionInput(forward, right, fine, stopped, List.of(edges), List.of(space));
            return new Intent(token, cue, n, input, b.readFloat(), b.readFloat(), b.readEnum(Op.class), b.readVarLong());
        });

        Intent {
            if (serial < 1 || version < 0 || !Float.isFinite(yaw) || !Float.isFinite(pitch)
                    || Math.abs(yaw) > 360 || Math.abs(pitch) > 90
                    || input.actions().size() > MAX_EDGES - input.space().size()
                    || input.actions().contains(MotionInput.Action.JUMP))
                throw new IllegalArgumentException("Invalid route input");
            input = PeerPresses.onWire(input);
        }

        @Override public Type<Intent> type() { return TYPE; }
    }
}
