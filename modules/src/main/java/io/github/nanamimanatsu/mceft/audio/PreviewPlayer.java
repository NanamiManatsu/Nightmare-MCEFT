package io.github.nanamimanatsu.mceft.audio;

import io.github.nanamimanatsu.mceft.audio.output.AudioOutput;
import io.github.nanamimanatsu.mceft.audio.step.StepMixer;

import java.util.Objects;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * One worker per active burst, at most one requested clip. New commands supersede old
 * renders. Only the worker creates, uses and releases device resources.
 */
public final class PreviewPlayer {
    private record Request(Supplier<short[]> samples, String device, boolean streaming) {
        Request {
            Objects.requireNonNull(samples);
            Objects.requireNonNull(device);
        }
    }
    private record Controls(float gain, boolean paused) {}

    private final Function<String, AudioOutput> open;
    private final Function<ListeningRoute.Mode, short[]> render;
    private volatile Request requested;
    private volatile Controls controls = new Controls(0, false);
    private Thread worker;
    private Throwable failure;

    public PreviewPlayer(Function<String, AudioOutput> open) {
        this(open, ListeningRoute::render);
    }

    PreviewPlayer(Function<String, AudioOutput> open, Function<ListeningRoute.Mode, short[]> render) {
        this.open = open;
        this.render = render;
    }

    public void start(ListeningRoute.Mode mode, String device, float gain, boolean paused) {
        Objects.requireNonNull(mode);
        start(() -> render.apply(mode), device, gain, paused);
    }

    public void start(Supplier<short[]> samples, String device, float gain, boolean paused) {
        start(new Request(samples, device, false), gain, paused);
    }

    public void start(MapAmbience source, String device, float gain, boolean paused) {
        start(new Request(source::nextChunk, device, true), gain, paused);
    }

    /** Stream only confirmed footsteps. Zero weather gain discards the previous block completely. */
    public void startSteps(StepMixer source, String device, float gain) {
        Objects.requireNonNull(source);
        short[] block = new short[ListeningRoute.RATE / 50];
        start(new Request(() -> {
            source.mix(block, 0, 1);
            return block;
        }, device, true), gain, false);
    }

    private synchronized void start(Request next, float gain, boolean paused) {
        update(gain, paused);
        failure = null;
        requested = next;
        if (worker == null) {
            worker = Thread.ofPlatform().daemon().name("MCEFT audio preview").start(this::run);
        }
    }

    public void update(float gain, boolean paused) {
        float safeGain = Float.isFinite(gain) ? Math.clamp(gain, 0f, 1f) : 0;
        if (controls.gain != safeGain || controls.paused != paused) {
            controls = new Controls(safeGain, paused);
        }
    }

    public synchronized void stop() {
        requested = null;
        failure = null;
        if (worker != null) LockSupport.unpark(worker);
    }

    public synchronized Throwable takeFailure() {
        Throwable result = failure;
        failure = null;
        return result;
    }

    public synchronized boolean active() {
        return worker != null;
    }

    private void run() {
        while (true) {
            Request clip;
            synchronized (this) {
                clip = requested;
                if (clip == null) {
                    worker = null;
                    return;
                }
            }
            Throwable error = null;
            try {
                play(clip);
            } catch (RuntimeException | LinkageError ex) {
                error = ex;
            }
            synchronized (this) {
                if (requested == clip) {
                    requested = null;
                    failure = error;
                }
            }
        }
    }

    private void play(Request clip) {
        short[] samples = clip.streaming ? null : clip.samples.get();
        if (requested != clip || (!clip.streaming && samples.length == 0)) return;
        try (var output = open.apply(clip.device)) {
            if (requested != clip) return;
            Controls current = controls;
            output.gain(current.gain);
            output.pause(current.paused);
            if (requested != clip) return;
            if (!clip.streaming) output.play(samples, ListeningRoute.RATE);
            while (requested == clip && (clip.streaming || output.playing())) {
                Controls next = controls;
                if (next != current) {
                    output.gain(next.gain);
                    output.pause(next.paused);
                    current = next;
                }
                if (clip.streaming && !current.paused) output.stream(clip.samples, ListeningRoute.RATE);
                LockSupport.parkNanos(10_000_000L);
            }
        }
    }
}
