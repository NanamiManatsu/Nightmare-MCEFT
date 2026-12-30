package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.domain.*;
import io.github.nanamimanatsu.mceft.storage.Scav;
import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.stream.Stream;

import static io.github.nanamimanatsu.fieldprobe.TransferWire.*;
import static io.github.nanamimanatsu.mceft.storage.Scav.Action.*;
import static org.junit.jupiter.api.Assertions.*;

class TransferWireTest {
    private static final UUID TICKET = UUID.randomUUID(), REQUEST = UUID.randomUUID(), BAG = UUID.randomUUID();
    private static final Size GRID = new Size(2, 3);
    private static final ItemTemplate ITEM = new ItemTemplate("mceft:test", 1, new Size(1, 1),
            100, 1, true, new Layout(Map.of("main",GRID),Set.of()));

    private static <T> void copy(StreamCodec<FriendlyByteBuf,T> codec, T value) {
        var bytes = new FriendlyByteBuf(Unpooled.buffer());
        try {
            codec.encode(bytes,value);
            assertEquals(value,codec.decode(bytes));
            assertEquals(0,bytes.readableBytes());
        } finally { bytes.release(); }
    }

    @Test void inputsCarryChoicesOnlyAndBindToTheHostsActor() {
        UUID actor = UUID.randomUUID();
        for (var action:Scav.Action.values()) {
            List<UUID> selection = action.whole() ? List.of() : List.of(BAG);
            var input = new Request(TICKET,1,0,Op.CHANGE,REQUEST,action,selection,null);
            copy(Request.CODEC,input);
            assertEquals(actor,input.command(actor).actor());
            if (action.irreversible()) {
                var confirm = input.repeat(2,UUID.randomUUID());
                copy(Request.CODEC,confirm);
                assertEquals(input.command(actor),confirm.command(actor));
                assertNotEquals(input.command(actor),confirm.command(UUID.randomUUID()));
            }
        }
        for (var op:List.of(Op.CANCEL,Op.COLLECT,Op.FINISH))
            copy(Request.CODEC,new Request(TICKET,2,3,op,null,null,List.of(),op==Op.CANCEL ? BAG : null));
    }

    @Test void inputShapesAndCountsAreCheckedBeforeReadingTheSelection() {
        for (int invalid:List.of(-1,129,Integer.MAX_VALUE)) {
            var b = new FriendlyByteBuf(Unpooled.buffer());
            try {
                b.writeUUID(TICKET);
                b.writeVarInt(1);
                b.writeVarLong(0);
                b.writeEnum(Op.CHANGE);
                b.writeUUID(REQUEST);
                b.writeEnum(TRANSFER);
                b.writeVarInt(invalid);
                assertThrows(IllegalArgumentException.class,() -> Request.CODEC.decode(b));
            } finally { b.release(); }
        }
        copy(Request.CODEC,new Request(TICKET,1,0,Op.CHANGE,REQUEST,TRANSFER,
                Stream.generate(UUID::randomUUID).limit(128).toList(),null));
        assertThrows(IllegalArgumentException.class,() -> new Request(TICKET,1,0,Op.CHANGE,REQUEST,TRANSFER,List.of(BAG,BAG),null));
        assertThrows(IllegalArgumentException.class,() -> new Request(TICKET,1,0,Op.CHANGE,REQUEST,TRANSFER,List.of(BAG),BAG));
        assertThrows(IllegalArgumentException.class,() -> new Request(TICKET,1,0,Op.CHANGE,REQUEST,SELL_REST,List.of(BAG),null));
        assertThrows(IllegalArgumentException.class,() -> new Request(TICKET,1,0,Op.CHANGE,REQUEST,DESTROY_TRAY,List.of(),null));
        assertThrows(IllegalArgumentException.class,() -> new Request(TICKET,1,0,Op.CANCEL,null,null,List.of(),null));
        assertThrows(IllegalArgumentException.class,() -> new Request(TICKET,1,0,Op.COLLECT,REQUEST,null,List.of(),null));
    }

    private static Entry item(UUID id,UUID parent) {
        return new Entry(id,ITEM,1,-1,parent,new Placement.Grid("main",0,0,Placement.Rotation.NORMAL),null,0,0);
    }

    private static Page view(UUID ticket, int serial,long revision,List<Entry> source,List<Entry> tray) {
        return new Page(ticket,serial,revision,GRID,source,tray,List.of(),null,null,0,false,false);
    }

    @Test void oldSessionOldRevisionAndOutOfSequenceViewsAreIgnored() {
        var items = List.of(item(BAG,null),item(REQUEST,BAG));
        var first = view(TICKET,0,1,items,List.of());
        var second = view(TICKET,1,2,List.of(),items);
        copy(Page.CODEC,first);
        copy(Page.CODEC,second);
        assertTrue(first.follows(null));
        assertTrue(second.follows(first));
        assertTrue(second.sorting());
        assertFalse(second.done());
        assertFalse(second.follows(null));
        assertFalse(second.follows(second));
        assertFalse(view(UUID.randomUUID(),1,2,List.of(),items).follows(first));
        assertFalse(view(TICKET,1,0,List.of(),items).follows(first));
        assertFalse(view(TICKET,2,1,List.of(),items).follows(first));
        var complete = new Page(TICKET,2,3,GRID,List.of(),List.of(),items,null,null,4,true,true);
        assertTrue(complete.done());
        assertTrue(complete.follows(second));
        assertFalse(view(TICKET,3,4,items,List.of()).follows(complete));
    }

    @Test void rejectSplitTreesCyclesAndDoubleOwnershipInTheDisplay() {
        var root = item(BAG,null);
        var child = item(REQUEST,BAG);
        assertThrows(IllegalArgumentException.class, () -> view(TICKET,0,0,List.of(root),List.of(root)));
        assertThrows(IllegalArgumentException.class, () -> view(TICKET,0,0,List.of(root),List.of(child)));
        assertThrows(IllegalArgumentException.class, () -> view(TICKET,0,0,List.of(item(BAG,REQUEST),child),List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Page(TICKET,0,0,GRID,List.of(),List.of(root),
                List.of(),null,null,1,false,false));
        assertThrows(IllegalArgumentException.class, () -> new Page(TICKET,0,0,GRID,List.of(),List.of(root),
                List.of(),null,null,0,false,true));
        assertThrows(IllegalArgumentException.class, () -> new Page(TICKET,0,0,GRID,List.of(),List.of(),
                List.of(root,item(REQUEST,null)),null,null,0,false,false));
    }
}
