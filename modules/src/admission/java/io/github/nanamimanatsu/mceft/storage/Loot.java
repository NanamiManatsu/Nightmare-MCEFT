package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.domain.Placement;
import io.github.nanamimanatsu.mceft.domain.Parent.RootId;
import io.github.nanamimanatsu.mceft.storage.Admission.Entry;
import io.github.nanamimanatsu.mceft.storage.FieldRun.Key;
import io.github.nanamimanatsu.mceft.storage.FieldRun.Point;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.random.RandomGenerator;

/** The caller supplies preconditions, never a player, a destination coordinate or a proposed inventory. */
public final class Loot {
    private Loot() {}

    public enum Direction { DROP, TAKE }
    public record Move(UUID request, Key key, Direction direction, ItemId item, long itemVersion,
                       long carriedVersion, long groundVersion) {
        public Move {
            Objects.requireNonNull(request);
            Objects.requireNonNull(key);
            Objects.requireNonNull(direction);
            Objects.requireNonNull(item);
            if (itemVersion < 0 || carriedVersion < 1 || groundVersion < 0) {
                throw new IllegalArgumentException("Invalid move versions");
            }
        }
    }

    /** No root, actor, quantity or replacement stack can be supplied by the client. */
    public record Rearrange(long carriedVersion, ItemId item, ItemId destination, Placement.Grid target) {
        public Rearrange {
            Objects.requireNonNull(item);
            Objects.requireNonNull(destination);
            Objects.requireNonNull(target);
            if (carriedVersion < 1) throw new IllegalArgumentException("Invalid carry version");
        }
    }

    public record Result(UUID request, long itemVersion, long carriedVersion, long groundVersion) {}
    public record Exterior(Point at, Entry entry) {}
    public record Nearby(Key key, RootId ground, long version, List<Exterior> drops, List<Entry> revealed) {
        public Nearby {
            drops = List.copyOf(drops);
            revealed = List.copyOf(revealed);
        }
    }

    public record Target(Key key, RootId root, long rootVersion, ItemId container, long version) {
        public Target {
            Objects.requireNonNull(key);
            Objects.requireNonNull(root);
            Objects.requireNonNull(container);
            if (rootVersion < 0 || version < 0) throw new IllegalArgumentException("Invalid search versions");
        }
    }

    /** Never disclose an unrevealed child's identity or how many remain. */
    public record Search(UUID handle, Target target, long dueMs) {}

    // Only the host supplies effective levels. A normal equipment-root step benefits from both skills.
    public record Skills(int attention, int search, boolean luckyEligible, boolean parallel) {
        public static final Skills BASE = new Skills(0, 0, false, false);
        public Skills {
            if (attention < 0 || attention > 50 || search < 0 || search > 50) {
                throw new IllegalArgumentException("Invalid effective search skills");
            }
        }

        boolean lucky(RandomGenerator random) { return luckyEligible && random.nextDouble() < 0.5; }

        int itemMs(int seconds, boolean equipped) {
            if (seconds != 1 && seconds != 2) throw new IllegalArgumentException("Invalid search roll");
            int percent = 100 + 2 * attention + (equipped ? search : 0);
            return 100_000 * seconds / percent;
        }
    }

    static final double REACH = 1.30;
    static final int OPEN_MS = 2_000;

    /** The depot's only passable crossing at x=3 is its open doorway. No client visibility flags. */
    static boolean reachable(Point a, Point b, boolean doorOpen) {
        double dx = b.x() - a.x(), dy = b.y() - a.y(), dz = b.z() - a.z();
        if (dx * dx + dy * dy + dz * dz > REACH * REACH + 1e-12) return false;
        if ((a.x() < 3) == (b.x() < 3)) return true;
        double f = (3 - a.x()) / dx;
        double y = a.y() + f * dy, z = a.z() + f * dz;
        return doorOpen && y >= 64 && y < 66 && z >= 7 && z < 8;
    }
}
