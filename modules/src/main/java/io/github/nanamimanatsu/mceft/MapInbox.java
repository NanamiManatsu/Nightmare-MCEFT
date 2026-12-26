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
    private long lastSequence;
    private final ArrayDeque<StepChannel> steps = new ArrayDeque<>();
    private StepChannel latestSelf;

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
        clearSteps();
        this.subscription = subscription;
        state = null;
    }

    private void clearSteps() {
        stepOwner = null;
        lastSequence = 0;
        steps.clear();
        latestSelf = null;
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
        if (state.ended()) clearSteps();
        return true;
    }

    void bindSteps(UUID player) {
        if (state != null && !state.ended()) stepOwner = player;
    }
    boolean ownsSteps(UUID player) { return player.equals(stepOwner) && state != null && !state.ended(); }

    boolean accept(UUID session, EnvironmentInbox.Reading reading, StepChannel packet) {
        if (reading == null || state == null || state.ended() || stepOwner == null
                || !packet.session().equals(session) || !packet.session().equals(state.session())
                || !packet.subscription().equals(subscription)
                || !reading.subscription().equals(subscription) || !packet.raid().equals(state.raid())
                || !packet.raid().equals(reading.weather().raidId()) || packet.sequence() <= lastSequence
                || packet.elapsedMs() > reading.elapsedMs() + 1500) return false;
        lastSequence = packet.sequence();
        if (reading.elapsedMs() - packet.elapsedMs() > 350) return false;
        if (packet.own()) latestSelf = packet;
        if (steps.size() == 32) steps.removeFirst();
        steps.addLast(packet);
        return true;
    }

    StepChannel latestSelf() { return latestSelf; }

    StepChannel pollStep(long now) {
        StepChannel step;
        while ((step = steps.pollFirst()) != null) {
            if (now - step.elapsedMs() <= 350) return step;
        }
        return null;
    }

    UUID subscription() { return subscription; }
    RouteLayout layout() { return layout; }
    boolean named() { return expectedAnchor != null; }
    MapChannel.State state() { return state; }
    void clear() { begin(null); }
}
