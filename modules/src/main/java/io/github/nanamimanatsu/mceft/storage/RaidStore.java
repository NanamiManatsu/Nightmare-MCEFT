package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.*;
import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.domain.Parent.RootId;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.util.*;

/** Local prototype. Authenticate the profile and authorize raid transitions before calling. */
public final class RaidStore implements AutoCloseable {
    public enum Action { ENTER, MOVE, EXTRACT }

    public record Request(UUID profile, UUID requestId, Action action, UUID session,
                          Placement target, Map<RootId, Long> expected) {
        public Request {
            Objects.requireNonNull(profile);
            Objects.requireNonNull(requestId);
            Objects.requireNonNull(action);
            Objects.requireNonNull(session);
            if ((action == Action.EXTRACT) != (target == null)) throw new IllegalArgumentException("Invalid target");
            expected = Map.copyOf(expected);
        }
    }

    public record Result(UUID originalRequest, List<ItemId> items) {
        public Result {
            Objects.requireNonNull(originalRequest);
            items = List.copyOf(items);
        }
    }

    record Receipt(Request request, Result result) {}
    private final FileChannel channel;
    private final FileLock lock;
    private final SnapshotFile file;
    private InventorySnapshot snapshot;
    private List<Receipt> receipts;
    private QuickSlots quickSlots;

    public static RaidStore create(Path directory, InventorySnapshot initial) throws IOException {
        Files.createDirectory(directory);
        return new RaidStore(directory, Objects.requireNonNull(initial), () -> {});
    }

    public static RaidStore open(Path directory) throws IOException {
        return new RaidStore(directory, null, () -> {});
    }

    RaidStore(Path directory, InventorySnapshot initial, Runnable afterInventory) throws IOException {
        file = new SnapshotFile(directory, afterInventory);
        channel = FileChannel.open(directory.resolve("writer.lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE);
        try {
            lock = channel.tryLock();
            if (lock == null) throw new IOException("Inventory already in use");
            if (initial != null) file.write(initial, List.of());
            var saved = file.read();
            snapshot = saved.snapshot();
            receipts = saved.receipts();
            quickSlots = saved.quickSlots();
        } catch (IOException | RuntimeException failure) {
            channel.close();
            throw failure;
        }
    }

    public synchronized InventorySnapshot snapshot() {
        if (!lock.isValid()) throw new IllegalStateException("Store closed");
        return snapshot;
    }

    synchronized QuickSlots quickSlots() { return quickSlots; }

    // Only the preparation service owns a standalone, single-profile store.
    synchronized void saveStash(InventorySnapshot previous, InventorySnapshot next, QuickSlots bindings) throws IOException {
        if (snapshot() != previous || !previous.sessions().isEmpty() || previous.profiles().size() != 1
                || previous.roots().size() != 1 || !next.profiles().equals(previous.profiles())
                || !next.sessions().isEmpty() || !next.roots().keySet().equals(previous.roots().keySet())) {
            throw new IllegalStateException("Not the current standalone stash");
        }
        file.write(next, receipts, bindings);
        snapshot = next;
        quickSlots = bindings;
    }

    public synchronized Optional<Result> settlement(UUID session) {
        snapshot();
        return receipts.stream().filter(r -> r.request.action == Action.EXTRACT && r.request.session.equals(session))
                .map(Receipt::result).findFirst();
    }

    public synchronized Result execute(Request request) throws IOException {
        var current = snapshot();
        var session = current.sessions().get(request.session);
        if (session == null || !session.profileId().equals(request.profile)) {
            throw new IllegalArgumentException("Invalid session owner");
        }
        for (var receipt : receipts) {
            var previous = receipt.request;
            if (previous.profile.equals(request.profile) && previous.requestId.equals(request.requestId)) {
                if (!previous.equals(request)) throw new IllegalArgumentException("Request ID reused");
                return receipt.result;
            }
        }
        if (request.action == Action.EXTRACT) {
            var prior = settlement(request.session);
            if (prior.isPresent()) return publish(current, request, prior.get());
        }
        var inventory = new Inventory(current);
        List<ItemId> items;
        if (request.action == Action.EXTRACT) {
            items = inventory.extract(request.profile, request.session, request.expected);
        } else {
            var target = request.target;
            var from = current.rootOf(target.item()).scope();
            var to = current.root(target.parent()).scope();
            var carried = new InventoryRoot.Carried(request.session);
            if (request.action == Action.ENTER) {
                if (!carried.equals(to)) throw new IllegalArgumentException("Wrong entry destination");
                inventory.transfer(request.profile, target, request.expected);
            } else {
                if (!carried.equals(from) && !carried.equals(to)) throw new IllegalArgumentException("Wrong session");
                inventory.move(request.profile, target, request.expected);
            }
            items = List.of(target.item());
        }
        return publish(inventory.snapshot(), request, new Result(request.requestId, items));
    }

    private Result publish(InventorySnapshot next, Request request, Result result) throws IOException {
        var updated = new ArrayList<>(receipts);
        updated.add(new Receipt(request, result));
        file.write(next, updated);
        quickSlots = QuickSlots.EMPTY;
        snapshot = next;
        receipts = updated;
        return result;
    }

    @Override public synchronized void close() throws IOException {
        channel.close();
    }
}
