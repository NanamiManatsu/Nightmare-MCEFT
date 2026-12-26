package io.github.nanamimanatsu.mceft.audio;

import io.github.nanamimanatsu.mceft.audio.ambient.AmbientListener;
import io.github.nanamimanatsu.mceft.audio.ambient.DaylightMix;
import io.github.nanamimanatsu.mceft.audio.ambient.PrecipitationLayer;
import io.github.nanamimanatsu.mceft.audio.ambient.PrecipitationLayer.Profile;
import io.github.nanamimanatsu.mceft.audio.ambient.WindLayer.Season;
import io.github.nanamimanatsu.mceft.audio.mix.HeadphoneMixer;
import io.github.nanamimanatsu.mceft.audio.room.RoomScene;
import io.github.nanamimanatsu.mceft.environment.RaidEnvironment;
import io.github.nanamimanatsu.mceft.environment.RaidEnvironment.Keyframe;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Two listeners, one forecast. Only the walker's position differs between renders. */
public final class WeatherRoute {
    static final int SECONDS = 16;
    private static final int RATE = ListeningRoute.RATE;
    static final int BLOCK = RATE / 100;
    private static final UUID RAID = new UUID(0, 72);
    private static final RoomScene ROOMS = RoomScene.demo();
    private static final Profile OUTSIDE = new Profile(0, 0, 1, 1);

    // Accelerated only for this demonstration: 20:45 to 22:45 in sixteen seconds.
    private static final RaidEnvironment FORECAST = new RaidEnvironment(RAID, 20 * 3600 + 45 * 60, 450,
            List.of(new Keyframe(0, 0, 0, .13), new Keyframe(1, 0, 0, .16),
                    new Keyframe(3, .13, 0, .32), new Keyframe(5, .45, 0, .42),
                    new Keyframe(7, .94, 0, .85), new Keyframe(9, .94, 0, .85),
                    new Keyframe(12, .45, 0, .38), new Keyframe(14, 0, 0, .17)));

    public static long layerCount(SoundBank bank) {
        return List.of("day", "night", "breeze", "wind", "gust", "light_rain", "rain", "downpour",
                        "indoor_light_rain", "indoor_rain", "indoor_downpour", "light_snow", "snow", "heavy_snow")
                .stream().filter(name -> bank.has("weather/" + name)).count();
    }

    static short[] render(boolean stayOutside) {
        return render(stayOutside, SoundBank.empty());
    }

    static short[] render(boolean stayOutside, SoundBank bank) {
        return render(FORECAST, 0, SECONDS * 1000L, stayOutside, bank);
    }

    public static short[] render(RaidEnvironment timeline, long elapsedMs, long remainingMs, boolean stayOutside) {
        return render(timeline, elapsedMs, remainingMs, stayOutside, SoundBank.empty());
    }

    /** Preview the current forecast. No preview is produced if the bank has no weather samples. */
    public static short[] render(RaidEnvironment timeline, long elapsedMs, long remainingMs, boolean stayOutside,
                                 SoundBank bank) {
        Objects.requireNonNull(timeline);
        if (elapsedMs < 0 || remainingMs < 0) throw new IllegalArgumentException("Negative raid time");
        if (remainingMs == 0 || layerCount(bank) == 0) return new short[0];
        int frames = (int) (Math.min(remainingMs, SECONDS * 1000L) * RATE / 1000);
        var first = timeline.at(elapsedMs / 1000.0);
        var renderer = new Renderer(first.raidId(), frames, ROOMS, bank);
        short[] samples = new short[frames];
        for (int start = 0; start < samples.length; start += BLOCK) {
            double t = (double) start / RATE;
            double x = stayOutside ? -1 : t - 4;
            var weather = start == 0 ? first : timeline.at(first.elapsedSeconds() + t);
            renderer.block(samples, start, weather, x, 1.6, 0, 0);
        }
        return samples;
    }

    /** A continuous listener. The sample cursor and all filter memories span buffer boundaries. */
    static final class Renderer {
        private static final int FADE_FRAMES = RATE / 2;
        private final RoomScene.Session rooms;
        private final Map<String, Profile> profiles = new HashMap<>();
        private final AmbientListener listener;
        private final AmbientListener outside;
        private final PrecipitationLayer snow = new PrecipitationLayer(1, 1, .05);
        private double previousSecond;
        private final HeadphoneMixer mixer = new HeadphoneMixer();
        private final Ambience sound;
        private long sampleOffset;
        private final int length;
        private int frame;
        private double exposure, target, step;
        private int remaining;

        Renderer(UUID raid, int length, RoomScene scene, SoundBank bank) {
            sound = new Ambience(bank, raid.getMostSignificantBits() ^ raid.getLeastSignificantBits());
            rooms = scene.open();
            for (var room : scene.rooms()) {
                if (!room.indoor()) continue;
                var bounds = room.areas().stream().reduce(RoomScene.Box::unionBounds).orElseThrow();
                profiles.put(room.id(), new Profile(bounds.y0(), bounds.y1(), .20, .80));
            }
            listener = new AmbientListener(raid, DaylightMix.DEFAULT);
            outside = new AmbientListener(raid, DaylightMix.DEFAULT);
            this.length = length;
        }

        void block(short[] samples, int start, RaidEnvironment.State weather, double x, double y, double z,
                   double requested) {
            var room = rooms.update(x, y, z, frame == 0 ? 0 : (double) BLOCK / RATE);
            var profile = profiles.getOrDefault(room.roomId(), OUTSIDE);
            // AmbientListener otherwise selects a single band from max(rain, snow).
            var liquid = weather.snow() == 0 ? weather : new RaidEnvironment.State(weather.raidId(),
                    weather.elapsedSeconds(), weather.secondOfDay(), weather.rain(), 0, weather.wind());
            var levels = listener.update(liquid, Season.TEMPERATE, room, profile, y);
            var exterior = outside.update(liquid, Season.TEMPERATE, room, OUTSIDE, y);
            snow.update(0, weather.snow(), OUTSIDE, y, room.changed(),
                    frame == 0 ? 0 : weather.elapsedSeconds() - previousSecond);
            previousSecond = weather.elapsedSeconds();
            // Preserve a single precipitation bus while both types overlap or crossfade.
            float weight = 1 / Math.max(1f, exterior.lightRain() + exterior.rain() + exterior.downpour()
                    + snow.light() + snow.medium() + snow.heavy());
            if (frame == 0) {
                sampleOffset = Math.round(weather.elapsedSeconds() * RATE);
                exposure = target = requested;
            } else if (requested != target) {
                target = requested;
                remaining = FADE_FRAMES;
                step = (target - exposure) / remaining;
            }
            int end = Math.min(start + BLOCK, samples.length);
            for (int i = start; i < end; i++, frame++) {
                if (remaining > 0) exposure = --remaining == 0 ? target : exposure + step;
                float through = (float) exposure * levels.indoors();
                long index = sampleOffset + frame;
                float world = sound.environment(levels, index, through);
                float precipitation = weight * sound.precipitation(levels, exterior, snow, index, through);
                samples[i] = ListeningRoute.encode(mixer.process(world, precipitation, 0, 0, 0), frame, length);
            }
        }
    }

    /** Shared clips are read directly. Blend their last 50 ms over the head to hide the loop seam. */
    private static final class Loop {
        private final float[] clip;
        private final int overlap, period;

        Loop(SoundBank bank, String key, long seed) {
            clip = bank.clip("weather/" + key, seed ^ key.hashCode());
            overlap = clip.length >= RATE / 5 ? RATE / 20 : 0;
            period = clip.length - overlap;
        }

        float at(long frame) {
            if (period == 0) return 0;
            int i = Math.floorMod(frame, period);
            if (i >= overlap) return clip[i];
            float head = (float) i / overlap;
            return clip[period + i] * (1 - head) + clip[i] * head;
        }
    }

    // Every layer follows one raid-relative sample cursor, even when currently muted or behind a wall.
    private static final class Ambience {
        private final Loop day, night, breeze, wind, gust, lightRain, rain, downpour;
        private final Loop indoorLightRain, indoorRain, indoorDownpour, lightSnow, snow, heavySnow;

        Ambience(SoundBank bank, long seed) {
            day = new Loop(bank, "day", seed);
            night = new Loop(bank, "night", seed);
            breeze = new Loop(bank, "breeze", seed);
            wind = new Loop(bank, "wind", seed);
            gust = new Loop(bank, "gust", seed);
            lightRain = new Loop(bank, "light_rain", seed);
            rain = new Loop(bank, "rain", seed);
            downpour = new Loop(bank, "downpour", seed);
            indoorLightRain = new Loop(bank, "indoor_light_rain", seed);
            indoorRain = new Loop(bank, "indoor_rain", seed);
            indoorDownpour = new Loop(bank, "indoor_downpour", seed);
            lightSnow = new Loop(bank, "light_snow", seed);
            snow = new Loop(bank, "snow", seed);
            heavySnow = new Loop(bank, "heavy_snow", seed);
        }

        float environment(AmbientListener.Levels mix, long frame, float through) {
            float sky = day.at(frame) * mix.day() + night.at(frame) * mix.night();
            float air = breeze.at(frame) * mix.breeze() + wind.at(frame) * mix.wind() + gust.at(frame) * mix.gust();
            return (.20f * sky + .50f * air) * (1 - .83f * (mix.indoors() - through));
        }

        float precipitation(AmbientListener.Levels mix, AmbientListener.Levels exterior, PrecipitationLayer snowfall,
                            long frame, float through) {
            float light = .20f * lightRain.at(frame);
            float medium = .30f * rain.at(frame);
            float heavy = .40f * downpour.at(frame);
            // Snow has only outdoor recordings. A sealed room never substitutes indoor rain.
            float flakes = .20f * lightSnow.at(frame) * snowfall.light() + .30f * snow.at(frame) * snowfall.medium()
                    + .40f * heavySnow.at(frame) * snowfall.heavy();
            float outdoor = light * mix.lightRain() + medium * mix.rain() + heavy * mix.downpour() + flakes;
            float indoor = .20f * indoorLightRain.at(frame) * mix.lightRain() + .30f * indoorRain.at(frame) * mix.rain()
                    + .40f * indoorDownpour.at(frame) * mix.downpour();
            float local = outdoor * (1 - mix.indoors()) + indoor * mix.indoors();
            if (through == 0) return local;
            float transmitted = light * exterior.lightRain() + medium * exterior.rain() + heavy * exterior.downpour()
                    + flakes;
            return local * (1 - through) + transmitted * through;
        }
    }

    private WeatherRoute() {}
}
