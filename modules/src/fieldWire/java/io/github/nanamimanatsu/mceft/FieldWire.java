package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds.Round;
import io.github.nanamimanatsu.mceft.environment.RaidEnvironment.Keyframe;
import io.github.nanamimanatsu.mceft.storage.FieldRun;
import io.github.nanamimanatsu.mceft.storage.FieldStore;
import io.github.nanamimanatsu.mceft.storage.FieldStore.Listener;
import io.github.nanamimanatsu.mceft.storage.FieldTemplate;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionStage;

/** Exercise the real message formats in memory, with no client, audio device or published channel changes. */
public final class FieldWire {
    private FieldWire() {}

    public record Sample(String dimension, long elapsedMs, double rain, int door, int window, UUID stepRaid) {}

    public static CompletionStage<Optional<Sample>> route(FieldStore fields, FieldRun run, Listener listener) {
        return fields.accepts(run.stamp(), listener).thenApply(ok -> ok ? Optional.of(sample(run, listener)) : Optional.empty());
    }

    private static Sample sample(FieldRun run, Listener listener) {
        var key = run.key();
        var session = listener.connection();
        var link = listener.subscription();
        var scene = run.scene();
        double rain = scene.weather() == FieldRun.Weather.RAIN ? 1 : 0;
        var forecast = new Round(key.raid(), scene.startUnixSeconds(), List.of(new Keyframe(0, rain, 0, 0)));
        var clock = copy(EnvironmentChannel.Sync.CODEC,
                new EnvironmentChannel.Sync(session, link, key.raid(), scene.elapsedMs(), forecast));
        var layout = copy(MapChannel.Layout.CODEC, new MapChannel.Layout(session, link, key.raid(), run.plan().map(),
                FieldTemplate.DEPOT.bind(key.dimension())));
        var portals = copy(MapChannel.Portals.CODEC, new MapChannel.Portals(session, link, key.raid(),
                Math.toIntExact(run.stamp().sequence()), Map.of("front", scene.open() ? 100 : 0, "glass", scene.broken() ? 100 : 0)));
        var step = copy(StepChannel.CODEC, new StepChannel(session, link, key.raid(), scene.elapsedMs(),
                run.stamp().sequence(), Surface.CONCRETE, Gait.WALK, 0.5f, false));
        if (!layout.layout().markers("loot").isEmpty() || !layout.layout().markers("ai").isEmpty()) {
            throw new IllegalStateException("Private map annotation in field output");
        }
        return new Sample(layout.layout().dimension(), clock.elapsedMs(),
                clock.initial().timeline().at(clock.elapsedMs() / 1000.0).rain(),
                portals.openness().get("front"), portals.openness().get("glass"), step.raid());
    }

    private static <T> T copy(StreamCodec<FriendlyByteBuf, T> codec, T original) {
        var buffer = new FriendlyByteBuf(Unpooled.buffer());
        try {
            codec.encode(buffer, original);
            T decoded = codec.decode(buffer);
            if (buffer.isReadable() || !original.equals(decoded)) throw new IllegalStateException("Invalid field message");
            return decoded;
        } finally {
            buffer.release();
        }
    }
}
