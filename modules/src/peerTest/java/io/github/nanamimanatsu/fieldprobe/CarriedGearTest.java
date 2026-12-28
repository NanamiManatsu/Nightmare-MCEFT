package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.GearWeight;
import io.github.nanamimanatsu.mceft.domain.*;
import io.github.nanamimanatsu.mceft.domain.Parent.*;
import io.github.nanamimanatsu.mceft.storage.Admission.*;
import io.github.nanamimanatsu.mceft.storage.StashService;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CarriedGearTest {
    private static final UUID RAID = new UUID(0, 1), ACTOR = new UUID(0, 2), TOKEN = new UUID(0, 3);
    private static final RootId ROOT = new RootId(new UUID(2, 1)), GROUND = new RootId(new UUID(2, 2));
    private static final Receipt RECEIPT = new Receipt(new UUID(0, 4), RAID, ACTOR, ROOT, GROUND);
    private static final Layout EQUIPPED = new Layout(Map.of(), Set.of("bag", "rig", "secure"));
    private static final Layout STASH = new Layout(Map.of("main", new Size(10, 12)), EQUIPPED.slots());
    private static final ItemInstance PACK = new ItemInstance(new ItemId(new UUID(1, 1)),
            new ItemTemplate("mceft:canvas_pack", 1, new Size(2, 3), 750, 1, true,
                    new Layout(Map.of("main", new Size(4, 3)), Set.of())), 1, OptionalInt.empty(), 0);
    private static final ItemInstance CELL = new ItemInstance(new ItemId(new UUID(1, 2)),
            new ItemTemplate("mceft:cell", 1, new Size(1, 2), 180, 1, true, Layout.EMPTY),
            1, OptionalInt.of(72), 0);
    private static final Entry EQUIPMENT = slot(PACK, ROOT, "bag");
    private static final Entry CHILD = grid(CELL, PACK.id(), 1);

    private static Entry slot(ItemInstance item, Parent parent, String name) {
        return new Entry(item, new Placement(item.id(), parent, new Placement.Slot(name)), false);
    }

    private static Entry grid(ItemInstance item, Parent parent, int y) {
        return new Entry(item, new Placement(item.id(), parent,
                new Placement.Grid("main", 0, y, Placement.Rotation.NORMAL)), false);
    }

    private static InRaid raid(Entry... items) {
        return new InRaid(RECEIPT, new Stock(ROOT, 9, STASH, List.of(items)));
    }

    private static CarriedGear build(Entry... items) {
        return CarriedGear.from(raid(items), RAID, ACTOR, TOKEN);
    }

    @Test void childCanPrecedeItsEquippedParentWithoutExposingStash() {
        var message = build(CHILD, EQUIPMENT);
        var view = message.view();
        assertEquals(EQUIPPED, view.layout());
        assertEquals(930, GearWeight.grams(view.items()));
        assertEquals(72, view.items().getFirst().charge());
        assertEquals(TOKEN, view.session());
        assertEquals(9, view.version());
        var bytes = new FriendlyByteBuf(Unpooled.buffer());
        try {
            CarriedGear.CODEC.encode(bytes, message);
            assertEquals(message, CarriedGear.CODEC.decode(bytes));
            assertFalse(bytes.isReadable());
        } finally {
            bytes.release();
        }
        assertEquals(0, GearWeight.grams(build().view().items()));
    }

    @Test void receiptAndLiveSubscriptionAreSeparateChecks() {
        var stock = raid(EQUIPMENT);
        assertThrows(IllegalArgumentException.class, () -> CarriedGear.from(stock, TOKEN, ACTOR, TOKEN));
        assertThrows(IllegalArgumentException.class, () -> CarriedGear.from(stock, RAID, TOKEN, TOKEN));
        var wrong = new InRaid(RECEIPT, new Stock(GROUND, 9, EQUIPPED, List.of()));
        assertThrows(IllegalArgumentException.class, () -> CarriedGear.from(wrong, RAID, ACTOR, TOKEN));
        var bind = new PeerProtocol.Bind(ACTOR, TOKEN, ACTOR, RAID, "mceft_fields:west");
        var packet = build(EQUIPMENT);
        assertFalse(packet.accepts(null, null));
        assertFalse(CarriedGear.from(stock, RAID, ACTOR, ACTOR).accepts(bind, null));
        assertTrue(packet.accepts(bind, null));
        assertFalse(packet.accepts(bind, packet.view()));
        assertFalse(packet.accepts(bind, new StashService.View(TOKEN, 10, EQUIPPED, List.of())));
        assertTrue(packet.accepts(bind, new StashService.View(TOKEN, 8, EQUIPPED, List.of())));
    }

    @Test void rejectForeignRootsDetachedItemsAndInvalidSlots() {
        assertThrows(IllegalArgumentException.class, () -> build(slot(PACK, GROUND, "bag")));
        assertThrows(IllegalArgumentException.class, () -> build(slot(PACK, ROOT, "rig")));
        assertThrows(IllegalArgumentException.class, () -> build(grid(CELL, ROOT, 0)));
        assertThrows(IllegalArgumentException.class, () -> build(CHILD));
        assertThrows(IllegalArgumentException.class, () -> build(CHILD, grid(PACK, CELL.id(), 0)));
        assertThrows(IllegalArgumentException.class, () -> build(EQUIPMENT, CHILD, CHILD));
        assertThrows(IllegalArgumentException.class, () -> build(EQUIPMENT, grid(CELL, PACK.id(), 2)));
        assertThrows(IllegalArgumentException.class, () ->
                new CarriedGear(new StashService.View(TOKEN, 9, STASH, List.of())));
    }

    private static CarriedGear compass(ItemId id, long version) {
        var needle = new ItemInstance(id,new ItemTemplate("mceft:field_compass",1,
                new Size(1,1),100,1,false,Layout.EMPTY),1,OptionalInt.empty(),0);
        var stock = new Stock(ROOT,version,STASH,List.of(EQUIPMENT,grid(needle,PACK.id(),0),CHILD));
        return CarriedGear.from(new InRaid(RECEIPT, stock),RAID,ACTOR,TOKEN);
    }

    @Test void localShortcutRequiresTheCorrectCarriedInstanceAndCurrentPermission() {
        var bind = new PeerProtocol.Bind(ACTOR,TOKEN,ACTOR,RAID,"mceft_fields:west");
        var allowed = new CarriedNavigation(CarriedNavigation.Chart.DEPOT,4);
        var keys = new FieldShortcuts();
        var other = compass(new ItemId(UUID.randomUUID()),8);
        keys.receive(bind,other);
        assertEquals(-1,keys.update(allowed).compassSlot());
        assertFalse(keys.accepts(other.view().items().get(1)));
        var correct = compass(NavigationLoadout.NEEDLE,9);
        keys.receive(bind,correct);
        assertEquals(allowed,keys.update(allowed));
        var item = keys.slots().resolve(4,keys.view().items());
        assertNotNull(item);
        assertFalse(keys.accepts(correct.view().items().getFirst()));
        keys.change(1,item,false);
        assertEquals(allowed,keys.update(allowed));
        keys.change(6,item,false);
        assertEquals(6,keys.update(allowed).compassSlot());
        assertEquals(4,correct.view().quickSlots().key(item.id()));
        assertEquals(CarriedNavigation.EMPTY,keys.update(CarriedNavigation.EMPTY));
        assertTrue(keys.slots().items().isEmpty());
        assertFalse(keys.accepts(item));
        keys.change(5,item,false);
        assertEquals(6,keys.update(allowed).compassSlot());
        keys.receive(bind,compass(NavigationLoadout.NEEDLE,10));
        assertEquals(6,keys.update(allowed).compassSlot());
        assertFalse(keys.accepts(item));
        var fresh = keys.slots().resolve(6,keys.view().items());
        keys.change(0,fresh,false);
        assertEquals(0,keys.update(allowed).compassSlot());
        keys.change(0,fresh,true);
        keys.receive(bind,compass(NavigationLoadout.NEEDLE,11));
        assertEquals(-1,keys.update(allowed).compassSlot());
        assertTrue(keys.accepts(keys.view().items().get(1)));
        keys.change(4,keys.view().items().get(1),false);
        keys.receive(bind,compass(new ItemId(UUID.randomUUID()),12));
        keys.receive(bind,correct);
        assertEquals(-1,keys.update(allowed).compassSlot());
        assertFalse(keys.accepts(fresh));
        keys.clear();
        assertNull(keys.view());
        assertTrue(keys.slots().items().isEmpty());
        assertEquals(-1,keys.update(allowed).compassSlot());
    }

    @Test void mismatchedCompassPresetAndTokenNeverGrantAccess() {
        var m = compass(NavigationLoadout.NEEDLE,3);
        var v = m.view();
        assertThrows(IllegalArgumentException.class,() -> new CarriedGear(
                new StashService.View(TOKEN,3,v.layout(),v.items(),v.quickSlots().put(4,PACK.id().value()))));
        var keys = new FieldShortcuts();
        keys.receive(new PeerProtocol.Bind(ACTOR,UUID.randomUUID(),ACTOR,RAID,"mceft_fields:west"),m);
        assertNull(keys.view());
        assertEquals(-1,keys.update(new CarriedNavigation(CarriedNavigation.Chart.DEPOT,4)).compassSlot());
    }

    @Test void zoomKeepsPointerFixedAndResetsAtTheRailLimits() {
        var page = new PaperZoom();
        int h = 1200, y = PaperZoom.center(h), rail = PaperZoom.top(h);
        assertEquals(206, page.knob());
        assertFalse(page.wheel(680, 25, 1, h));
        assertFalse(page.wheel(680, y, Double.NaN, h));
        float initial = page.scale();
        assertTrue(page.wheel(680, y, 2, h));
        assertEquals(-280 / initial, (-280 - page.x()) / page.scale(), .001);
        assertTrue(page.press(PaperZoom.LEFT + 5, rail + 82, h));
        page.drag(0, -200, h);
        assertEquals(30, page.knob());
        page.release();
        assertTrue(page.press(680, y, h));
        page.drag(-9000, 9000, h);
        assertEquals(-928, page.x());
        assertEquals(328, page.y());
        page.reset();
        page.drag(0, 0, h);
        assertEquals(initial, page.scale());
        assertEquals(0, page.x());
        assertEquals(0, page.y());
    }

    @Test void gaugesRejectImpossiblePostureAndInvalidFractions() {
        assertThrows(IllegalArgumentException.class, () -> new PeerProtocol.Gauges(Float.NaN, 74, 80, 1, false, false));
        assertThrows(IllegalArgumentException.class, () -> new PeerProtocol.Gauges(100, 76, 80, -1, false, false));
        assertThrows(IllegalArgumentException.class, () -> new PeerProtocol.Gauges(100, 76, 80, 1.01f, false, false));
        assertThrows(IllegalArgumentException.class, () -> new PeerProtocol.Gauges(0, 0, 0, 1, false, true));
        assertThrows(IllegalArgumentException.class, () -> new PeerProtocol.Gauges(100, 75, 80, 1, true, true));
        for (float bad : new float[]{-1, 81, Float.NaN, Float.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> new PeerProtocol.Gauges(115, bad, 80, .5f, false, false));
        }
        assertThrows(IllegalArgumentException.class, () -> new PeerProtocol.Gauges(115, 0, 0, 1, false, false));
        assertThrows(IllegalArgumentException.class, () -> new PeerProtocol.Gauges(0, 80, 80, 0, false, false));
    }
}
