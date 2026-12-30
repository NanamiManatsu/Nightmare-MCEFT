package io.github.nanamimanatsu.fieldprobe;


import io.github.nanamimanatsu.mceft.domain.Parent.ItemId;
import io.github.nanamimanatsu.mceft.domain.Placement;
import io.github.nanamimanatsu.mceft.storage.Loot.Rearrange;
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

    @Test void gridMoveHasOnlyTheBoundTokenRevisionAndOneTypedPlacement() {
        for (var rotation : Placement.Rotation.values()) {
            var target = new Placement.Grid("side", 0, 1, rotation);
            roundTrip(GridMove.CODEC, new GridMove(TOKEN,
                    new Rearrange(4, new ItemId(OTHER), new ItemId(UUID.randomUUID()), target)));
            assertThrows(IllegalArgumentException.class, () -> new Rearrange(0,
                    new ItemId(OTHER), new ItemId(TOKEN), target));
        }
    }

    @Test void blankPartitionNegativePositionOrOversizedNameCannotStartARequest() {
        for (String grid : List.of(" ", "a".repeat(65), "side")) {
            var b = new FriendlyByteBuf(Unpooled.buffer());
            try {
                b.writeUUID(TOKEN);
                b.writeVarLong(2);
                b.writeUUID(OTHER);
                b.writeUUID(UUID.randomUUID());
                b.writeUtf(grid);
                b.writeVarInt(grid.equals("side") ? -1 : 0);
                b.writeVarInt(0);
                b.writeEnum(Placement.Rotation.NORMAL);
                assertThrows(RuntimeException.class, () -> GridMove.CODEC.decode(b));
            } finally { b.release(); }
        }
    }

    @Test void ownerJumpStageStaysInTheExistingTwoFlagBytes() {
        var b = new FriendlyByteBuf(Unpooled.buffer());
        try {
            for (var stage : JumpStage.values()) {
                for (boolean sprint : new boolean[]{false, true}) {
                    var gauges = new Gauges(115, 80, 80, 1, false, sprint, stage);
                    b.clear();
                    gauges.write(b);
                    assertEquals(18, b.readableBytes());
                    assertEquals(gauges, Gauges.read(b));
                }
            }
            for (int offset : new int[]{16, 17}) {
                b.clear();
                Gauges.NONE.write(b);
                b.setByte(offset, offset == 16 ? 4 : JumpStage.values().length);
                assertThrows(IllegalArgumentException.class, () -> Gauges.read(b));
            }
            assertThrows(IllegalArgumentException.class, () -> new Gauges(0, 0, 0, 0, false, false, JumpStage.AIR));
            assertThrows(IllegalArgumentException.class, () -> new Gauges(115, 80, 80, 1, true, false, JumpStage.WINDUP));
        } finally { b.release(); }
    }

    @Test void bodyRestCannotExceedItsOwnCapacityOrBorrowTheHandLimit() {
        var gauges = new Gauges(75, 60, 80, .5f, false, false);
        for (float value : new float[]{Float.NaN, Float.POSITIVE_INFINITY, -1, 76}) {
            assertThrows(IllegalArgumentException.class, () -> new Update(TOKEN, Cue.ENTER, 0,
                    0, 64, 0, 0, 0, 1, 0, value, 0, -1, 1, false, false,
                    -1, Posture.NONE, CarriedNavigation.EMPTY, gauges));
        }
    }

    @Test void onlyOwnViewWithHiddenChargeAndExit() {
        roundTrip(Update.CODEC, new Update(TOKEN, Cue.REVEAL, 3050, 5.6, 64, 7.5, -90, -5, 1,
                -.5f, 81, 0, -1, 1, true, false, -1, Posture.NONE, CarriedNavigation.EMPTY, new Gauges(126.5f, 72.5f, 80, .5f, false, false)));
        roundTrip(Update.CODEC, new Update(TOKEN, Cue.CROSS, 13650, 12.5, 64, 7.5, -90, 0,
                0, 0, 75, 930, 72, 1, true, true, 1230, new Posture(357, .375f, false), new CarriedNavigation(CarriedNavigation.Chart.DEPOT, 4),
                new Gauges(115, 0, 80, 1, false, true)));
        roundTrip(Update.CODEC, Update.lobby(TOKEN, Cue.HOME));
    }

    @Test void observerUsesOnlyCurrentTrackingContext() {
        var bind = new Bind(OTHER, TOKEN, OTHER, OTHER, "mceft_fields:west");
        var expired = new Bind(OTHER, OTHER, OTHER, OTHER, bind.dimension());
        var update = new Update(TOKEN, Cue.CLOSED, 500, 1, 64, 7.5, -90, 0, 1,
                0, 60, 930, 72, 1, false, false, -1, new Posture(12, .5f, false), CarriedNavigation.EMPTY, new Gauges(115, 90, 90, 0, false, false));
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
                    0, 0, 1, 0, 60, 0, -1, 1, true, false, -1, new Posture(1, 1, true), CarriedNavigation.EMPTY, new Gauges(126.5f, 72.5f, 80, .5f, false, false)));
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
                // The chart and signed slot precede four floats and two movement bytes.
                int end = bytes.writerIndex() - 4 * Float.BYTES - 2;
                bytes.setByte(end - offset, offset == 1 ? 1 : 127);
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
