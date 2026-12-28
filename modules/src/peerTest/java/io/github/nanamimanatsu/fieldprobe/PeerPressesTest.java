package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.motion.Carry;
import io.github.nanamimanatsu.mceft.motion.MotionBody;
import io.github.nanamimanatsu.mceft.motion.MotionInput;
import io.github.nanamimanatsu.mceft.motion.MotionInput.Space;
import io.github.nanamimanatsu.mceft.motion.MotionMailbox;
import io.github.nanamimanatsu.mceft.motion.Traversal;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.*;
import static io.github.nanamimanatsu.mceft.motion.MotionInput.Phase.*;
import static org.junit.jupiter.api.Assertions.*;

class PeerPressesTest {
    private static final UUID TOKEN = new UUID(0, 9);
    private static final Space DOWN1 = new Space(1, DOWN, 0);
    private static final Space UP1 = new Space(1, UP, 5);
    private final PeerPresses presses = new PeerPresses();
    private final MotionMailbox box = new MotionMailbox(90);

    private static MotionInput keys(Space... edges) {
        return new MotionInput(0, 0, 0, false, List.of(), List.of(edges));
    }

    private static Intent packet(MotionInput keys) {
        return new Intent(TOKEN, Cue.CLOSED, 42, keys, 90, 0, Op.SAMPLE, 0);
    }

    private static MotionInput wire(MotionInput input) {
        var b = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var intent = packet(input);
            Intent.CODEC.encode(b, intent);
            var result = Intent.CODEC.decode(b);
            assertEquals(intent, result);
            assertEquals(0, b.readableBytes());
            return result.input();
        } finally { b.release(); }
    }

    private MotionInput take(long time, MotionInput... inputs) {
        for (var input : inputs) box.offer(wire(input), 90, -5);
        var sample = presses.sample(box.take(), time);
        assertEquals(90, sample.yaw());
        assertEquals(-5, sample.pitch());
        return sample.keys();
    }

    @Test void sameTickTapSurvivesCoalescingExactlyOnce() {
        assertEquals(keys(DOWN1, UP1), take(500, keys(DOWN1), keys(UP1)));
        assertEquals(MotionInput.IDLE, take(550, keys(DOWN1, UP1), keys(UP1)));
        assertEquals(MotionInput.IDLE, take(600));
    }

    @Test void shortPressBoundaryComesFromBothClocks() {
        for (int elapsed : new int[]{590, 600, 610}) {
            for (boolean clientLonger : new boolean[]{true, false}) {
                var route = new PeerPresses();
                var carry = new Carry(1081, 0, 10);
                var body = new MotionBody(carry, 60);
                var action = new Traversal();
                var down = route.sample(new MotionMailbox.Sample(wire(keys(DOWN1)), 0, 0), 1000);
                action.advance(down.keys(), body, carry, Traversal.Health.NORMAL, true, 0, null);
                var raw = wire(keys(new Space(1, UP, clientLonger ? elapsed : 10)));
                var up = route.sample(new MotionMailbox.Sample(raw, 0, 0), clientLonger ? 1010 : 1000 + elapsed);
                action.advance(up.keys(), body, carry, Traversal.Health.NORMAL, true, 0, null);
                assertEquals(elapsed <= 600 ? Traversal.Phase.WINDUP : Traversal.Phase.FREE, action.state().phase());
                assertEquals(elapsed <= 600 ? Traversal.Reject.NONE : Traversal.Reject.LONG_PRESS, action.state().reject());
                assertEquals(60, body.stamina());
            }
        }
    }

    @Test void staleOrOutOfOrderReleasesAreNotPresses() {
        assertEquals(MotionInput.IDLE, take(100, keys(UP1)));
        assertEquals(MotionInput.IDLE, take(150, keys(DOWN1, UP1)));
        var next = new Space(7, DOWN, 0);
        assertEquals(keys(next), take(200, keys(next, DOWN1, UP1)));
        assertEquals(MotionInput.IDLE, take(700, keys(next)));
        assertEquals(keys(new Space(7, UP, 601)), take(950, keys(new Space(7, UP, 0))));
    }

    @Test void openingAndClosingWithinOneTickIsStillABarrier() {
        assertEquals(keys(DOWN1), take(0, keys(DOWN1)));
        assertEquals(MotionInput.STOP, take(50, keys(UP1), MotionInput.STOP, keys(UP1)));
        assertEquals(MotionInput.IDLE, take(100));
        assertEquals(MotionInput.IDLE, take(150, keys(DOWN1, UP1)));
    }

    @Test void inputSilenceAndNewSubscriptionCannotResurrectAPress() {
        take(0, keys(DOWN1));
        // The first read at t=0 also counts toward the five-sample lease.
        for (int i = 1; i < 5; i++) assertEquals(MotionInput.IDLE, take(i * 50));
        assertEquals(MotionInput.STOP, take(250));
        assertEquals(MotionInput.IDLE, take(350, keys(UP1)));
        var other = new PeerPresses();
        assertEquals(keys(DOWN1), other.sample(new MotionMailbox.Sample(keys(DOWN1), 0, 0), 350).keys());
        assertEquals(MotionInput.IDLE, new PeerPresses().sample(new MotionMailbox.Sample(keys(UP1), 0, 0), 400).keys());
    }

    @Test void replacementCanRestartNumberingButCannotRefundOrReplayTakeoff() {
        var carry = new Carry(1081, 0, 10);
        var body = new MotionBody(carry, 60);
        var action = new Traversal();
        var held = keys(new Space(22, DOWN, 0));
        var release = keys(new Space(22, UP, 40));
        action.advance(held, body, carry, Traversal.Health.NORMAL, true, 0, null);
        action.resetInput();
        action.advance(release, body, carry, Traversal.Health.NORMAL, true, 0, null);
        assertEquals(0, action.state().prepared());
        action.advance(keys(DOWN1, UP1), body, carry, Traversal.Health.NORMAL, true, 0, null);
        assertEquals(Traversal.Phase.WINDUP, action.state().phase());
        action.resetInput();
        assertEquals(Traversal.Phase.FREE, action.state().phase());
        assertEquals(1, action.state().interrupted());
        assertEquals(60, body.stamina());
        action.advance(keys(DOWN1, UP1), body, carry, Traversal.Health.NORMAL, true, 2, null);
        assertEquals(Traversal.Phase.JUMP, action.state().phase());
        var airborne = action.state();
        action.resetInput();
        assertEquals(airborne, action.state());
        assertEquals(60 - carry.jumpCost(false), body.stamina());
        action.contact(false, false, false, Traversal.Health.NORMAL);
        action.contact(true, false, false, Traversal.Health.NORMAL);
        action.resetInput();
        assertEquals(8, action.state().slowTicks());
        assertEquals(1, action.state().landings());
    }

    @Test void cancelAndOverflowDropThePendingAction() {
        var cancel = new Space(1, CANCEL, 0);
        assertEquals(keys(DOWN1, cancel), take(0, keys(DOWN1, cancel, UP1)));
        var down = new Space(2, DOWN, 0);
        assertEquals(keys(down), take(50, keys(down)));
        for (int i = 0; i < 33; i++) box.offer(keys(down), 0, 0);
        assertTrue(presses.sample(box.take(), 100).keys().blocked());
        assertEquals(MotionInput.IDLE, take(150, keys(new Space(2, UP, 0))));
    }

    @Test void noInternalJumpOrNinthEdgeAndNoUnboundedTime() {
        assertThrows(IllegalArgumentException.class,
                () -> packet(new MotionInput(0, 0, false, List.of(MotionInput.Action.JUMP))));
        assertThrows(IllegalArgumentException.class, () -> packet(new MotionInput(0, 0, 0, false,
                Collections.nCopies(7, MotionInput.Action.RIGHT), List.of(DOWN1, UP1))));
        assertEquals(keys(new Space(1, UP, 601)), wire(keys(new Space(1, UP, Long.MAX_VALUE))));
        assertEquals(keys(DOWN1, new Space(1, CANCEL, 0)), wire(keys(DOWN1, new Space(1, CANCEL, 55))));
    }

    @Test void rejectMalformedLengthsAndDurationsBeforeAllocation() {
        for (int n : new int[]{-1, 9, Integer.MAX_VALUE}) {
            var b = prefix();
            try {
                b.writeVarInt(n);
                assertThrows(IllegalArgumentException.class, () -> Intent.CODEC.decode(b));
            } finally { b.release(); }
        }
        for (int time : new int[]{-1, 602, Integer.MAX_VALUE}) {
            var b = prefix();
            try {
                b.writeVarInt(1);
                b.writeVarLong(2);
                b.writeEnum(UP);
                b.writeVarInt(time);
                assertThrows(IllegalArgumentException.class, () -> Intent.CODEC.decode(b));
            } finally { b.release(); }
        }
    }

    private static FriendlyByteBuf prefix() {
        var b = new FriendlyByteBuf(Unpooled.buffer());
        b.writeUUID(TOKEN);
        b.writeEnum(Cue.CLOSED);
        b.writeVarLong(1);
        b.writeZero(4);
        b.writeVarInt(0);
        return b;
    }
}
