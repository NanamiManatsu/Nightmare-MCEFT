package io.github.nanamimanatsu.mceft.audio;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene;
import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import io.github.nanamimanatsu.mceft.environment.RaidEnvironment;

import java.util.Objects;

/** One map playback. The client thread publishes eye positions, the audio worker renders them. */
public final class MapAmbience {
    private record Position(long elapsedMs, double x, double y, double z, double exposure) {}

    private final RaidEnvironment timeline;
    private final WeatherRoute.Renderer renderer;
    private final short[] pcm = new short[2 * WeatherRoute.BLOCK];
    private volatile Position latest;
    private final EffectMixer players;
    private final InventoryAudio inventory;
    private volatile float weatherGain = 1, playerGain = 1;
    private double nextSecond;

    public MapAmbience(RaidEnvironment timeline) {
        this(timeline, RoomScene.demo());
    }

    public MapAmbience(RaidEnvironment timeline, RoomScene scene) {
        this(timeline, scene, SoundBank.empty());
    }

    public MapAmbience(RaidEnvironment timeline, RoomScene scene, SoundBank bank) {
        this.timeline = Objects.requireNonNull(timeline);
        renderer = new WeatherRoute.Renderer(timeline.at(0).raidId(), Integer.MAX_VALUE, scene, bank);
        players = new EffectMixer(bank);
        inventory = new InventoryAudio(bank);
    }

    public void update(long elapsedMs, double x, double y, double z) {
        update(elapsedMs, x, y, z, 0);
    }

    /** Publish the strongest outdoor route and the eye position used to find it as a single snapshot. */
    public void update(long elapsedMs, double x, double y, double z, double exposure) {
        if (elapsedMs < 0 || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)
                || !(exposure >= 0 && exposure <= 1)) {
            throw new IllegalArgumentException("Invalid map listener");
        }
        var previous = latest;
        if (previous == null || elapsedMs >= previous.elapsedMs) latest = new Position(elapsedMs, x, y, z, exposure);
    }

    public void gains(float weather, float players) {
        weatherGain = Math.clamp(weather, 0, 1);
        playerGain = Math.clamp(players, 0, 1);
    }

    public void step(Surface surface, Gait gait, long sequence, double gain, boolean own) {
        if (playerGain > 0) players.offer(surface, gait, sequence, gain, own);
    }

    public InventoryAudio inventory() { return inventory; }

    public void openBag(long sequence, double gain, boolean own) {
        if (playerGain > 0) players.offer(InventoryAudio.GEAR, sequence, gain, own);
    }

    /** Reuse the same 20 ms array. The caller copies it into an output buffer before asking for more. */
    short[] nextChunk() {
        var p = latest;
        if (p == null) return pcm;
        double now = p.elapsedMs / 1000.0;
        // Bridge client ticks. If updates stall, stop advancing weather after 100 ms.
        for (int offset = 0; offset < pcm.length; offset += WeatherRoute.BLOCK) {
            double second = Math.clamp(nextSecond, now, now + .10);
            renderer.block(pcm, offset, timeline.at(second), p.x, p.y, p.z, p.exposure);
            nextSecond = second + .01;
        }
        players.mix(pcm, weatherGain, playerGain);
        inventory.mix(pcm);
        return pcm;
    }
}
