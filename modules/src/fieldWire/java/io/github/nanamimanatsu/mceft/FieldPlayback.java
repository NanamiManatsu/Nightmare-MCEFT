package io.github.nanamimanatsu.mceft;

import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.audio.PreviewPlayer;
import io.github.nanamimanatsu.mceft.audio.SoundBank;
import io.github.nanamimanatsu.mceft.audio.output.OpenAlOutput;
import io.github.nanamimanatsu.mceft.audio.step.StepMixer;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;

/** One field subscription, one independent output. Called only by the client thread. */
public final class FieldPlayback implements AutoCloseable {
    private final PreviewPlayer player;
    private final FieldAudioTrace trace;
    private final FieldFootsteps.Receiver receiver;
    private SoundBank bank;
    private String device;
    private boolean hasSteps, failed, closed;
    private StepMixer mixer;
    private int generations, accepted, missing, muted, queued, streams;

    public FieldPlayback(FieldFootsteps.Receiver receiver) { this(receiver, new PreviewPlayer(OpenAlOutput::new)); }

    FieldPlayback(FieldFootsteps.Receiver receiver, PreviewPlayer player) {
        this(receiver, player, null);
    }

    public FieldPlayback(FieldFootsteps.Receiver receiver, FieldAudioTrace trace) {
        this(receiver, trace.player, trace);
    }

    private FieldPlayback(FieldFootsteps.Receiver receiver, PreviewPlayer player, FieldAudioTrace trace) {
        this.receiver = receiver;
        this.player = player;
        this.trace = trace;
    }

    public void update(Minecraft mc) {
        controls(AudioPreviewCommands.loadedBank(), mc.options.soundDevice().get(),
                mc.options.getSoundSourceVolume(SoundSource.MASTER),
                mc.options.getSoundSourceVolume(SoundSource.PLAYERS), mc.isPaused());
    }

    void controls(SoundBank next, String output, float master, float players, boolean paused) {
        if (closed) return;
        if (bank != next || !output.equals(device)) {
            stop();
            if (next != bank) generations++;
            bank = next;
            device = output;
            hasSteps = bank.has(StepMixer.SHIFT) || bank.keys().stream().anyMatch(k -> k.startsWith("steps/"));
            failed = false;
        }
        float gain = trace == null ? volume(master) * volume(players) : trace.bus(master);
        if (!hasSteps || gain == 0 || paused) {
            stop();
            failed = false;
            return;
        }
        if (failed) return;
        if (mixer != null && !player.active()) {
            var error = player.takeFailure();
            LogUtils.getLogger().warn("MCEFT field audio stopped. Check the device or reload the sound bank.", error);
            failed = true;
            mixer = null;
        } else if (mixer == null) {
            mixer = trace == null ? new StepMixer(bank) : new StepMixer(bank, System::nanoTime, trace.watch(streams + 1));
            player.startSteps(mixer, output, gain);
            streams++;
        } else {
            player.update(gain, false);
        }
    }

    private static float volume(float level) {
        return Float.isFinite(level) ? Math.clamp(level, 0, 1) : 0;
    }

    public boolean receive(FieldFootsteps.Contact contact, long now) {
        if (closed || !receiver.receive(contact, now)) return false;
        accepted++;
        var step = contact.step();
        // A partial bank may still contain the requested fast stride or soft landing.
        // Match StepMixer.offer: keep each available layer at its own level, never play gear alone.
        boolean recorded = bank != null && (step.mix().primary() > 0 && bank.has(StepMixer.key(step.surface(), step.gait()))
                || step.mix().secondary() > 0 && bank.has(StepMixer.secondaryKey(step.surface(), step.gait())));
        if (!recorded) {
            if (missing++ == 0) LogUtils.getLogger().info("MCEFT field has no recording for {} on {}", step.gait(), step.surface());
        } else if (mixer == null) {
            muted++;
        } else {
            mixer.offer(step.surface(), step.gait(), step.sequence(), step.gain(), step.own(), step.mix());
            queued++;
        }
        return true;
    }

    private void stop() {
        if (mixer != null) player.stop();
        mixer = null;
    }

    @Override public void close() {
        closed = true;
        receiver.close();
        stop();
        bank = null;
    }

    public String evidence() {
        if (!closed || mixer != null || accepted != missing + muted + queued)
            throw new IllegalStateException("Unreleased field sound");
        return generations + "\t" + accepted + "\t" + missing + "\t" + muted + "\t" + queued + "\t" + streams;
    }
}
