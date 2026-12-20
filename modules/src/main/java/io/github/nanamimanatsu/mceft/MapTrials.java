package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.Listener;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.environment.MapLibrary;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/** One route snapshot per name for the current clock. The empty name identifies the relative demo. */
final class MapTrials {
    private final MapLibrary library;
    private final Map<String, MapTrial> routes = new HashMap<>();

    MapTrials(MapLibrary library) { this.library = library; }

    MapChannel.Layout join(String name, Listener listener, UUID raid, MapTrial.Feet feet) throws IOException {
        // An environment subscription replaces the previous one, even if the new map cannot be loaded.
        var selected = routes.get(name);
        for (var trial : routes.values()) if (trial != selected) trial.disconnect(listener.player());
        if (selected == null) {
            selected = name.isEmpty() ? new MapTrial(raid, feet) : new MapTrial(raid, library.load(name));
        }
        if (selected.layout() != null && !feet.dimension().toString().equals(selected.layout().dimension())) {
            selected.disconnect(listener.player());
            throw new IOException("地图维度为 " + selected.layout().dimension());
        }
        routes.putIfAbsent(name, selected);
        selected.join(listener);
        return selected.layout() == null ? null
                : new MapChannel.Layout(listener.session(), listener.subscription(), raid, name, selected.layout());
    }

    Optional<List<MapLayout.Marker>> markers(UUID raid, String name, String type) {
        var trial = routes.get(name);
        if (trial == null || trial.layout() == null || !trial.raid().equals(raid)) return Optional.empty();
        return Optional.of(trial.layout().markers(type));
    }

    void disconnect(UUID player) { routes.values().forEach(trial -> trial.disconnect(player)); }
    void leave(Listener listener) { routes.values().forEach(trial -> trial.leave(listener)); }

    void bagState(UUID player, BagChannel.State packet) {
        for (var route : routes.values()) {
            if (route.has(player)) {
                route.bagState(player, packet);
                return;
            }
        }
    }

    void tick(long elapsedMs, MapTrial.Players players) {
        for (var trial : routes.values()) trial.tick(elapsedMs, players);
        if (elapsedMs == EnvironmentRounds.DURATION_MS) routes.clear();
    }

    boolean has(UUID player) {
        for (var route : routes.values()) if (route.has(player)) return true;
        return false;
    }

    boolean empty() { return routes.isEmpty(); }
}
