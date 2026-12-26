package io.github.nanamimanatsu.mceft;

import net.minecraft.sounds.SoundSource;
import org.junit.jupiter.api.Test;

import static io.github.nanamimanatsu.mceft.AudioPreviewCommands.muteHint;
import static org.junit.jupiter.api.Assertions.*;

class AudioPreviewCommandsTest {
    @Test void explainTheMutedControlsOnlyWhenThePreviewWouldBeSilent() {
        assertTrue(muteHint(0, 1, SoundSource.PLAYERS).contains("主音量"));
        assertTrue(muteHint(1, 0, SoundSource.PLAYERS).contains("玩家"));
        assertTrue(muteHint(1, 0, SoundSource.WEATHER).contains("天气"));
        assertTrue(muteHint(0, 0, SoundSource.WEATHER).contains("主音量和天气"));
        assertTrue(muteHint(.1f, .2f, SoundSource.WEATHER).isEmpty());
    }
}
