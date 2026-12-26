package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Box;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.Listener;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Gate;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Phase;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Progress;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Optional map trial. A client cannot specify a location, spawn, clock or outcome. */
final class MapChannel {
    record Start(UUID session, UUID subscription) implements CustomPacketPayload {
        static final Type<Start> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Mceft.ID, "map_start"));
        static final StreamCodec<FriendlyByteBuf, Start> CODEC = StreamCodec.of((buf, packet) -> {
            buf.writeUUID(packet.session);
            buf.writeUUID(packet.subscription);
        }, buf -> new Start(buf.readUUID(), buf.readUUID()));

        @Override public Type<Start> type() { return TYPE; }
    }

    /** Extra channels keep the original demo request and state wire format intact. */
    record Join(UUID session, UUID subscription, String name) implements CustomPacketPayload {
        static final Type<Join> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Mceft.ID, "map_join"));
        static final StreamCodec<FriendlyByteBuf, Join> CODEC = StreamCodec.of((buf, packet) -> {
            buf.writeUUID(packet.session);
            buf.writeUUID(packet.subscription);
            buf.writeUtf(packet.name, 32);
        }, buf -> new Join(buf.readUUID(), buf.readUUID(), buf.readUtf(32)));

        Join { MapLayout.checkedName(name); }

        @Override public Type<Join> type() { return TYPE; }
    }

    /** Sent once, between the initial clock sync and the first progress update. */
    record Layout(UUID session, UUID subscription, UUID raid, String name, MapLayout layout) implements CustomPacketPayload {
        static final Type<Layout> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Mceft.ID, "map_layout"));
        static final StreamCodec<FriendlyByteBuf, Layout> CODEC = StreamCodec.of((buf, packet) -> {
            buf.writeUUID(packet.session);
            buf.writeUUID(packet.subscription);
            buf.writeUUID(packet.raid);
            buf.writeUtf(packet.name, 32);
            buf.writeUtf(packet.layout.json(), MapLayout.MAX_JSON_BYTES);
        }, buf -> new Layout(buf.readUUID(), buf.readUUID(), buf.readUUID(), buf.readUtf(32),
                MapLayout.parse(buf.readUtf(MapLayout.MAX_JSON_BYTES))));

        Layout {
            MapLayout.checkedName(name);
            layout.validate();
            // Marker positions and profile IDs are private to the server and the map editor.
            layout = layout.forPlayers();
        }

        @Override public Type<Layout> type() { return TYPE; }
    }

    /** A complete, ordered-by-revision sample. New subscribers never replay old door events. */
    record Portals(UUID session, UUID subscription, UUID raid, int revision, Map<String, Integer> openness)
            implements CustomPacketPayload {
        static final Type<Portals> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Mceft.ID, "map_portals"));
        static final StreamCodec<FriendlyByteBuf, Portals> CODEC = StreamCodec.of(Portals::encode, Portals::decode);

        Portals {
            if (revision < 1 || openness.isEmpty() || openness.size() > MapLayout.MAX_ZONES) {
                throw new IllegalArgumentException("Invalid portal snapshot");
            }
            openness = Map.copyOf(openness);
            openness.forEach((id, percent) -> {
                if (id.isEmpty() || id.length() > 32 || percent < 0 || percent > 100) {
                    throw new IllegalArgumentException("Invalid portal entry");
                }
            });
        }

        private static void encode(FriendlyByteBuf buf, Portals packet) {
            buf.writeUUID(packet.session);
            buf.writeUUID(packet.subscription);
            buf.writeUUID(packet.raid);
            buf.writeVarInt(packet.revision);
            buf.writeVarInt(packet.openness.size());
            packet.openness.forEach((id, percent) -> {
                buf.writeUtf(id, 32);
                buf.writeByte(percent);
            });
        }

        private static Portals decode(FriendlyByteBuf buf) {
            var session = buf.readUUID();
            var subscription = buf.readUUID();
            var raid = buf.readUUID();
            int revision = buf.readVarInt(), count = buf.readVarInt();
            if (count < 1 || count > MapLayout.MAX_ZONES) throw new IllegalArgumentException("Invalid portal count");
            var entries = new HashMap<String, Integer>();
            for (int i = 0; i < count; i++) {
                if (entries.put(buf.readUtf(32), (int) buf.readUnsignedByte()) != null) {
                    throw new IllegalArgumentException("Repeated portal");
                }
            }
            return new Portals(session, subscription, raid, revision, entries);
        }

        @Override public Type<Portals> type() { return TYPE; }
    }

    record Point(int x, int y, int z) {
        String coordinates() { return x + ", " + y + ", " + z; }
        double distance(double px, double py, double pz) {
            return Math.hypot(Math.hypot(x + .5 - px, z + .5 - pz), y - py);
        }
    }

    record Anchor(ResourceLocation dimension, int x, int y, int z) {
        Point center(Box box) {
            return new Point(x + Math.floorDiv(box.x0() + box.x1() - 1, 2),
                    y + Math.floorDiv(box.y0() + box.y1() - 1, 2), z + Math.floorDiv(box.z0() + box.z1() - 1, 2));
        }

        static Anchor absolute(MapLayout layout) {
            return new Anchor(ResourceLocation.parse(layout.dimension()), 0, 0, 0);
        }
    }

    /** A missing anchor and progress denote an unavailable route, e.g. on changing dimension. */
    record State(UUID session, UUID subscription, UUID raid, long elapsedMs,
                 Anchor anchor, Progress progress) implements CustomPacketPayload {
        static final Type<State> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Mceft.ID, "map_state"));
        static final StreamCodec<FriendlyByteBuf, State> CODEC = StreamCodec.of(State::encode, State::decode);

        State {
            if (elapsedMs < 0 || elapsedMs > EnvironmentRounds.DURATION_MS || (anchor == null) != (progress == null)) {
                throw new IllegalArgumentException("Invalid route state");
            }
            if (progress != null) {
                boolean counting = progress.phase() == Phase.COUNTDOWN;
                if (progress.remainingMs() < 0 || progress.remainingMs() > 300_000
                        || counting != (progress.remainingMs() > 0)
                        || (progress.phase() != Phase.EXPIRED && (progress.phase() == Phase.SEEK_SPAWN)
                            != (progress.spawn() == null))) {
                    throw new IllegalArgumentException("Invalid extraction progress");
                }
            }
        }

        static State of(Listener listener, UUID raid, long elapsed, Anchor anchor, Progress progress) {
            return new State(listener.session(), listener.subscription(), raid, elapsed, anchor, progress);
        }

        boolean ended() {
            return progress == null || progress.phase() == Phase.EXTRACTED || progress.phase() == Phase.EXPIRED;
        }

        private static void encode(FriendlyByteBuf buf, State packet) {
            buf.writeUUID(packet.session);
            buf.writeUUID(packet.subscription);
            buf.writeUUID(packet.raid);
            buf.writeVarLong(packet.elapsedMs);
            buf.writeBoolean(packet.anchor != null);
            if (packet.anchor == null) return;
            buf.writeResourceLocation(packet.anchor.dimension);
            buf.writeInt(packet.anchor.x);
            buf.writeInt(packet.anchor.y);
            buf.writeInt(packet.anchor.z);
            buf.writeEnum(packet.progress.phase());
            buf.writeNullable(packet.progress.spawn(), FriendlyByteBuf::writeEnum);
            buf.writeVarLong(packet.progress.remainingMs());
        }

        private static State decode(FriendlyByteBuf buf) {
            var session = buf.readUUID();
            var subscription = buf.readUUID();
            var raid = buf.readUUID();
            long elapsed = buf.readVarLong();
            if (!buf.readBoolean()) return new State(session, subscription, raid, elapsed, null, null);
            var anchor = new Anchor(buf.readResourceLocation(), buf.readInt(), buf.readInt(), buf.readInt());
            var progress = new Progress(buf.readEnum(Phase.class), buf.readNullable(b -> b.readEnum(Gate.class)), buf.readVarLong());
            return new State(session, subscription, raid, elapsed, anchor, progress);
        }

        @Override public Type<State> type() { return TYPE; }
    }

    private MapChannel() {}
}
