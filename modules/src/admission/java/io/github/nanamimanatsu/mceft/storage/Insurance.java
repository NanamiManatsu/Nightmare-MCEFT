package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.domain.ItemInstance;
import io.github.nanamimanatsu.mceft.storage.FieldRun.Stamp;

import java.util.*;

/** Server domain records. All timestamps are UTC epoch seconds, independent of scene milliseconds. */
public final class Insurance {
    private Insurance() {}

    public static final int POLL_SECONDS = 600;

    public enum Trader {
        PRAPOR(12, 20, 168, 21, 20, 19, 18),
        THERAPIST(6, 10, 240, 28, 27, 26, 23),
        JAEGER(1, 2, 24, 45, 43, 41, 39);

        public final int minimumSeconds, maximumSeconds, retentionSeconds;
        private final int[] rates;

        Trader(int min, int max, int retention, int... rates) {
            this.minimumSeconds = min * 3600;
            this.maximumSeconds = max * 3600;
            this.retentionSeconds = retention * 3600;
            this.rates = rates;
        }

        public long fee(long price, int tier) {
            if (price <= 0 || tier < 1 || tier > 4) throw new IllegalArgumentException("Invalid policy terms");
            return Math.ceilDiv(Math.multiplyExact(price, rates[tier - 1]), 100L);
        }
    }

    static List<ItemId> selection(List<ItemId> items) {
        var copy = List.copyOf(items);
        if (copy.isEmpty() || copy.size() > 128 || new HashSet<>(copy).size() != copy.size()) {
            throw new IllegalArgumentException("Invalid insurance selection");
        }
        return copy;
    }

    public record Line(ItemId id, long version, long base, long fee, Trader previous) {}
    public record Quote(UUID player, String map, boolean returnsEnabled, long equipmentVersion, Trader trader,
                        int tier, List<Line> lines, long total) {
        public Quote { lines = List.copyOf(lines); }
    }
    public record Purchase(UUID request, Quote quote) {}

    /** Confirmed by the host task service. Contents must describe the whole submitted tree. */
    public record Burial(UUID event, Stamp stamp, UUID actor, ItemId item, long version, List<ItemId> contents) {
        public Burial {
            Objects.requireNonNull(event);
            Objects.requireNonNull(stamp);
            Objects.requireNonNull(actor);
            Objects.requireNonNull(item);
            contents = List.copyOf(contents);
        }
    }

    public enum State { SEARCHING, READY, CLAIMED, EXPIRED }
    public record Piece(ItemId item, State state) {}
    public record Batch(UUID batch, UUID raid, Trader trader, long sealed, long due, Long delivered, Long expires,
                        List<Piece> pieces) {
        public Batch { pieces = List.copyOf(pieces); }
    }
    public record Claim(UUID request, UUID batch, List<ItemId> items) {
        public Claim {
            Objects.requireNonNull(request);
            Objects.requireNonNull(batch);
            items = selection(items);
        }
    }

    /** Delivered mail only. Never resolve a claimed piece against its next owner's inventory. */
    public record Letter(UUID batch, Trader trader, long delivered, long expires,
                         int claimed, int expired, List<ItemInstance> ready) {
        public Letter { ready = List.copyOf(ready); }
    }

    public record Mailbox(long now, List<Letter> letters) {
        public Mailbox { letters = List.copyOf(letters); }
    }

    /** A server-side offer, not a reservation. Commit rechecks the originals and the stash. */
    public record Estimate(Claim claim, long stashVersion, int stored, int overflow) {
        public Estimate {
            if (stashVersion < 0 || stored < 0 || overflow < 0
                    || (long) stored + overflow != claim.items().size())
                throw new IllegalArgumentException("Invalid return estimate");
        }
    }
}
