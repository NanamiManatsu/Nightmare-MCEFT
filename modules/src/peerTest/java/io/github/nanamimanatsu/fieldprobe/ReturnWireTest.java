package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.domain.*;
import io.github.nanamimanatsu.mceft.storage.Insurance.Trader;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.Stream;

import static io.github.nanamimanatsu.fieldprobe.ReturnWire.*;
import static org.junit.jupiter.api.Assertions.*;

class ReturnWireTest {
    static final UUID TICKET = UUID.randomUUID(), BATCH = UUID.randomUUID(), CELL = UUID.randomUUID();
    static final ItemTemplate TEMPLATE = new ItemTemplate("mceft:cell", 1, new Size(1,2),
            100, 1, true, new Layout(Map.of(), Set.of()));
    static final Piece ITEM = new Piece(CELL, TEMPLATE, 1, 72, 0, 0);
    static final Letter LETTER = new Letter(BATCH, Trader.JAEGER, 5, 86405, 0, 0, List.of(ITEM));
    static final Offer OFFER = new Offer(UUID.randomUUID(), 0, 1);

    private static <T> void copy(StreamCodec<FriendlyByteBuf, T> codec, T value) {
        var b = new FriendlyByteBuf(Unpooled.buffer());
        try {
            codec.encode(b, value);
            assertEquals(value, codec.decode(b));
            assertEquals(0, b.readableBytes());
        } finally { b.release(); }
    }

    @Test void onlyPreviewCarriesASelectionAndConfirmationCannotReplaceIt() {
        for (var op : Op.values()) {
            boolean ref = op != Op.BROWSE && op != Op.CLOSE;
            var items = op == Op.PREVIEW ? Stream.generate(UUID::randomUUID).limit(128).toList() : List.<UUID>of();
            copy(Input.CODEC, new Input(TICKET, 1, op, op == Op.BROWSE ? 2 : 0, ref ? BATCH : null, items));
            assertThrows(IllegalArgumentException.class,
                    () -> new Input(TICKET, 1, op, 0, ref ? null : BATCH, items));
        }
        assertThrows(IllegalArgumentException.class, () -> new Input(TICKET,1,Op.PREVIEW,0,BATCH,List.of(CELL,CELL)));
        assertThrows(IllegalArgumentException.class, () -> new Input(TICKET,1,Op.PREVIEW,0,BATCH,List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Input(TICKET,1,Op.CONFIRM,0,BATCH,List.of(CELL)));
        assertThrows(IllegalArgumentException.class, () -> new Input(TICKET,0,Op.BROWSE,0,null,List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Input(TICKET,1,Op.BROWSE,-1,null,List.of()));
    }

    @Test void invalidCountsAreRejectedBeforeAllocatingItems() {
        for (int n : new int[]{-1,0,129,Integer.MAX_VALUE}) {
            var b = new FriendlyByteBuf(Unpooled.buffer());
            try {
                b.writeUUID(TICKET);
                b.writeVarInt(1);
                b.writeEnum(Op.PREVIEW);
                b.writeUUID(BATCH);
                b.writeVarInt(n);
                assertThrows(IllegalArgumentException.class, () -> Input.CODEC.decode(b));
            } finally { b.release(); }
        }
    }

    @Test void aPageCanOnlyAdvanceOnceOnTheSameConnection() {
        var first = new Page(TICKET,0,5,0,1,LETTER,null,0,null,false);
        var next = new Page(TICKET,1,86404,0,1,LETTER,OFFER,0,null,false);
        var expired = new Letter(BATCH,Trader.JAEGER,5,86405,0,1,List.of());
        var last = new Page(TICKET,2,86405,0,1,expired,null,0,null,true);
        for (var page : List.of(first,next,last)) copy(Page.CODEC, page);
        assertTrue(first.follows(null));
        assertTrue(next.follows(first));
        assertTrue(last.follows(next));
        assertFalse(next.follows(null));
        assertFalse(last.follows(first));
        assertFalse(next.follows(next));
        assertFalse(new Page(BATCH,1,5,0,1,LETTER,null,0,null,false).follows(first));
        assertFalse(new Page(TICKET,3,86406,0,1,expired,null,0,null,false).follows(last));
    }

    @Test void rejectDuplicateOriginalsOverstatedOffersAndExpiredLivePieces() {
        assertThrows(IllegalArgumentException.class,
                () -> new Letter(BATCH,Trader.JAEGER,5,86405,0,0,List.of(ITEM,ITEM)));
        assertThrows(IllegalArgumentException.class,
                () -> new Letter(BATCH,Trader.JAEGER,5,86406,0,0,List.of(ITEM)));
        assertThrows(IllegalArgumentException.class,
                () -> new Page(TICKET,1,86405,0,1,LETTER,null,0,null,false));
        assertThrows(IllegalArgumentException.class,
                () -> new Page(TICKET,1,7,0,1,LETTER,new Offer(CELL,1,1),0,null,false));
        assertThrows(IllegalArgumentException.class,
                () -> new Page(TICKET,1,7,0,0,null,OFFER,0,null,false));
        copy(Page.CODEC, new Page(TICKET,0,7,0,0,null,null,0,null,false));
    }
}
