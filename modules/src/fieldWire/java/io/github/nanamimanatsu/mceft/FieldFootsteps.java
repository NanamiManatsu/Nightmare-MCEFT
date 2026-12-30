package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.room.StepPaths;
import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.StepCadence;
import io.github.nanamimanatsu.mceft.audio.step.StepMix;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import io.github.nanamimanatsu.mceft.environment.MapCourse;
import io.github.nanamimanatsu.mceft.environment.RaidEnvironment;
import io.github.nanamimanatsu.mceft.motion.MotionDriver;
import io.github.nanamimanatsu.mceft.storage.FieldRun;
import io.github.nanamimanatsu.mceft.storage.FieldStore.Listener;
import io.github.nanamimanatsu.mceft.storage.FieldTemplate;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

import java.util.*;

/** One scene's actual contacts. Only a listener's own sequence and authorized gain leave the server. */
public final class FieldFootsteps {
    public record Delivery(Listener recipient, CustomPacketPayload payload, long sequence, long ms,
                           Surface surface, Gait gait, float gain, boolean own) {}
    private final FieldRun.Key key;
    private final StepPaths paths;
    private final Map<Listener, Long> sequences = new HashMap<>();
    private long lastMs = -1;

    public static final class Feet {
        private final StepCadence cadence = new StepCadence();
        private final ServerPlayer player;
        private MotionDriver.Frame frame;
        private Surface support;

        public Feet(ServerPlayer player) { this.player = player; }

        public void update(MotionDriver.Frame frame) { this.frame = frame; }

        private Gait hit(long ms, FieldRun.Point at) {
            if (player.distanceToSqr(at.x(), at.y(), at.z()) > 1e-6 || player.position().distanceToSqr(frame.feet()) > 1e-6)
                throw new IllegalStateException("Uncommitted contact");
            if (frame.ground()) support = StepSurface.at(player, List.of());
            return cadence.advance(ms, frame.contact());
        }
    }

    public FieldFootsteps(FieldRun.Key key) {
        this.key = key;
        paths = new StepPaths(FieldTemplate.DEPOT.bind(key.dimension()));
    }

    public List<Delivery> route(FieldRun run, List<Listener> listeners, Map<Listener, Feet> sources) {
        if (!key.equals(run.key()) || run.phase() != FieldRun.Phase.RUNNING) return List.of();
        long ms = run.scene().elapsedMs();
        if (ms <= lastMs) return List.of();
        lastMs = ms;
        var audience = new LinkedHashSet<Listener>();
        for (var l : listeners) {
            if (key.equals(l.key()) && run.scene().body(l.actor()).outcome() == FieldRun.Outcome.ALIVE) audience.add(l);
        }
        sequences.keySet().retainAll(audience);
        var out = new ArrayList<Delivery>();
        var portals = Map.of("front", run.scene().open() ? 100 : 0, "glass", run.scene().broken() ? 100 : 0);
        for (var source : audience) {
            var feet = sources.get(source);
            if (feet == null || !feet.player.level().dimension().location().toString().equals(key.dimension())) continue;
            var s = run.scene().body(source.actor()).position();
            var gait = feet.hit(ms, s);
            if (gait == null) continue;
            var surface = feet.support; // Last support for takeoff, current support for all other events.
            if (surface == null) continue;
            for (var listener : audience) {
                var t = run.scene().body(listener.actor()).position();
                boolean own = source.equals(listener);
                float gain = own ? 1 : (float) paths.gain(s.x(), s.y(), s.z(), t.x(), t.y(), t.z(), portals);
                if (gain <= 0) continue;
                long n = sequences.merge(listener, 1L, Long::sum);
                var step = new StepChannel(listener.connection(), listener.subscription(), key.raid(), ms, n, surface,
                        gait, gain, own, feet.cadence.mix().on(surface, gait));
                out.add(new Delivery(listener, step, n, ms, surface, gait, gain, own));
            }
        }
        return List.copyOf(out);
    }

    /** The sample stays in the normal step format even when sent over the opt-in development channel. */
    public record Contact(CustomPacketPayload packet) {
        public static final net.minecraft.network.codec.StreamCodec<net.minecraft.network.FriendlyByteBuf, Contact> CODEC =
                StepChannel.CODEC.map(Contact::new, Contact::step);

        StepChannel step() { return (StepChannel) packet; }
        public long sequence() { return step().sequence(); }
        public boolean own() { return step().own(); }
        public Surface surface() { return step().surface(); }
        public Gait gait() { return step().gait(); }
        public StepMix mix() { return step().mix(); }
        public long elapsedMs() { return step().elapsedMs(); }
        public float gain() { return step().gain(); }
    }

    /** Only the receiving actor's subscription, map and clock are needed on the client. */
    public static final class Receiver {
        private final MapInbox inbox = new MapInbox();
        private final UUID owner, token;
        private final RaidEnvironment timeline;

        public Receiver(Listener listener, FieldRun run) {
            this(listener.connection(), listener.subscription(), listener.actor(), run.key().raid(),
                    run.key().dimension(), run.scene().elapsedMs(), run.scene().weather() == FieldRun.Weather.RAIN,
                    run.plan().shift() == io.github.nanamimanatsu.mceft.storage.Admission.Shift.FIRST);
            if (!listener.key().equals(run.key())) throw new IllegalArgumentException("Subscription belongs to another field");
        }

        public Receiver(UUID owner, UUID token, UUID actor, UUID raid, String dimension, long now,
                        boolean rain, boolean first) {
            this.owner = owner;
            this.token = token;
            timeline = new RaidEnvironment(raid, 0, 1, List.of(new RaidEnvironment.Keyframe(0, rain ? 1 : 0, 0, 0)));
            var reading = new EnvironmentInbox.Reading(token, timeline, now);
            var layout = FieldTemplate.DEPOT.bind(dimension);
            var name = FieldTemplate.DEPOT.map();
            inbox.begin(token, name);
            var map = new MapChannel.Layout(owner, token, raid, name, layout);
            var spawn = first ? MapCourse.Gate.WEST : MapCourse.Gate.EAST;
            var state = new MapChannel.State(owner, token, raid, now, MapChannel.Anchor.absolute(layout),
                    new MapCourse.Progress(MapCourse.Phase.TRAVELLING, spawn, 0));
            if (!inbox.accept(owner, reading, FieldWire.copy(MapChannel.Layout.CODEC, map))
                    || !inbox.accept(owner, reading, FieldWire.copy(MapChannel.State.CODEC, state))) {
                throw new IllegalStateException("Could not bind step receiver");
            }
            inbox.bindSteps(actor);
        }

        public boolean receive(Delivery message, long ms) {
            return receive(FieldWire.copy(Contact.CODEC, new Contact(message.payload())), ms);
        }

        public boolean receive(Contact contact, long ms) {
            var step = contact.step();
            if (!inbox.accept(owner, new EnvironmentInbox.Reading(token, timeline, ms), step)) return false;
            if (!step.equals(inbox.pollStep(ms)) || inbox.pollStep(ms) != null) throw new IllegalStateException("Stale playback");
            return true;
        }

        public void close() { inbox.clear(); }
    }
}
