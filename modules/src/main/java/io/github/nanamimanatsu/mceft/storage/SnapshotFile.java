package io.github.nanamimanatsu.mceft.storage;

import com.google.gson.*;
import io.github.nanamimanatsu.mceft.domain.*;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;

/** Single-writer checkpoint. Only the atomically published file is authoritative. */
final class SnapshotFile {
    private static final Gson JSON = new GsonBuilder()
            .enableComplexMapKeySerialization()
            .registerTypeAdapter(Parent.class, new Variant<>(Parent.RootId.class, Parent.ItemId.class))
            .registerTypeAdapter(Placement.Position.class, new Variant<>(Placement.Grid.class, Placement.Slot.class))
            .registerTypeAdapter(InventoryRoot.Scope.class, new Variant<>(InventoryRoot.Stash.class,
                    InventoryRoot.Carried.class, InventoryRoot.Ground.class))
            .registerTypeAdapter(OptionalInt.class, (JsonSerializer<OptionalInt>)
                    (v, t, c) -> new JsonPrimitive(v.orElse(-1)))
            .registerTypeAdapter(OptionalInt.class, (JsonDeserializer<OptionalInt>)
                    (v, t, c) -> v.getAsInt() == -1 ? OptionalInt.empty() : OptionalInt.of(v.getAsInt()))
            .create();

    // Only decode listed record types. No class names are resolved from the input.
    private record Variant<T>(Class<?>... types) implements JsonSerializer<T>, JsonDeserializer<T> {
        public JsonElement serialize(T value, java.lang.reflect.Type type, JsonSerializationContext context) {
            var obj = context.serialize(value).getAsJsonObject();
            obj.addProperty("kind", value.getClass().getSimpleName());
            return obj;
        }

        @SuppressWarnings("unchecked")
        public T deserialize(JsonElement json, java.lang.reflect.Type type, JsonDeserializationContext context) {
            var name = json.getAsJsonObject().get("kind").getAsString();
            for (var allowed : types) {
                if (allowed.getSimpleName().equals(name)) return (T) context.deserialize(json, allowed);
            }
            throw new JsonParseException("Unknown variant " + name);
        }
    }

    private record Data(int format, Collection<PlayerProfile> profiles, Collection<Participation> sessions,
                        Collection<InventoryRoot> roots, Collection<ItemInstance> items,
                        Collection<Placement> placements, QuickSlots quickSlots) {}

    record Checkpoint(InventorySnapshot snapshot, List<RaidStore.Receipt> receipts, QuickSlots quickSlots) {}

    private final Path file;
    private final Runnable afterInventory;

    SnapshotFile(Path directory, Runnable afterInventory) {
        file = directory.resolve("inventory.v1");
        this.afterInventory = afterInventory;
    }

    private static String checksum(String body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(body.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    Checkpoint read() throws IOException {
        var lines = Files.readAllLines(file);
        if (lines.size() != 3 || !checksum(lines.get(0) + "\n" + lines.get(1)).equals(lines.get(2))) {
            throw new IOException("Incomplete or damaged inventory checkpoint");
        }
        try {
            var d = JSON.fromJson(lines.getFirst(), Data.class);
            if (d.format != 1) throw new IOException("Unsupported inventory format");
            return new Checkpoint(new InventorySnapshot(d.profiles, d.sessions, d.roots, d.items, d.placements),
                    List.of(JSON.fromJson(lines.get(1), RaidStore.Receipt[].class)),
                    d.quickSlots == null ? QuickSlots.EMPTY : d.quickSlots);
        } catch (RuntimeException malformed) {
            throw new IOException("Invalid inventory checkpoint", malformed);
        }
    }

    void write(InventorySnapshot s, List<RaidStore.Receipt> receipts) throws IOException {
        write(s, receipts, QuickSlots.EMPTY);
    }

    // Optional private preparation metadata. Publish references and the inventory in one checkpoint.
    void write(InventorySnapshot s, List<RaidStore.Receipt> receipts, QuickSlots quickSlots) throws IOException {
        var data = new Data(1, s.profiles(), s.sessions().values(), s.roots().values(),
                s.items().values(), s.placements().values(), quickSlots.items().isEmpty() ? null : quickSlots);
        var first = JSON.toJson(data) + "\n";
        Path temp = Files.createTempFile(file.getParent(), "inventory-", ".tmp");
        try {
            try (var channel = FileChannel.open(temp, StandardOpenOption.WRITE)) {
                writeFully(channel, first);
                afterInventory.run();
                var ledger = JSON.toJson(receipts);
                writeFully(channel, ledger + "\n" + checksum(first + ledger));
                channel.force(true);
            }
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void writeFully(FileChannel channel, String text) throws IOException {
        ByteBuffer bytes = StandardCharsets.UTF_8.encode(text);
        while (bytes.hasRemaining()) channel.write(bytes);
    }
}
