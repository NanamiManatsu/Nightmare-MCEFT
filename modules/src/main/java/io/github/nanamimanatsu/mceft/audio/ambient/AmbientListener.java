package io.github.nanamimanatsu.mceft.audio.ambient;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene;
import io.github.nanamimanatsu.mceft.environment.RaidEnvironment;

import java.util.Objects;
import java.util.UUID;

/** Mix state for a single listener. Create a fresh listener on join or reconnect. */
public final class AmbientListener {
    public record Levels(float day, float night, float breeze, float wind, float gust,
                         float lightRain, float rain, float downpour, float indoors) {}

    private final UUID raid;
    private final DaylightMix daylight;
    private final WindLayer wind = new WindLayer(1);
    private final PrecipitationLayer rain = new PrecipitationLayer(1, 1, 0.05);
    private double lastTime = -1;

    public AmbientListener(UUID raid, DaylightMix daylight) {
        this.raid = Objects.requireNonNull(raid);
        this.daylight = Objects.requireNonNull(daylight);
    }

    public Levels update(RaidEnvironment.State weather, WindLayer.Season season, RoomScene.State room,
                         PrecipitationLayer.Profile profile, double listenerY) {
        if (!raid.equals(weather.raidId()) || weather.elapsedSeconds() < lastTime) {
            throw new IllegalArgumentException("Unrelated or stale environment");
        }
        Objects.requireNonNull(profile);
        if (!Double.isFinite(listenerY) || !(room.indoorMix() >= 0 && room.indoorMix() <= 1)) {
            throw new IllegalArgumentException("Invalid listener position or room mix");
        }
        double delta = lastTime < 0 ? 0 : weather.elapsedSeconds() - lastTime;
        float day = daylight.dayFraction(weather.secondOfDay());
        wind.update(weather.wind(), season, delta);
        rain.update(weather.rain(), weather.snow(), profile, listenerY, room.changed(), delta);
        lastTime = weather.elapsedSeconds();
        return new Levels(Math.max(day, .0001f), Math.max(1 - day, .0001f),
                wind.light(), wind.medium(), wind.strong(), rain.light(), rain.medium(), rain.heavy(),
                room.indoorMix());
    }
}
