package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.step.StepCadence;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;

/** Limit vanilla suppression to the two contact calls and only for opted-in map listeners. */
public final class StepRouting {
    /** Optional movement driver. A null sample hands control back to vanilla. */
    public interface Controlled {
        StepCadence.Sample mceft$contact();
    }

    private static final ThreadLocal<ServerPlayer> EMITTER = new ThreadLocal<>();
    static MapTrials trials;

    private static boolean participating(ServerPlayer player) {
        return trials != null && trials.has(player.getUUID()) && player.connection.hasChannel(StepChannel.TYPE);
    }

    /** Isolated actors have no ordinary listeners. Only their step/landing calls are replaced. */
    public interface Isolated {
        boolean mceft$isolatedSteps();
    }

    public static void vanillaContact(Entity entity, Runnable vanilla) {
        if (entity instanceof Isolated actor && actor.mceft$isolatedSteps()) return;
        if (entity.level().isClientSide()) {
            if (!Mceft.MAP.ownsSteps(entity.getUUID())) vanilla.run();
            return;
        }
        if (!(entity instanceof ServerPlayer player) || !participating(player)) {
            vanilla.run();
            return;
        }
        // Keep the vanilla call for non-participants. Filter only its synchronous sound broadcast.
        var previous = EMITTER.get();
        EMITTER.set(player);
        try {
            vanilla.run();
        } finally {
            if (previous == null) EMITTER.remove();
            else EMITTER.set(previous);
        }
    }

    public static boolean allow(ServerPlayer recipient, Packet<?> packet) {
        return !(packet instanceof ClientboundSoundPacket sound) || sound.getSource() != SoundSource.PLAYERS
                || EMITTER.get() == null || !participating(recipient);
    }

    private StepRouting() {}
}
