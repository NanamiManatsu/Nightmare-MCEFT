package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.ItemInstance;
import io.github.nanamimanatsu.mceft.domain.Layout;
import io.github.nanamimanatsu.mceft.domain.Parent.RootId;
import io.github.nanamimanatsu.mceft.domain.Placement;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Server-side inputs and per-recipient results of the two-PMC admission trial. */
public final class Admission {
    private Admission() {}

    public enum Shift { FIRST, SECOND }

    public record Member(UUID player, long equipmentVersion) {
        public Member {
            Objects.requireNonNull(player);
            if (equipmentVersion < 0) throw new IllegalArgumentException("Negative equipment version");
        }
    }

    /** The host fixes the roster, map, time and versions before collecting either confirmation. */
    public record Plan(UUID request, String map, Shift shift, Member leader, Member partner) {
        public Plan {
            Objects.requireNonNull(request);
            Objects.requireNonNull(shift);
            if (map.isBlank() || map.length() > 128 || leader.player().equals(partner.player())) {
                throw new IllegalArgumentException("Expected a map and two different players");
            }
        }

        List<Member> members() { return List.of(leader, partner); }

        boolean includes(UUID player) {
            return leader.player().equals(player) || partner.player().equals(player);
        }

        void requireMember(UUID player) {
            if (!includes(player)) throw reject(Reason.FORBIDDEN);
        }
    }

    public enum Reason {
        STALE_CONNECTION, FORBIDDEN, UNKNOWN_PLAYER, VERSION_CHANGED, ALREADY_ACTIVE,
        ALREADY_QUEUED, NOT_READY, REQUEST_CONFLICT, CANCELLED, QUEUE_FULL, CLOSED,
        STALE_FIELD, FIELD_BUSY, FIELD_UNVERIFIED, WRONG_TEMPLATE, SLOT_OCCUPIED, SEARCH_BUSY,
        COOLDOWN, TRANSFER_REQUIRED, SORT_REQUIRED, CONFIRM_REQUIRED, NO_ROOM, EXPIRED, INSUFFICIENT_FUNDS, MAINTENANCE
    }

    public static final class Rejected extends RuntimeException {
        private final Reason reason;

        private Rejected(Reason reason) {
            super(reason.name());
            this.reason = reason;
        }

        public Reason reason() { return reason; }
    }

    static Rejected reject(Reason reason) { return new Rejected(reason); }

    /** The durable result never contains an inventory snapshot or another player's identifiers. */
    public record Receipt(UUID request, UUID raid, UUID participation, RootId carried, RootId ground) {}

    public record Entry(ItemInstance item, Placement placement, boolean foundInRaid) {
        public Entry {
            if (!item.id().equals(placement.item())) throw new IllegalArgumentException("Mismatched item");
        }
    }

    public record Stock(RootId id, long version, Layout layout, List<Entry> entries) {
        public Stock {
            entries = List.copyOf(entries);
        }
    }

    public sealed interface View permits Preparation, InRaid {}
    public record Preparation(Stock stash, Stock equipment) implements View {}
    public record InRaid(Receipt receipt, Stock carried) implements View {}
}
