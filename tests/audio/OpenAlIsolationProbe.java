import java.nio.IntBuffer;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.lwjgl.openal.AL;
import org.lwjgl.openal.ALC;
import org.lwjgl.openal.ALCapabilities;

import static org.lwjgl.openal.AL10.*;
import static org.lwjgl.openal.ALC10.*;
import static org.lwjgl.openal.EXTThreadLocalContext.*;
import static org.lwjgl.openal.EnumerateAllExt.ALC_ALL_DEVICES_SPECIFIER;

/** Run in a fresh JVM only. The process context represents the host game. */
public final class OpenAlIsolationProbe {
    private static void require(boolean ok, String step) {
        if (!ok) throw new IllegalStateException(step);
    }

    private record Session(long device, long context, ALCapabilities caps, int source, float gain) {
        void verify() {
            require(alcGetCurrentContext() == context, "wrong current context");
            require(AL.getCapabilities() == caps, "wrong AL capabilities");
            require(alGetListenerf(AL_GAIN) == gain, "listener gain changed");
            require(alGetSourcei(source, AL_SOURCE_STATE) == AL_PLAYING, "silent source stopped");
            require(alGetError() == AL_NO_ERROR, "AL error");
        }
    }

    @FunctionalInterface
    private interface Check {
        void run(Session session) throws Exception;
    }

    private static void withOutput(Session host, Check check) throws Exception {
        boolean local = host != null;
        long device = alcOpenDevice((String) null);
        require(device != 0, "default output unavailable");
        try {
            var alc = ALC.createCapabilities(device);
            require(alc.ALC_EXT_thread_local_context, "missing thread-local context extension");
            require(alcGetThreadContext() == 0, "thread already bound");
            if (local) {
                require(device != host.device, "shared device handle");
                require(alc.ALC_ENUMERATE_ALL_EXT, "cannot compare output endpoint names");
                String output = alcGetString(device, ALC_ALL_DEVICES_SPECIFIER);
                require(output != null && !output.isBlank()
                        && output.equals(alcGetString(host.device, ALC_ALL_DEVICES_SPECIFIER)),
                        "default output endpoint changed");
            }
            long context = alcCreateContext(device, (IntBuffer) null);
            require(context != 0, "context creation failed");
            try {
                require(local ? alcSetThreadContext(context) : alcMakeContextCurrent(context), "binding failed");
                try {
                    require(alcGetThreadContext() == (local ? context : 0L), "unexpected thread binding");
                    require(!local || context != host.context, "shared context");
                    var caps = AL.createCapabilities(alc);
                    float gain = local ? 0.25f : 0.75f;
                    alListenerf(AL_GAIN, gain);
                    int buffer = alGenBuffers();
                    int source = alGenSources();
                    try {
                        alBufferData(buffer, AL_FORMAT_MONO16, new short[4800], 48000);
                        alSourcei(source, AL_BUFFER, buffer);
                        alSourcei(source, AL_LOOPING, AL_TRUE);
                        alSourcePlay(source);
                        var session = new Session(device, context, caps, source, gain);
                        session.verify();
                        check.run(session);
                        session.verify();
                    } finally {
                        alSourceStop(source);
                        alDeleteSources(source);
                        alDeleteBuffers(buffer);
                    }
                    require(alGetError() == AL_NO_ERROR, "release failed");
                } finally {
                    if (local) {
                        AL.setCurrentThread(null);
                        require(alcSetThreadContext(0), "thread detach failed");
                    } else {
                        AL.setCurrentProcess(null);
                        require(alcMakeContextCurrent(0), "host detach failed");
                    }
                }
            } finally {
                alcDestroyContext(context);
            }
        } finally {
            require(alcCloseDevice(device), "output close failed");
        }
    }

    public static void main(String[] args) throws Exception {
        require(alcGetCurrentContext() == 0, "run only in an isolated JVM");
        withOutput(null, host -> {
            try (var worker = Executors.newSingleThreadExecutor();
                 var observer = Executors.newSingleThreadExecutor()) {
                for (int cycle = 1; cycle <= 3; cycle++) {
                    worker.submit(() -> {
                        withOutput(host, audio -> {
                            alSourcePause(audio.source);
                            require(alGetSourcei(audio.source, AL_SOURCE_STATE) == AL_PAUSED, "pause failed");
                            // The observer has no local binding and must still see the process context.
                            observer.submit(host::verify).get(5, TimeUnit.SECONDS);
                            alSourcePlay(audio.source);
                        });
                        require(alcGetThreadContext() == 0, "thread binding leaked");
                        host.verify();
                        return null;
                    }).get(15, TimeUnit.SECONDS);
                    host.verify();
                    System.out.println("Cycle " + cycle + " OK");
                }
            }
        });
        require(alcGetCurrentContext() == 0, "host binding leaked");
        System.out.println("PASS silent OpenAL context isolation");
    }
}
