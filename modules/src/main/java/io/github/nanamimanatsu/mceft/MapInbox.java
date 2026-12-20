package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.room.OutdoorPaths;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.environment.RouteLayout;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.ToLongFunction;

/** The route shares the environment subscription and never changes its clock. */
final class MapInbox {
    private UUID subscription;
    private MapChannel.State state;
    private String name;
    private RouteLayout layout;
    private MapChannel.Anchor expectedAnchor;
    private UUID layoutRaid;
    private OutdoorPaths paths;
    private Map<String, Integer> openness = Map.of();
    private final Set<String> fixed = new HashSet<>();
    private int revision;
    private UUID stepOwner;
    private final SoundQueue<StepChannel> steps = new SoundQueue<>(StepChannel::elapsedMs);
    private StepChannel latestSelf;
    private final SoundQueue<BagChannel.Sound> bags = new SoundQueue<>(BagChannel.Sound::elapsedMs);
    private long bagSequence;
    private boolean bagOpen;

    void begin(UUID subscription) { begin(subscription, ""); }

    void begin(UUID subscription, String name) {
        this.name = name;
        layout = name.isEmpty() ? RouteLayout.demo() : null;
        expectedAnchor = null;
        layoutRaid = null;
        paths = null;
        openness = Map.of();
        fixed.clear();
        revision = 0;
        clearSounds();
        this.subscription = subscription;
        state = null;
    }

    private void clearSounds() {
        stepOwner = null;
        steps.clear();
        latestSelf = null;
        bags.clear();
        bagSequence = 0;
        bagOpen = false;
    }

    boolean accept(UUID session, EnvironmentInbox.Reading reading, MapChannel.Layout packet) {
        if (reading == null || layout != null || state != null || !packet.name().equals(name)
                || !packet.session().equals(session) || !packet.subscription().equals(subscription)
                || !reading.subscription().equals(subscription) || !reading.weather().raidId().equals(packet.raid())) {
            return false;
        }
        layout = RouteLayout.compile(packet.layout());
        expectedAnchor = MapChannel.Anchor.absolute(packet.layout());
        layoutRaid = packet.raid();
        var links = new HashMap<String, Integer>();
        for (var zone : packet.layout().zones()) {
            if (zone.from() == null) continue;
            links.put(zone.id(), zone.open() ? 100 : 0);
            if (zone.kind() == MapLayout.Kind.OPENING) fixed.add(zone.id());
        }
        openness = Map.copyOf(links);
        if (!links.isEmpty()) paths = new OutdoorPaths(packet.layout());
        return true;
    }

    boolean accept(UUID session, EnvironmentInbox.Reading reading, MapChannel.Portals packet) {
        if (reading == null || paths == null || state != null && state.ended()
                || !packet.session().equals(session) || !packet.subscription().equals(subscription)
                || !reading.subscription().equals(subscription) || !packet.raid().equals(layoutRaid)
                || !reading.weather().raidId().equals(layoutRaid) || packet.revision() <= revision
                || !packet.openness().keySet().equals(openness.keySet())) return false;
        for (String id : fixed) if (packet.openness().get(id) != 100) return false;
        revision = packet.revision();
        openness = packet.openness();
        return true;
    }

    Map<String, Integer> openness() { return openness; }

    double exposure(String room, double x, double y, double z) {
        return paths == null ? 0 : paths.exposure(room, x, y, z, openness);
    }

    boolean accept(UUID session, EnvironmentInbox.Reading reading, MapChannel.State packet) {
        if (reading == null || !packet.session().equals(session) || !packet.subscription().equals(subscription)
                || !reading.subscription().equals(subscription) || !reading.weather().raidId().equals(packet.raid())) {
            return false;
        }
        if (state != null && (state.ended() || !state.session().equals(packet.session())
                || !state.raid().equals(packet.raid()) || packet.elapsedMs() <= state.elapsedMs()
                || packet.anchor() != null && !packet.anchor().equals(state.anchor()))) return false;
        if (layoutRaid != null && !layoutRaid.equals(packet.raid())) return false;
        if (packet.anchor() != null) {
            if (layout == null || expectedAnchor != null && !expectedAnchor.equals(packet.anchor())) return false;
            var progress = packet.progress();
            if (progress.remainingMs() > 0 && progress.remainingMs() > layout.gate(progress.exit()).holdMs()) return false;
        }
        state = packet;
        if (state.ended()) clearSounds();
        return true;
    }

    void bindSteps(UUID player) {
        if (state != null && !state.ended()) stepOwner = player;
    }
    boolean ownsSteps(UUID player) { return player.equals(stepOwner) && state != null && !state.ended(); }

    private boolean listening(UUID session, EnvironmentInbox.Reading reading, UUID target, UUID visit, UUID raid) {
        return reading != null && state != null && !state.ended()
                && target.equals(session) && target.equals(state.session()) && visit.equals(subscription)
                && reading.subscription().equals(subscription) && raid.equals(state.raid())
                && raid.equals(reading.weather().raidId());
    }

    boolean accept(UUID session, EnvironmentInbox.Reading reading, StepChannel packet) {
        if (stepOwner == null || !listening(session, reading, packet.session(), packet.subscription(), packet.raid())
                || !steps.offer(packet, packet.sequence(), reading.elapsedMs())) return false;
        if (packet.own()) latestSelf = packet;
        return true;
    }

    StepChannel latestSelf() { return latestSelf; }
    StepChannel pollStep(long now) { return steps.poll(now); }

    BagChannel.State bagState(boolean open) {
        if (state == null || state.ended() || open == bagOpen) return null;
        bagOpen = open;
        return new BagChannel.State(state.session(), subscription, state.raid(), ++bagSequence, open);
    }

    boolean accept(UUID session, EnvironmentInbox.Reading reading, BagChannel.Sound packet) {
        return listening(session, reading, packet.session(), packet.subscription(), packet.raid())
                && bags.offer(packet, packet.sequence(), reading.elapsedMs());
    }

    BagChannel.Sound pollBag(long now) { return bags.poll(now); }

    /** Each channel has its own recipient sequence. Both use the same map clock and latency budget. */
    private static final class SoundQueue<T> {
        private final ArrayDeque<T> pending = new ArrayDeque<>();
        private final ToLongFunction<T> time;
        private long lastSequence;

        SoundQueue(ToLongFunction<T> time) { this.time = time; }

        boolean offer(T packet, long sequence, long now) {
            long sent = time.applyAsLong(packet);
            if (sequence <= lastSequence || sent > now + 1500) return false;
            lastSequence = sequence;
            if (now - sent > 350) return false;
            if (pending.size() == 32) pending.removeFirst();
            pending.addLast(packet);
            return true;
        }

        T poll(long now) {
            T packet;
            while ((packet = pending.pollFirst()) != null) {
                if (now - time.applyAsLong(packet) <= 350) return packet;
            }
            return null;
        }

        void clear() {
            pending.clear();
            lastSequence = 0;
        }
    }

    UUID subscription() { return subscription; }
    RouteLayout layout() { return layout; }
    boolean named() { return expectedAnchor != null; }
    MapChannel.State state() { return state; }
    void clear() { begin(null); }
}
