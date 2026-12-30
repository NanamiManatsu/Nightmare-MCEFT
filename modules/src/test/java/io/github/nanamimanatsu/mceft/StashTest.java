package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.storage.StashService;
import io.github.nanamimanatsu.mceft.storage.StashService.View;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import io.github.nanamimanatsu.mceft.domain.*;
import io.github.nanamimanatsu.mceft.storage.RaidStore;

import static org.junit.jupiter.api.Assertions.*;

class StashTest {
    private static StashService.Entry entry(View v, UUID id) {
        return v.items().stream().filter(i -> i.id().equals(id)).findFirst().orElseThrow();
    }

    @Test void slotDragKeepsTheGripAndMovesTheSameContainerOnce() throws IOException {
        var v = seed(a);
        var bag = item(v,"canvas_pack");
        var cell = item(v,"cell");
        var worn = send(v,"equip "+bag).view();
        var packed = send(worn,"move "+cell+" "+bag+" main 0 0 0").view();
        var source = entry(packed,bag);
        assertThrows(IllegalArgumentException.class, () -> GridDrag.fromSlot(source,128,0));
        assertThrows(IllegalArgumentException.class, () -> GridDrag.fromSlot(source,0,-1));
        assertThrows(IllegalArgumentException.class, () -> GridDrag.fromSlot(entry(v,bag),0,0));
        assertEquals(new GridDrag(source,1,2,Placement.Rotation.NORMAL),GridDrag.fromSlot(source,127,127));
        var drag = GridDrag.fromSlot(source,20,112);
        assertEquals(new GridDrag(source,0,2,Placement.Rotation.NORMAL),drag);
        var turn = drag.rotate();
        assertEquals(drag,turn.rotate());
        assertEquals(new GridDrag(source,0,0,Placement.Rotation.QUARTER_TURN),turn);
        var root = new GridDrag.Surface(null,"main",new Size(10,12),0,0,63);
        assertNull(turn.insertInto(source,packed.items()));
        assertNull(turn.target(root,8*63,10*63,packed.items()));
        var cmd = turn.command(root,turn.target(root,7*63,10*63,packed.items()));
        assertEquals("move "+bag+" root main 7 10 90",cmd);
        var moved = send(packed,cmd);
        assertEquals("saved",moved.status());
        assertEquals(packed.version()+1,moved.view().version());
        assertEquals("stale",send(packed,cmd).status());
        assertEquals(entry(packed,cell),entry(moved.view(),cell));
        assertNull(entry(moved.view(),bag).slot());
        assertEquals(new Placement.Grid("main",7,10,Placement.Rotation.QUARTER_TURN),entry(moved.view(),bag).grid());
    }

    @Test void slotShortcutChecksRealFootprintAndOnlyTheMainGrid() throws IOException {
        var v = seed(a);
        var bag = item(v,"canvas_pack");
        var worn = send(v,"equip "+bag).view();
        var source = entry(worn,bag);
        for (int width : List.of(2,3)) {
            var layout = new Layout(Map.of("main",new Size(width,2),"extra",new Size(10,12)),Set.of("bag"));
            var view = new View(worn.session(),worn.version(),layout,List.of(source));
            assertEquals(width==3 ? "unequip "+bag : null,GridDrag.quickMove(source,view));
        }
    }

    @Test void quickMoveNeedsEquipmentAndUsesTheOppositeSide() throws IOException {
        var v=seed(a);
        var flask=item(v,"flask");
        var bag=item(v,"canvas_pack");
        assertNull(GridDrag.quickMove(entry(v,flask),v));
        var worn=send(v,"equip "+bag).view();
        var cmd=GridDrag.quickMove(entry(worn,flask),worn);
        assertEquals("move "+flask+" "+bag+" main 0 0 0",cmd);
        var inside=send(worn,cmd).view();
        assertEquals(bag,entry(inside,flask).container());
        assertEquals("stale",send(worn,cmd).status());
        var back=send(inside,GridDrag.quickMove(entry(inside,flask),inside)).view();
        assertNull(entry(back,flask).container());
        assertEquals(60,entry(back,flask).remaining());
        var off=send(back,GridDrag.quickMove(entry(back,bag),back)).view();
        assertNull(entry(off,bag).slot());
    }

    @Test void quickMoveSkipsUnavailableSlots() throws IOException {
        var v=seed(a);
        var flask=item(v,"flask");
        var box=item(v,"safe_case");
        var rig=item(v,"field_rig");
        var secure=send(v,"equip "+box).view();
        assertTrue(GridDrag.quickMove(entry(secure,flask),secure).startsWith("move "+flask+" "+box+" "));
        var equipped=send(secure,"equip "+rig).view();
        var cmd=GridDrag.quickMove(entry(equipped,flask),equipped);
        assertTrue(cmd.startsWith("move "+flask+" "+rig+" "));
        assertEquals("saved",send(equipped,cmd).status());
    }

    @Test void quickMoveMergesWholeStackAndPreservesQuantity() throws IOException {
        var v=seed(a);
        var bag=item(v,"canvas_pack");
        var stack=item(v,"ceramic_bead");
        var worn=send(v,"equip "+bag).view();
        var split=send(worn,"split "+stack+" "+bag+" main 0 0 0 3").view();
        var part=split.items().stream().filter(i -> bag.equals(i.container())).findFirst().orElseThrow();
        var cmd=GridDrag.quickMove(entry(split,stack),split);
        assertEquals("merge "+stack+" "+part.id(),cmd);
        var result=send(split,cmd).view();
        assertEquals(8,entry(result,part.id()).quantity());
        assertEquals(v.items().size(),result.items().size());
    }

    @Test void quickMoveFollowsNestedOwnershipAndSkipsFullContainers() throws IOException {
        var v=seed(a);
        var bag=item(v,"canvas_pack");
        var box=item(v,"safe_case");
        var flask=item(v,"flask");
        var worn=send(v,"equip "+bag).view();
        var nested=send(worn,"move "+box+" "+bag+" main 0 0 0").view();
        var deep=send(nested,"move "+flask+" "+box+" main 0 0 0").view();
        var cmd=GridDrag.quickMove(entry(deep,flask),deep);
        assertTrue(cmd.startsWith("move "+flask+" root main "));
        var back=send(deep,cmd).view();
        assertNull(entry(back,flask).container());
        var rig=item(v,"field_rig");
        assertEquals("move "+rig+" "+bag+" main 2 0 90",GridDrag.quickMove(entry(back,rig),back));
        var blocked=send(back,"move "+item(v,"cell")+" "+bag+" main 2 0 0").view();
        assertNull(GridDrag.quickMove(entry(blocked,rig),blocked));
        var equipped=send(blocked,"equip "+rig).view();
        assertTrue(GridDrag.quickMove(entry(equipped,flask),equipped).startsWith("move "+flask+" "+bag+" "));
    }

    @Test void splitDefaultsAndSliderStayWithinBounds() {
        assertNull(StashAmount.split("split id",1,0,0,1080));
        for (int n : new int[]{2,3,8,15,30,60}) {
            var d=StashAmount.split("split id",n,1918,1075,1080);
            assertEquals(n/2,d.value());
            assertTrue(d.x+StashAmount.WIDTH<=1920 && d.y+StashAmount.HEIGHT<=1080);
            d.slide(0);
            assertEquals(1,d.value());
            d.slide(1920);
            assertEquals(n-1,d.value());
            assertEquals(StashAmount.TRACK,d.knob());
        }
    }

    @Test void invalidInputCannotSubmitOrOverflow() {
        var d=StashAmount.split("split id",8,0,0,1080);
        d.type('x');
        assertEquals("split id 4",d.command());
        d.type('0');
        assertNull(d.command());
        d.type('8');
        assertNull(d.command());
        for (int j=0;j<50;j++) d.type('9');
        assertNull(d.command());
        d.selected=true;
        d.erase();
        assertNull(d.command());
        d.type('3');
        assertEquals("split id 3",d.command());
        d.step(-30);
        assertEquals(1,d.value());
    }

    @Test void splitIntoBagAndMergeBackWithSnapshotGuards() throws IOException {
        var v=seed(a);
        var stack=v.items().stream().filter(i -> i.quantity()>1).findFirst().orElseThrow();
        var bag=item(v,"canvas_pack");
        var surface=new GridDrag.Surface(bag,"main",new Size(4,3),0,0,1);
        var drag=new GridDrag(stack,0,0,Placement.Rotation.NORMAL);
        var prefix=drag.command(surface,drag.target(surface,0,0,v.items()),true);
        var d=StashAmount.split(prefix,stack.quantity(),0,0,1080);
        assertFalse(drag.canMerge(stack));
        assertFalse(drag.canMerge(null));
        assertEquals("rejected",send(v,prefix+" 8").status());
        var parts=send(v,d.command()).view();
        assertEquals("stale",send(v,d.command()).status());
        var part=parts.items().stream().filter(i -> bag.equals(i.container())).findFirst().orElseThrow();
        assertEquals(4,part.quantity());
        var remaining=parts.items().stream().filter(i -> stack.id().equals(i.id())).findFirst().orElseThrow();
        assertFalse(drag.canMerge(part));
        assertTrue(new GridDrag(remaining,0,0,Placement.Rotation.NORMAL).canMerge(part));
        var merged=send(parts,"merge "+part.id()+" "+remaining.id()).view();
        assertEquals(v.items().size(),merged.items().size());
        assertTrue(merged.items().contains(stack));
    }

    @Test void useDefaultsToRemainingAmountAndDisablesEmptyFlask() throws IOException {
        var v=seed(a);
        var flask=v.items().stream().filter(i -> i.template().capacity()>0).findFirst().orElseThrow();
        var d=StashAmount.use(flask,10,10,1080);
        assertEquals(60,d.value());
        d.type('1');
        d.type('5');
        var partial=send(v,d.command()).view();
        var updated=partial.items().stream().filter(i -> i.id().equals(flask.id())).findFirst().orElseThrow();
        var rest=StashAmount.use(updated,10,10,1080);
        assertEquals(45,rest.value());
        var empty=send(partial,rest.command()).view().items().stream().filter(i -> i.id().equals(flask.id())).findFirst().orElseThrow();
        assertNull(StashAmount.use(empty,10,10,1080));
        assertFalse(StashMenu.at(empty,0,0,1080).enabled(StashMenu.Action.USE,Set.of()));
    }

    @Test void floatingWindowsFocusClampAndPruneByInstance() throws IOException {
        var v=seed(a);
        var bag=v.items().stream().filter(i -> i.id().equals(item(v,"canvas_pack"))).findFirst().orElseThrow();
        var box=v.items().stream().filter(i -> i.id().equals(item(v,"safe_case"))).findFirst().orElseThrow();
        var windows=new StashWindows();
        windows.open(bag,1200);
        var w=windows.front();
        int gap=(int)w.left()+4*63+2;
        assertNull(w.surface(gap,w.top()));
        assertEquals("side",w.surface(gap+7,w.top()).name());
        windows.open(box,1200);
        assertTrue(windows.press(gap,w.top(),0));
        assertSame(w,windows.front());
        windows.open(box,1200);
        assertEquals(2,windows.layers().size());
        var b=windows.front();
        assertTrue(windows.press(b.x()+5,b.y()+5,0));
        windows.drag(w.x()+5,w.y()+5,1200);
        assertEquals(box.id(),windows.at(w.x()+10,w.y()+10).id());
        windows.drag(2500,1800,1200);
        windows.release();
        windows.sync(v.items(),1080);
        assertEquals(1078,windows.front().y()+windows.front().h());
        assertEquals(1918,windows.front().x()+windows.front().w());
        windows.sync(List.of(bag),1080);
        assertEquals(bag.id(),windows.front().id());
        assertTrue(windows.press(w.x()+w.w()-10,w.y()+10,0));
        assertNull(windows.front());
    }

    @Test void nestedContainerAcceptsContentsButRejectsItsAncestor() throws IOException {
        var v=seed(a);
        var id=item(v,"canvas_pack");
        var caseId=item(v,"safe_case");
        var nested=send(v,"move "+caseId+" "+id+" main 0 0 0").view();
        var bag=nested.items().stream().filter(i -> i.id().equals(id)).findFirst().orElseThrow();
        var box=nested.items().stream().filter(i -> i.id().equals(caseId)).findFirst().orElseThrow();
        assertEquals(id,box.container());
        var drag=new GridDrag(bag,0,0,Placement.Rotation.NORMAL);
        assertNull(drag.insertInto(bag,nested.items()));
        assertNull(drag.insertInto(box,nested.items()));
        var surface=new GridDrag.Surface(caseId,"main",new Size(3,3),0,0,63);
        assertNull(drag.target(surface,0,0,nested.items()));
        assertEquals("rejected",send(nested,"move "+id+" "+caseId+" main 0 0 0").status());
        var flask=nested.items().stream().filter(i -> i.id().equals(item(v,"flask"))).findFirst().orElseThrow();
        var cmd=new GridDrag(flask,0,0,Placement.Rotation.NORMAL).insertInto(box,nested.items());
        assertEquals("saved",send(nested,cmd).status());
    }

    @Test void singleClickSelectsAndDoubleClickRoutesByItemType() {
        var first = new StashLayout.Click(UUID.randomUUID(),100);
        var second = new StashLayout.Click(first.id(),400);
        for (boolean container : new boolean[]{true,false}) {
            assertEquals(StashLayout.Action.SELECT,first.action(null,container));
            assertEquals(StashLayout.Action.SELECT,new StashLayout.Click(first.id(),401).action(first,container));
            assertEquals(StashLayout.Action.SELECT,new StashLayout.Click(UUID.randomUUID(),150).action(first,container));
        }
        assertEquals(StashLayout.Action.INSPECT,second.action(first,false));
        assertEquals(StashLayout.Action.OPEN,second.action(first,true));
    }

    @Test void doubleClickRequiresSameItemWithinWindow() {
        var id = UUID.randomUUID();
        var first = new StashLayout.Click(id, 100);
        assertFalse(first.follows(null));
        assertTrue(new StashLayout.Click(id, 400).follows(first));
        assertFalse(new StashLayout.Click(id, 401).follows(first));
        assertFalse(new StashLayout.Click(UUID.randomUUID(), 200).follows(first));
    }

    @Test void unequippedContainersCollapseWithoutReservingGridSpace() {
        var empty = StashLayout.ContainerPanel.measure(0, 0, 0);
        assertEquals(new StashLayout.ContainerPanel(147,317,490,660,822), empty);
        assertTrue(empty.bottom() <= StashLayout.fit(1440, 810).bottom());
        var bag = StashLayout.ContainerPanel.measure(0, 315, 0);
        var rig = StashLayout.ContainerPanel.measure(259, 0, 0);
        var full = StashLayout.ContainerPanel.measure(259, 315, 189);
        assertEquals(new StashLayout.ContainerPanel(147,317,490,852,1014), bag);
        assertEquals(new StashLayout.ContainerPanel(147,455,628,798,960), rig);
        assertEquals(new StashLayout.ContainerPanel(147,455,628,990,1213), full);
        assertEquals(726, StashLayout.ContainerPanel.measure(0,189,0).secure());
    }

    @Test void gearAndMapTabsFollowTheDrawnHeaderAtEveryGuiScale() {
        for (int[] wh : new int[][]{{1280,720}, {1920,1080}, {2560,1600}, {640,360}, {480,300}, {900,360}}) {
            var fit=StashLayout.fit(wh[0], wh[1]);
            for (int j : new int[]{StashLayout.GEAR_TAB, StashLayout.MAP_TAB}) {
                for (boolean lobby : new boolean[]{false,true}) {
                    int index=StashLayout.tabIndex(j,lobby);
                    int x=fit.screenX(StashLayout.tabX(index)+60), y=fit.screenY(27);
                    assertEquals(j,StashLayout.tabAt(fit.x(x), fit.y(y), lobby));
                }
            }
        }
        assertEquals(-1, StashLayout.tabAt(629, 11, true));
        assertEquals(-1, StashLayout.tabAt(629, 42, true));
        assertEquals(-1, StashLayout.tabAt(1900, 30, true));
    }

    @Test void contextAndInspectHaveDistinctActionsAndNoClickableGaps() throws IOException {
        var v = seed(a);
        var id = item(v, "field_rig");
        var rig = entry(send(v, "equip " + id).view(), id);
        var menu = StashMenu.at(rig, 1919, 1199, 1200);
        assertEquals(List.of("INSPECT","UNEQUIP","MODIFY","INSURE","OPEN","FIND","RELATED",
                "REQUIRED","WISH","DISCARD"), menu.rows().stream().map(Enum::name).toList());
        assertEquals(1918, menu.x() + StashMenu.WIDTH);
        assertEquals(1198, menu.y() + menu.height());
        for (int i = 0; i < menu.rows().size(); i++) {
            assertEquals(menu.rows().get(i), menu.hit(menu.x()+15, menu.top(i)+5));
            assertNull(menu.hit(menu.x()+15, menu.top(i)+18));
        }
        assertNull(menu.hit(menu.x(), menu.top(menu.rows().size()-1)-4));
        assertFalse(menu.enabled(StashMenu.Action.MODIFY, Set.of("rig")));
        assertTrue(menu.enabled(StashMenu.Action.OPEN, Set.of("rig")));
        var field = StashMenu.at(rig, 100, 100, 1080, false);
        assertFalse(field.rows().contains(StashMenu.Action.INSURE));
        assertFalse(field.rows().contains(StashMenu.Action.FIND));
        var window = new StashInspect(rig, true, 1080);
        assertFalse(window.actions.contains(StashMenu.Action.INSPECT));
        assertTrue(window.actions.contains(StashMenu.Action.OPEN));
        for (int i = 0; i < window.actions.size(); i++) {
            assertEquals(window.actions.get(i), window.hit(window.buttonX(i)+3, window.buttonY(i)+4));
            assertNull(window.hit(window.buttonX(i)+window.buttonWidth(), window.buttonY(i)+4));
        }
    }

    @Test void resizingPreviewKeepsDescriptionButtonsAndCloseHandleInsideCanvas() throws IOException {
        var v = seed(a);
        var box = new StashInspect(entry(v,item(v,"flask")),true,1200);
        assertEquals(800,box.w());
        assertEquals(560,box.x());
        int margin=box.y()+box.h()-box.statsTop();
        box.press(box.x()+20,box.y()+10);
        box.drag(-900,-900,1200);
        box.release();
        assertEquals(2,box.x());
        assertEquals(2,box.y());
        box.press(box.x()+box.w(),box.y()+box.h());
        box.drag(4000,3000,1200);
        box.release();
        assertEquals(1918,box.x()+box.w());
        assertEquals(1198,box.y()+box.h());
        box.fit(1080);
        assertEquals(1078,box.y()+box.h());
        assertEquals(margin,box.y()+box.h()-box.statsTop());
        assertTrue(box.close(box.x()+box.w()-10,box.y()+10));
        int i=box.actions.indexOf(StashMenu.Action.USE);
        assertEquals(StashMenu.Action.USE,box.hit(box.buttonX(i)+10,box.buttonY(i)+10));
    }

    @Test void fitUsesBothAxesAndKeepsGridClipped() {
        for (int[] wh : new int[][]{{960,540}, {480,300}, {1280,540}, {320,200}}) {
            var l = StashLayout.fit(wh[0], wh[1]);
            assertTrue(l.screenX(1920) <= wh[0] && l.screenY(l.height()) <= wh[1]);
            assertTrue(l.inside(l.x(l.screenX(1300)), l.y(l.screenY(135))));
            assertFalse(l.inside(1895, 140));
            assertFalse(l.inside(1300, l.bottom()));
        }
    }

    @TempDir Path temp;
    private final UUID a = UUID.randomUUID(), b = UUID.randomUUID();
    private StashService service;
    private ItemCatalog catalog;
    private Path dir;

    @BeforeEach void setup() throws IOException {
        dir = temp.resolve("stashes");
        catalog = ItemCatalog.load(temp.resolve("items"));
        service = new StashService(dir, catalog);
    }

    @AfterEach void close() throws IOException { service.close(); }

    private View enter(UUID player) throws IOException {
        return service.handle(player, false, null, -1, "enter").view();
    }

    private View seed(UUID player) throws IOException {
        return service.handle(player, true, enter(player).session(), 0, "sample").view();
    }

    private StashService.Reply send(View view, String command) throws IOException {
        return service.handle(a, false, view.session(), view.version(), command);
    }

    private static UUID item(View view, String key) {
        return view.items().stream().filter(e -> e.template().key().equals("mceft:" + key))
                .findFirst().orElseThrow().id();
    }

    @Test void equipmentKeepsContentsAcrossSessionsAndRejectsForeignAndRepeatedRequests() throws IOException {
        var v = seed(a);
        var other = seed(b);
        var bag = item(v, "canvas_pack");
        var cell = item(v, "cell");
        assertEquals("rejected", send(v, "equip " + cell).status());
        assertEquals("rejected", send(v, "equip " + item(other, "canvas_pack")).status());
        assertEquals("rejected", send(v, "unequip " + bag).status());
        var loaded = send(v, "move " + cell + " " + bag + " side 0 0 0").view();
        var worn = send(loaded, "equip " + bag).view();
        assertEquals(loaded.version()+1, worn.version());
        assertEquals("stale", send(loaded, "equip " + bag).status());
        assertEquals("rejected", send(worn, "equip " + bag).status());
        for (String key : List.of("field_rig", "safe_case")) worn = send(worn, "equip " + item(worn, key)).view();
        assertEquals(Set.of("bag", "rig", "secure"), worn.items().stream().map(StashService.Entry::slot)
                .filter(Objects::nonNull).collect(java.util.stream.Collectors.toSet()));
        service.disconnect(a);
        assertEquals(worn.items(), enter(a).items());
        assertEquals(other, enter(b));
        service.close();
        service = new StashService(dir, catalog);
        var restored = enter(a);
        assertEquals(worn.items(), restored.items());
        var returned = send(restored, "unequip " + bag).view();
        assertEquals("stale", send(restored, "unequip " + bag).status());
        assertTrue(returned.items().stream().anyMatch(i -> bag.equals(i.id()) && i.grid()!=null && i.container()==null));
        assertTrue(returned.items().stream().anyMatch(i -> cell.equals(i.id()) && bag.equals(i.container())
                && i.grid().name().equals("side")));
        assertEquals(v.items().size(), returned.items().size());
    }

    @Test void legacyGridUpgradesWithoutOverwritingOccupiedSlotOrFullStash() throws IOException {
        var profile = new PlayerProfile(UUID.randomUUID(), a, new Parent.RootId(UUID.randomUUID()));
        var root = new InventoryRoot(profile.stashId(), new InventoryRoot.Stash(profile.profileId()),
                new Layout(Map.of("main", new Size(4,3)), Set.of()), 9);
        var first = catalog.create("mceft:canvas_pack", 1, OptionalInt.empty());
        var second = catalog.create("mceft:canvas_pack", 1, OptionalInt.empty());
        var bead = catalog.create("mceft:ceramic_bead", 1, OptionalInt.empty());
        var initial = new InventorySnapshot(List.of(profile), List.of(), List.of(root), List.of(first, second, bead),
                List.of(new Placement(first.id(), root.id(), new Placement.Grid("main",0,0,Placement.Rotation.NORMAL)),
                        new Placement(second.id(), root.id(), new Placement.Grid("main",2,0,Placement.Rotation.NORMAL)),
                        new Placement(bead.id(), first.id(), new Placement.Grid("main",0,0,Placement.Rotation.NORMAL))));
        Files.createDirectories(dir);
        try (var store = RaidStore.create(dir.resolve(a.toString()), initial)) {
            assertTrue(store.snapshot().root(root.id()).layout().slots().isEmpty());
        }
        var worn = send(enter(a), "equip " + first.id().value()).view();
        assertEquals(10, worn.version());
        assertEquals(new Size(4,3), worn.layout().grids().get("main"));
        assertEquals("rejected", send(worn, "equip " + second.id().value()).status());
        var blocked = send(worn, "move " + bead.id().value() + " root main 1 1 0").view();
        assertEquals(11, blocked.version());
        assertNull(GridDrag.quickMove(entry(blocked,first.id().value()),blocked));
        assertEquals("rejected", send(blocked, "unequip " + first.id().value()).status());
        assertEquals(blocked, enter(a));
        service.disconnect(a);
        assertEquals(blocked.items(), enter(a).items());
    }

    @Test void containerHintRequiresRoomAndSkipsSource() throws IOException {
        var v = seed(a);
        var bag = v.items().stream().filter(i -> i.id().equals(item(v,"canvas_pack"))).findFirst().orElseThrow();
        var flask = v.items().stream().filter(i -> i.id().equals(item(v,"flask"))).findFirst().orElseThrow();
        var rig = v.items().stream().filter(i -> i.id().equals(item(v,"field_rig"))).findFirst().orElseThrow();
        var packDrag = new GridDrag(bag,0,1,Placement.Rotation.NORMAL);
        assertNull(packDrag.insertInto(bag,v.items()));
        assertNull(packDrag.insertInto(rig,v.items()));
        var drag = new GridDrag(flask,0,1,Placement.Rotation.NORMAL);
        var stored = send(v,drag.insertInto(bag,v.items())).view();
        var inside = stored.items().stream().filter(i -> i.id().equals(flask.id())).findFirst().orElseThrow();
        assertEquals(bag.id(),inside.container());
        assertEquals(new Placement.Grid("main",0,0,Placement.Rotation.NORMAL),inside.grid());
        assertNull(new GridDrag(inside,0,0,Placement.Rotation.NORMAL).insertInto(bag,stored.items()));
        var next = send(stored,packDrag.command(new GridDrag.Surface(null,"main",new Size(10,12),0,0,1),
                new Placement.Grid("main",0,5,Placement.Rotation.NORMAL))).view();
        assertTrue(next.items().contains(inside));
    }

    @Test void menuFitsEdgesAndSeparatesInspectFromOpen() throws IOException {
        for (var i : seed(a).items()) {
            var menu = StashMenu.at(i,1919,1079,1080);
            assertEquals(StashMenu.Action.INSPECT,menu.hit(menu.x(),menu.y()));
            assertNull(menu.hit(menu.x()+StashMenu.WIDTH,menu.y()));
            assertNull(menu.hit(menu.x(),menu.y()-1));
            assertTrue(menu.x()+StashMenu.WIDTH <= 1920);
            assertTrue(menu.y()+StashMenu.ROW*menu.rows().size() <= 1080);
            assertEquals(!i.template().layout().grids().isEmpty(),menu.rows().contains(StashMenu.Action.OPEN));
        }
    }

    @Test void menuDisablesOccupiedOrNestedEquipment() throws IOException {
        var i = seed(a).items().stream().filter(e -> e.template().key().equals("mceft:canvas_pack")).findFirst().orElseThrow();
        var menu = StashMenu.at(i,100,100,1080);
        assertTrue(menu.enabled(StashMenu.Action.EQUIP,Set.of()));
        assertFalse(menu.enabled(StashMenu.Action.EQUIP,Set.of("bag")));
        var nested = new StashService.Entry(i.id(),i.template(),1,i.charge(),UUID.randomUUID(),i.grid(),null,i.remaining(),i.durability());
        assertFalse(StashMenu.canToggle(nested,Set.of()));
        var worn = new StashService.Entry(i.id(),i.template(),1,i.charge(),null,null,"bag",i.remaining(),i.durability());
        var active = StashMenu.at(worn,0,0,1080);
        assertTrue(active.enabled(StashMenu.Action.UNEQUIP,Set.of("bag")));
        assertFalse(active.enabled(StashMenu.Action.EQUIP,Set.of("bag")));
    }

    @Test void equipmentHintsRequireVacantMatchingRootSlot() throws IOException {
        var view = seed(a);
        for (var i : view.items()) {
            var drag = new GridDrag(i,0,0,Placement.Rotation.NORMAL);
            for (String slot : List.of("bag","rig","secure")) {
                assertEquals(i.template().key().equals(switch(slot) {
                    case "bag" -> "mceft:canvas_pack";
                    case "rig" -> "mceft:field_rig";
                    default -> "mceft:safe_case";
                }),drag.canEquip(slot,Set.of()));
                assertFalse(drag.canEquip(slot,Set.of(slot)));
            }
        }
    }

    @Test void dragRespectsScaledEdgesOccupiedCellsAndRotationAnchor() throws IOException {
        var v = seed(a);
        var flask = v.items().stream().filter(i -> i.id().equals(item(v,"flask"))).findFirst().orElseThrow();
        var root = new GridDrag.Surface(null,"main",new Size(10,12),100,40,31.5f);
        var drag = new GridDrag(flask,0,1,Placement.Rotation.NORMAL);
        assertNull(drag.target(root,99,100,v.items()));
        assertNull(drag.target(root,415,100,v.items()));
        assertNull(drag.target(root,235,40,v.items()));
        assertNull(drag.target(root,105,85,v.items()));
        assertEquals(flask.grid(),drag.target(root,235,85,v.items()));
        assertNull(drag.command(root,flask.grid()));
        var rotated = drag.rotate();
        assertEquals(drag,rotated.rotate());
        assertEquals(0,rotated.dx());
        assertNull(rotated.target(root,410,300,v.items()));
        assertNotNull(rotated.target(root,370,300,v.items()));
        var cell = v.items().stream().filter(i -> i.id().equals(item(v,"cell"))).findFirst().orElseThrow();
        var fixed = new GridDrag(cell,0,0,Placement.Rotation.NORMAL);
        assertSame(fixed,fixed.rotate());
    }

    @Test void carriedDestinationUsesTheGripAndNeverCreatesALobbyRoute() throws IOException {
        var v = seed(a);
        var bag = item(v,"canvas_pack");
        var flask = item(v,"flask");
        var equipped = send(v,"equip " + bag).view();
        var inside = send(equipped,"move " + flask + " " + bag + " side 0 0 0").view();
        var source = entry(inside,flask);
        var drag = new GridDrag(source,0,1,source.grid().rotation());
        var main = new GridDrag.Surface(bag,"main",new Size(4,3),12,40,31.5f);
        var side = new GridDrag.Surface(bag,"side",new Size(1,2),0,0,63);
        var lobby = new GridDrag.Surface(null,"main",new Size(10,12),0,0,63);
        assertNull(drag.carried(null,0,0,inside.items()));
        assertNull(drag.carried(lobby,1,70,inside.items()));
        assertNull(drag.carried(side,1,100,inside.items()));
        assertNull(drag.carried(main,82,47,inside.items()));
        assertNull(drag.carried(main,148,80,inside.items()));
        var drop = drag.carried(main,82,108,inside.items());
        assertEquals(new GridDrag.Destination(bag,new Placement.Grid("main",2,1,Placement.Rotation.NORMAL)),drop);
        assertNull(GridDrag.fromSlot(entry(inside,bag),0,0).carried(main,82,108,inside.items()));
    }

    @Test void dragBetweenPartitionsAndRejectLateDrop() throws IOException {
        var original = seed(a);
        var bag = item(original,"canvas_pack");
        var v = send(original,"equip " + bag).view();
        var flask = v.items().stream().filter(i -> i.id().equals(item(v,"flask"))).findFirst().orElseThrow();
        var side = new GridDrag.Surface(bag,"side",new Size(1,2),0,0,63);
        var main = new GridDrag.Surface(bag,"main",new Size(4,3),0,0,63);
        var drag = new GridDrag(flask,0,0,Placement.Rotation.NORMAL);
        assertNull(drag.rotate().target(side,1,1,v.items()));
        var cmd = drag.command(side,drag.target(side,1,1,v.items()));
        var saved = send(v,cmd).view();
        var stale = send(v,cmd);
        assertEquals("stale",stale.status());
        assertEquals(saved,stale.view());
        var moved = saved.items().stream().filter(i -> i.id().equals(flask.id())).findFirst().orElseThrow();
        assertEquals(bag,moved.container());
        var next = new GridDrag(moved,0,0,moved.grid().rotation()).rotate();
        var target = next.target(main,80,1,saved.items());
        var result = send(saved,next.command(main,target)).view();
        service.disconnect(a);
        assertEquals(result.items(),enter(a).items());
        assertTrue(result.items().stream().anyMatch(i -> i.id().equals(flask.id()) && target.equals(i.grid())));
    }

    @Test void explicitEntryOnly() throws IOException {
        assertFalse(Files.exists(dir));
        assertNull(service.handle(b, false, null, 0, "list").view());
        assertFalse(Files.exists(dir));
        var v = enter(a);
        assertEquals(v, enter(a));
        assertEquals("rejected", send(v, "sample").status());
        assertFalse(Files.exists(dir.resolve(b.toString())));
        assertNull(send(v, "leave").view());
        assertNull(send(v, "list").view());
    }

    @Test void readsOldCheckpointWithoutStateFields() throws Exception {
        enter(a);
        service.disconnect(a);
        Path file = dir.resolve(a.toString()).resolve("inventory.v1");
        var lines = Files.readAllLines(file);
        var data = com.google.gson.JsonParser.parseString(lines.getFirst()).getAsJsonObject();
        String root = data.getAsJsonArray("roots").get(0).getAsJsonObject().get("id").toString();
        var id = UUID.randomUUID();
        data.getAsJsonArray("items").add(com.google.gson.JsonParser.parseString("""
                {"id":{"value":"%s"},"template":{"key":"mceft:cell","revision":1,
                "size":{"width":1,"height":2},"weightGrams":180,"maxStack":1,"rotatable":false,
                "layout":{"grids":{},"slots":[]}},"quantity":1,"chargePercent":72,"version":0}
                """.formatted(id)));
        data.getAsJsonArray("placements").add(com.google.gson.JsonParser.parseString("""
                {"item":{"value":"%s"},"parent":{"kind":"RootId","value":"%s"},
                "position":{"kind":"Grid","name":"main","x":0,"y":0,"rotation":"NORMAL"}}
                """.formatted(id, com.google.gson.JsonParser.parseString(root).getAsJsonObject().get("value").getAsString())));
        String body = data + "\n" + lines.get(1);
        byte[] bytes = body.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.writeString(file, body + "\n" + java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256").digest(bytes)));
        var cell = enter(a).items().getFirst();
        assertEquals(id, cell.id());
        assertEquals(72, cell.charge());
        assertEquals(0, cell.remaining());
        assertEquals(0, cell.durability());
    }

    @Test void crossPlayerAttempts() throws IOException {
        var left = seed(a);
        var right = seed(b);
        assertNull(service.handle(b, false, left.session(), left.version(), "list").view());
        var foreign = item(right, "cell");
        assertEquals("rejected", send(left, "move " + foreign + " root main 7 0 0").status());
        assertEquals("rejected", send(left, "move " + item(left, "cell") + " "
                + item(right, "canvas_pack") + " main 0 0 0").status());
        assertEquals(left, enter(a));
        assertEquals(right, enter(b));
    }

    private View wornFlask() throws IOException {
        var before = seed(a);
        var rig = item(before, "field_rig");
        var water = item(before, "flask");
        var packed = send(before, "move "+water+" "+rig+" left 0 0 0").view();
        assertEquals("rejected", send(packed, "bind 4 "+water).status());
        return send(packed, "equip "+rig).view();
    }

    @Test void quickBindingIsAnAtomicReversibleReferenceAcrossRestart() throws IOException {
        var v = wornFlask();
        var water = item(v, "flask");
        var bound = send(v, "bind 4 "+water).view();
        assertEquals(v.version()+1, bound.version());
        assertEquals(v.items(), bound.items());
        assertEquals(Map.of(4, water), bound.quickSlots().items());
        assertEquals("stale", send(v, "unbind 4 "+water).status());
        assertEquals(bound, send(bound, "bind 4 "+water).view());

        var zero = send(bound, "bind 0 "+water).view();
        assertEquals(Map.of(0,water), zero.quickSlots().items());
        var bytes = new FriendlyByteBuf(Unpooled.buffer());
        try {
            var reply = new StashChannel.Response(UUID.randomUUID(),new StashService.Reply("saved",zero));
            StashChannel.Response.CODEC.encode(bytes, reply);
            assertEquals(reply, StashChannel.Response.CODEC.decode(bytes));
        } finally { bytes.release(); }
        service.close();
        service = new StashService(dir, catalog);
        var next = enter(a);
        assertEquals(zero.quickSlots(), next.quickSlots());
        assertEquals(zero.version(), next.version());
        assertEquals("closed", send(zero, "quick 0 "+water+" 50").status());
        assertTrue(send(next, "unbind 0 "+water).view().quickSlots().items().isEmpty());
        assertTrue(enter(a).quickSlots().items().isEmpty());
    }

    @Test void quickUseFollowsOnlyAccessibleItemsAndDoesNotReplay() throws IOException {
        var v = wornFlask();
        var rig = item(v, "field_rig");
        var water = item(v, "flask");
        var bound = send(v, "bind 9 "+water).view();
        var otherCell = send(bound, "move "+water+" "+rig+" right 0 0 0").view();
        assertEquals(bound.quickSlots(),otherCell.quickSlots());
        assertEquals("right",otherCell.quickSlots().resolve(9,otherCell.items()).grid().name());
        String cmd = "quick 9 "+water+" 21";
        var used = send(otherCell, cmd).view();
        assertEquals(39,entry(used,water).remaining());
        assertEquals(100,entry(used,water).durability());
        assertEquals("stale",send(otherCell,cmd).status());
        assertEquals(used, enter(a));
        var floor = send(used, "unequip "+rig).view();
        assertTrue(floor.quickSlots().items().isEmpty());
        assertEquals("rejected",send(floor,cmd).status());
        var worn = send(floor, "equip "+rig).view();
        assertTrue(worn.quickSlots().items().isEmpty());
        var bag = item(v, "canvas_pack");
        var again = send(worn, "bind 9 "+water).view();
        var backpack = send(again, "equip "+bag).view();
        var moved = send(backpack,"move "+water+" "+bag+" side 0 0 0").view();
        assertTrue(moved.quickSlots().items().isEmpty());
        assertEquals("rejected",send(moved,cmd).status());
        assertEquals("rejected",send(moved,"bind 4 "+water).status());
        var replaced = send(moved,"move "+water+" "+rig+" main 0 0 0").view();
        var empty = send(send(replaced,"bind 4 "+water).view(),"quick 4 "+water+" 39").view();
        assertEquals(0,entry(empty,water).remaining());
        assertTrue(empty.quickSlots().items().isEmpty());
        assertEquals("rejected",send(empty,"bind 4 "+water).status());
    }

    @Test void incorrectShortcutOrOwnerCannotSpendOrUnbind() throws IOException {
        var v = wornFlask();
        var water = item(v, "flask");
        var other = seed(b);
        var foreign = item(other, "flask");
        var bound = send(v,"bind 6 "+water).view();
        for (var cmd : List.of("bind 3 "+water,"bind 10 "+water,"bind -1 "+water,"bind 4 "+foreign,
                "bind 4 "+item(v,"cell"), "bind x bad", "unbind 6 "+foreign, "unbind 4 "+water,
                "quick 6 "+water+" 61", "quick 6 "+water+" 0", "quick 6 "+foreign+" 1",
                "quick 5 "+water+" 1", "quick 6 "+water, "unbind 6")) {
            assertEquals("rejected",send(bound,cmd).status(),cmd);
            assertEquals(bound,enter(a));
        }
        assertEquals("closed",service.handle(b,false,bound.session(),bound.version(),"quick 6 "+water+" 1").status());
        assertEquals(other,enter(b));
        assertEquals(bound,enter(a));
        assertTrue(send(bound,"use "+water+" 60").view().quickSlots().items().isEmpty());
    }

    @Test void nestedMoveStaleReplayAndRestart() throws IOException {
        var v = seed(a);
        var bag = item(v, "canvas_pack");
        String command = "move " + item(v, "cell") + " " + bag + " side 0 0 0";
        var moved = send(v, command).view();
        assertEquals(v.version() + 1, moved.version());
        assertEquals("stale", send(v, command).status());
        assertEquals("rejected", service.handle(a, true, v.session(), moved.version(), "sample").status());
        service.disconnect(a);
        assertNotEquals(v.session(), enter(a).session());
        assertNull(send(moved, "leave").view());
        assertEquals(moved.items(), enter(a).items());
        service.close();
        service = new StashService(dir, catalog);
        var restored = enter(a);
        assertEquals(moved.items(), restored.items());
        assertTrue(restored.items().stream().anyMatch(e -> bag.equals(e.container()) && e.charge() == 72));
        assertEquals(moved.version(), restored.version());
    }

    @Test void environmentAccessRequiresTheConnectedPlayersCurrentSession() throws IOException {
        var first = enter(a);
        assertTrue(service.hasSession(a, first.session()));
        assertFalse(service.hasSession(UUID.randomUUID(), first.session()));
        assertFalse(service.hasSession(a, UUID.randomUUID()));
        service.disconnect(a);
        assertFalse(service.hasSession(a, first.session()));
        var second = enter(a);
        assertNotEquals(first.session(), second.session());
        assertNull(send(first, "leave").view());
        assertTrue(service.hasSession(a, second.session()));
        assertFalse(service.hasSession(a, first.session()));
    }

    @Test void rotateSplitAndMerge() throws IOException {
        var v = seed(a);
        var bag = item(v, "canvas_pack");
        var stack = item(v, "ceramic_bead");
        var rotated = send(v, "move " + bag + " root main 4 5 90").view();
        assertEquals(v.version() + 1, rotated.version());
        String split = "split " + stack + " root main 0 0 0 3";
        var parts = send(rotated, split).view();
        assertEquals(7, parts.items().size());
        assertEquals("stale", send(rotated, split).status());
        var part = parts.items().stream().filter(e -> e.quantity() == 3).findFirst().orElseThrow();
        var merged = send(parts, "merge " + part.id() + " " + stack).view();
        assertEquals(rotated.items(), merged.items());
        assertEquals("rejected", send(merged, "move " + bag + " root main 10 12 0").status());
        assertEquals("rejected", send(merged, "split bad").status());
        assertEquals(merged, enter(a));
    }

    @Test void consumptionIsVersionedAndSurvivesMovingAndReopening() throws IOException {
        var initial = seed(a);
        var flask = item(initial, "flask");
        String use = "use " + flask + " ";
        var used = send(initial, use + 15).view();
        assertEquals("stale", send(initial, use + 15).status());
        for (int bad : new int[]{-1, 0, 46}) assertEquals("rejected", send(used, use + bad).status());
        var moved = send(used, "move " + flask + " root main 7 5 90").view();
        service.disconnect(a);
        var restored = enter(a);
        assertEquals(moved.items(), restored.items());
        assertTrue(restored.items().stream().anyMatch(i -> i.id().equals(flask) && i.remaining() == 45
                && i.durability() == 100 && i.quantity() == 1));
        var empty = send(restored, use + 45).view();
        assertEquals("rejected", send(empty, use + 1).status());
        assertEquals(flask, item(empty, "flask"));
    }

    @Test void rejectMismatchedProfile() throws IOException {
        seed(a);
        service.disconnect(a);
        Files.move(dir.resolve(a.toString()), dir.resolve(b.toString()));
        assertThrows(IOException.class, () -> enter(b));
    }

    @Test void wireRoundTripAndLateReplies() throws IOException {
        var inbox = new StashInbox();
        var request = inbox.begin("enter");
        var bytes = new FriendlyByteBuf(Unpooled.buffer());
        try {
            StashChannel.Request.CODEC.encode(bytes, request);
            assertEquals(request, StashChannel.Request.CODEC.decode(bytes));
            var sample = seed(a);
            var response = new StashChannel.Response(request.request(), send(sample, "equip " + item(sample, "canvas_pack")));
            StashChannel.Response.CODEC.encode(bytes, response);
            var decoded = StashChannel.Response.CODEC.decode(bytes);
            assertEquals(response, decoded);
            assertEquals(0, bytes.readableBytes());
            assertTrue(inbox.accept(decoded));
            var list = inbox.begin("list");
            assertEquals(decoded.reply().view().session(), list.session());
            inbox.begin("leave");
            assertFalse(inbox.accept(new StashChannel.Response(list.request(), decoded.reply())));
            var pending = inbox.begin("enter");
            inbox.clear();
            assertFalse(inbox.accept(new StashChannel.Response(pending.request(), decoded.reply())));
            assertThrows(IllegalStateException.class, () -> inbox.begin("list"));
        } finally {
            bytes.release();
        }
    }
}
