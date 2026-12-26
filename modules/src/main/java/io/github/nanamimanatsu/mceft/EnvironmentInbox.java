package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.environment.RaidEnvironment;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds;
import java.util.Objects;
import java.util.UUID;

/** Client thread only. Local monotonic time bridges short gaps between server pulses. */
final class EnvironmentInbox {
    record Reading(UUID subscription, RaidEnvironment timeline, long elapsedMs) {
        RaidEnvironment.State weather() { return timeline.at(elapsedMs / 1000.0); }
        long remainingMs() { return EnvironmentRounds.DURATION_MS - elapsedMs; }
    }

    private static final long TIMEOUT_MS = 5000;
    private EnvironmentChannel.Request request;
    private UUID raid;
    private RaidEnvironment timeline;
    private long receivedMs, serverMs, floorMs;

    EnvironmentChannel.Request join(UUID session, long nowMs) {
        clear();
        request = new EnvironmentChannel.Request(Objects.requireNonNull(session), UUID.randomUUID(), true);
        receivedMs = nowMs;
        return request;
    }

    EnvironmentChannel.Request leave() {
        var old = request;
        clear();
        return old == null ? null : new EnvironmentChannel.Request(old.session(), old.subscription(), false);
    }

    void clear() {
        request = null;
        raid = null;
        timeline = null;
        floorMs = 0;
        serverMs = -1;
    }

    boolean current(UUID session) { return request != null && request.session().equals(session); }
    boolean active() { return request != null; }
    boolean ended() { return active() && serverMs == EnvironmentRounds.DURATION_MS; }
    boolean expired(long nowMs) { return active() && nowMs - receivedMs >= TIMEOUT_MS; }

    boolean accept(UUID session, EnvironmentChannel.Sync sync, long nowMs) {
        if (!current(session) || !session.equals(sync.session()) || !request.subscription().equals(sync.subscription())
                || expired(nowMs) || sync.elapsedMs() <= serverMs) return false;
        if (timeline == null) {
            if (sync.initial() == null) return false;
            raid = sync.raid();
            timeline = sync.initial().timeline();
        } else if (!raid.equals(sync.raid()) || sync.initial() != null) {
            return false;
        }
        receivedMs = nowMs;
        serverMs = sync.elapsedMs();
        return true;
    }

    Reading read(UUID session, long nowMs) {
        if (!current(session) || timeline == null || expired(nowMs)) return null;
        // Never rewind a time already shown. Stop projecting after a missed update.
        floorMs = Math.max(floorMs, serverMs + Math.clamp(nowMs - receivedMs, 0L, 1500L));
        return new Reading(request.subscription(), timeline, Math.min(EnvironmentRounds.DURATION_MS, floorMs));
    }
}
