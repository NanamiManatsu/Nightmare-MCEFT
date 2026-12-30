package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.StepMix;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import io.github.nanamimanatsu.mceft.environment.EnvironmentRounds;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

import java.util.Objects;
import java.util.UUID;

/** One recipient's authorized sound. No actor identifiers, coordinates or client-authored contacts. */
record StepChannel(UUID session, UUID subscription, UUID raid, long elapsedMs, long sequence,
                   Surface surface, Gait gait, float gain, boolean own, StepMix mix) implements CustomPacketPayload {
    StepChannel(UUID session, UUID subscription, UUID raid, long elapsedMs, long sequence,
                Surface surface, Gait gait, float gain, boolean own) {
        this(session, subscription, raid, elapsedMs, sequence, surface, gait, gain, own, StepMix.SINGLE);
    }

    // Optional peers without dynamic layers keep vanilla audio via the hasChannel checks.
    static final Type<StepChannel> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(Mceft.ID, "step_v5"));
    static final StreamCodec<FriendlyByteBuf, StepChannel> CODEC = StreamCodec.of((buf, step) -> {
        buf.writeUUID(step.session);
        buf.writeUUID(step.subscription);
        buf.writeUUID(step.raid);
        buf.writeVarLong(step.elapsedMs);
        buf.writeVarLong(step.sequence);
        buf.writeEnum(step.surface);
        buf.writeEnum(step.gait);
        buf.writeFloat(step.gain);
        buf.writeBoolean(step.own);
        buf.writeByte(step.mix.primary());
        buf.writeByte(step.mix.secondary());
        buf.writeByte(step.mix.gear());
    }, buf -> new StepChannel(buf.readUUID(), buf.readUUID(), buf.readUUID(), buf.readVarLong(), buf.readVarLong(),
            buf.readEnum(Surface.class), buf.readEnum(Gait.class), buf.readFloat(), buf.readBoolean(),
            new StepMix(buf.readUnsignedByte(), buf.readUnsignedByte(), buf.readUnsignedByte())));

    StepChannel {
        Objects.requireNonNull(surface);
        Objects.requireNonNull(gait);
        Objects.requireNonNull(mix);
        if (mix.secondary() != 0 && !(gait == Gait.WALK && surface != Surface.SWAMP
                || gait == Gait.LAND && surface.softLanding()))
            throw new IllegalArgumentException("Unexpected secondary layer");
        if (mix.gear() != 0 && gait.crossingGear() == null && switch (gait) {
            case WALK, RUN, CROUCH, CRAWL, TURN -> false;
            default -> true;
        }) throw new IllegalArgumentException("Unexpected equipment layer");
        if (elapsedMs < 0 || elapsedMs > EnvironmentRounds.DURATION_MS || sequence < 1
                || !(gain > 0 && gain <= 1) || own && gain != 1) throw new IllegalArgumentException("Invalid contact");
    }

    @Override public Type<StepChannel> type() { return TYPE; }
}
