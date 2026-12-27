package io.github.nanamimanatsu.fieldprobe;


import io.github.nanamimanatsu.mceft.motion.MotionInput;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.*;
import static io.github.nanamimanatsu.mceft.motion.MotionInput.Action.*;
import static org.junit.jupiter.api.Assertions.*;

class PeerProtocolTest {
    private static final UUID TOKEN = new UUID(0, 1);
    private static final UUID OTHER = new UUID(0, 2);

    private static <M> void roundTrip(StreamCodec<FriendlyByteBuf, M> codec, M message) {
        var bytes = new FriendlyByteBuf(Unpooled.buffer());
        try {
            codec.encode(bytes, message);
            assertEquals(message, codec.decode(bytes));
            assertEquals(0, bytes.readableBytes());
        } finally { bytes.release(); }
    }

    @Test void onlyOwnViewWithHiddenChargeAndExit() {
        roundTrip(Update.CODEC, new Update(TOKEN, Cue.REVEAL, 3050, 5.6, 64, 7.5, -90, -5, 1,
                -.5f, 81, 0, -1, 1, true, false, -1, Posture.NONE, CarriedNavigation.EMPTY));
        roundTrip(Update.CODEC, new Update(TOKEN, Cue.CROSS, 13650, 12.5, 64, 7.5, -90, 0,
                0, 0, 75, 930, 72, 1, true, true, 1230, new Posture(357, .375f, false), new CarriedNavigation(CarriedNavigation.Chart.DEPOT, 4)));
        roundTrip(Update.CODEC, Update.lobby(TOKEN, Cue.HOME));
    }

    @Test void observerUsesOnlyCurrentTrackingContext() {
        var bind = new Bind(OTHER, TOKEN, OTHER, OTHER, "mceft_fields:west");
        var expired = new Bind(OTHER, OTHER, OTHER, OTHER, bind.dimension());
        var update = new Update(TOKEN, Cue.CLOSED, 500, 1, 64, 7.5, -90, 0, 1,
                0, 60, 930, 72, 1, false, false, -1, new Posture(12, .5f, false), CarriedNavigation.EMPTY);
        assertTrue(update.current(bind, 500));
        assertFalse(update.current(bind, 550));
        assertFalse(update.current(null, 0));
        assertFalse(update.current(expired, 0));
        assertTrue(update.visibleTo(bind, bind.dimension(), 24));
        assertFalse(update.visibleTo(expired, bind.dimension(), 24));
        assertFalse(update.visibleTo(bind, "mceft_fields:east", 24));
        assertFalse(update.visibleTo(bind, bind.dimension(), 12));
        assertFalse(Update.lobby(TOKEN, Cue.HOME).visibleTo(bind, bind.dimension(), 24));
    }

    @Test void onlyTwoSeatFieldUpdatesCanDescribeAnotherBody() {
        for (var cue : new Cue[] { Cue.LOBBY, Cue.HOME, Cue.DONE, Cue.RETURN, Cue.HOST, Cue.BACK, Cue.RESUME }) {
            assertThrows(IllegalArgumentException.class, () -> new Update(TOKEN, cue, 50, 0, 64, 0,
                    0, 0, 1, 0, 60, 0, -1, 1, true, false, -1, new Posture(1, 1, true), CarriedNavigation.EMPTY));
        }
    }

    @Test void postureExtensionIsBoundedAndContainsNoOtherPlayerData() {
        var bytes = new FriendlyByteBuf(Unpooled.buffer());
        try {
            Posture.NONE.write(bytes);
            assertEquals(1, bytes.readableBytes());
            assertEquals(Posture.NONE, Posture.read(bytes));
            var low = new Posture(9, 0, true);
            low.write(bytes);
            assertEquals(6, bytes.readableBytes());
            assertEquals(low, Posture.read(bytes));
            for (float bad : new float[]{ -.1f, 1.01f, Float.NaN, Float.POSITIVE_INFINITY }) {
                bytes.clear();
                bytes.writeVarInt(12).writeFloat(bad).writeBoolean(false);
                assertThrows(IllegalArgumentException.class, () -> Posture.read(bytes));
            }
            assertThrows(IllegalArgumentException.class, () -> new Posture(-1, 0, false));
            assertThrows(IllegalArgumentException.class, () -> new Posture(0, 0, true));
            bytes.clear();
            bytes.writeVarInt(12).writeFloat(1);
            assertThrows(IndexOutOfBoundsException.class, () -> Posture.read(bytes));
        } finally { bytes.release(); }
    }

    @Test void malformedNavigationMustNotGrantAccess() {
        for (int offset : new int[]{1, 2}) {
            var bytes = new FriendlyByteBuf(Unpooled.buffer());
            try {
                Update.CODEC.encode(bytes, Update.lobby(TOKEN, Cue.HOME));
                // Last two bytes are the single-byte chart enum and the signed slot.
                bytes.setByte(bytes.writerIndex() - offset, offset == 1 ? 1 : 127);
                if (offset == 1) assertThrows(IllegalArgumentException.class, () -> Update.CODEC.decode(bytes));
                else assertThrows(IndexOutOfBoundsException.class, () -> Update.CODEC.decode(bytes));
            } finally { bytes.release(); }
        }
    }

    @Test void newActorAndFreshConnectionAreIndependent() {
        roundTrip(Bind.CODEC, new Bind(OTHER, TOKEN, new UUID(0, 3), new UUID(0, 4), "mceft_fields:west"));
    }

    @Test void movesAndOperationsKeepTheirOwnSequenceAndRevision() {
        for (var op : Op.values()) {
            var keys = new MotionInput(-1, 0, 1, false, List.of(CROUCH, LEFT));
            roundTrip(Intent.CODEC, new Intent(TOKEN, Cue.APPROACH, 201, keys, -90, 23, op, 321));
            roundTrip(Intent.CODEC, new Intent(OTHER, Cue.TAKE, 1, MotionInput.STOP, 0, 0, op, 1));
        }
    }

    @Test void nonFiniteOrImpossibleInputsNeverReachSimulation() {
        for (var yaw : new float[]{Float.NaN, Float.POSITIVE_INFINITY, -361})
            assertThrows(IllegalArgumentException.class, () ->
                    new Intent(TOKEN, Cue.CLOSED, 1, MotionInput.IDLE, yaw, 0, Op.OPEN, 0));
        assertThrows(IllegalArgumentException.class, () ->
                new Intent(TOKEN, Cue.CLOSED, 1, MotionInput.IDLE, 1, -91, Op.SAMPLE, 0));
        assertThrows(IllegalArgumentException.class, () ->
                new Intent(TOKEN, Cue.CROSS, 0, MotionInput.IDLE, 1, 0, Op.SAMPLE, 0));
        assertThrows(IllegalArgumentException.class, () ->
                new Intent(TOKEN, Cue.TAKE, 2, MotionInput.STOP, 0, 0, Op.TAKE, -1));
    }

    @Test void boundedActionLengthCheckedBeforeAllocation() {
        for (int size : new int[]{-1, 9, Integer.MAX_VALUE}) {
            var b = new FriendlyByteBuf(Unpooled.buffer());
            try {
                b.writeUUID(TOKEN);
                b.writeEnum(Cue.APPROACH);
                b.writeVarLong(17);
                b.writeZero(4);
                b.writeVarInt(size);
                assertThrows(IllegalArgumentException.class, () -> Intent.CODEC.decode(b));
            } finally { b.release(); }
        }
    }
}
