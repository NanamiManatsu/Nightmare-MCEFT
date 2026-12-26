package io.github.nanamimanatsu.mceft.audio.output;

import java.util.function.Supplier;

/** Owned by one audio thread. Paused playback is still active. */
public interface AudioOutput extends AutoCloseable {
    void play(short[] monoPcm, int rate);
    /** Prime or refill a bounded mono stream. Consume each supplied chunk before requesting the next. */
    void stream(Supplier<short[]> next, int rate);
    boolean playing();
    void gain(float value);
    void pause(boolean paused);
    @Override void close();
}
