package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.motion.MotionInput;
import io.github.nanamimanatsu.mceft.motion.MotionMailbox;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.*;
import static io.github.nanamimanatsu.mceft.motion.MotionInput.*;
import static org.junit.jupiter.api.Assertions.*;

class ManualFramesTest {
    @Test void noButtonsStillSendHeldAndBlockedStates() {
        for (var sample : List.of(IDLE, STOP, new MotionInput(1, 0, -1, false, List.of())))
            assertEquals(List.of(sample), ManualFrames.split(sample));
    }

    @Test void earlyChangesOnlyReplaceDirectionAndCannotEvadeInterruption() {
        var inbox = new MotionMailbox(0);
        var step = new MotionInput(1, 0, false, List.of(Action.CROUCH));
        var back = new MotionInput(-1, 0, false, List.of());
        inbox.offer(step, 0, 0);
        inbox.offer(IDLE, 0, 0);
        inbox.offer(back, 1, 0);
        assertEquals(new MotionInput(-1, 0, false, List.of(Action.CROUCH)), inbox.take().keys());
        assertEquals(back, inbox.take().keys());
        inbox.offer(step, 0, 0);
        inbox.offer(STOP, 0, 0);
        inbox.offer(back, 0, 0);
        assertEquals(STOP, inbox.take().keys());
        assertEquals(back, inbox.take().keys());
    }

    @Test void wheelBurstKeepsBothSpaceEdgesAcrossPacketBoundaries() {
        for (int count = 0; count <= 32; count++) {
            var space = IntStream.range(0, 32).mapToObj(i -> new Space(i / 2 + 1,
                    i % 2 == 0 ? Phase.DOWN : Phase.UP, i % 2 * 44L)).toList();
            var sample = new MotionInput(1, 0, -1, false, Collections.nCopies(count, Action.LOWER), space);
            var mailbox = new MotionMailbox(0);
            long serial = 0;
            for (var part : ManualFrames.split(sample)) {
                var packet = new Intent(new UUID(0, 1), Cue.CROSS, ++serial, part, 112, -90, Op.SAMPLE, 0);
                mailbox.offer(packet.input(), packet.yaw(), packet.pitch());
            }
            assertEquals((count + 39) / 8, serial);
            assertEquals(new MotionMailbox.Sample(sample, 112, -90), mailbox.take());
            assertEquals(sample.held(), mailbox.take().keys());
        }
    }
}
