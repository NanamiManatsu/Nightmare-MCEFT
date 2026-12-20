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
        assertEquals(24, empty.pockets() - empty.rig() - 148);
        assertEquals(24, empty.secure() - empty.bag() - 148);
        assertTrue(empty.bottom() <= StashLayout.fit(1440, 810).bottom());
        var full = StashLayout.ContainerPanel.measure(259, 315, 189);
        assertEquals(131, full.pockets() - empty.pockets());
        assertEquals(131 + 187, full.secure() - empty.secure());
        assertEquals(131 + 187 + 61, full.bottom() - empty.bottom());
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

    @Test void existingSnapshotCannotOpenTheScreenBeforeConfirmation() throws IOException {
        var view = seed(a);
        var inbox = new StashInbox();
        var enter = inbox.begin("enter");
        assertTrue(inbox.accept(new StashChannel.Response(enter.request(), new StashService.Reply("opened", view))));
        assertFalse(inbox.screenReply());
        var open = inbox.openScreen();
        assertFalse(inbox.showing());
        assertTrue(inbox.accept(new StashChannel.Response(open.request(), new StashService.Reply("rejected", view))));
        assertFalse(inbox.showing());
        assertFalse(inbox.takePlacement());
    }

    @Test void onlyOneSuccessfulPlacementInTheVisibleSessionProducesFeedback() throws IOException {
        var v = seed(a);
        var inbox = new StashInbox();
        var open = inbox.openScreen();
        var opened = new StashChannel.Response(open.request(), new StashService.Reply("opened", v));
        assertTrue(inbox.accept(opened));
        assertTrue(inbox.showing());
        assertTrue(inbox.screenReply());
        assertFalse(inbox.takePlacement());
        assertFalse(inbox.accept(opened));
        var command = "equip " + item(v, "canvas_pack");
        var request = inbox.begin(command);
        assertFalse(inbox.takePlacement());
        var saved = new StashChannel.Response(request.request(), send(v, command));
        assertTrue(inbox.accept(saved));
        assertTrue(inbox.takePlacement());
        assertFalse(inbox.takePlacement());
        assertFalse(inbox.accept(saved));
        assertFalse(inbox.takePlacement());
        for (String failure : List.of("rejected", "stale", "saved")) {
            var retry = inbox.begin(command);
            assertTrue(inbox.accept(new StashChannel.Response(retry.request(),
                    new StashService.Reply(failure, inbox.view()))));
            assertFalse(inbox.takePlacement(), failure);
        }
        var detached = new StashService.View(UUID.randomUUID(), inbox.view().version() + 1, v.layout(), v.items());
        assertTrue(inbox.accept(new StashChannel.Response(inbox.begin(command).request(),
                new StashService.Reply("saved", detached))));
        assertFalse(inbox.takePlacement());
    }

    @Test void lateSaveAfterClosingMapOverlayDoesNotReopenPrintOrPlay() throws IOException {
        var view = seed(a);
        var inbox = new StashInbox();
        assertTrue(inbox.accept(new StashChannel.Response(inbox.openScreen().request(),
                new StashService.Reply("opened", view))));
        var command = "equip " + item(view, "canvas_pack");
        var pending = inbox.begin(command);
        inbox.hideScreen();
        assertTrue(inbox.waiting());
        var reply = send(view, command);
        assertTrue(inbox.accept(new StashChannel.Response(pending.request(), reply)));
        assertTrue(inbox.screenReply());
        assertFalse(inbox.showing());
        assertEquals(reply.view(), inbox.view());
        assertFalse(inbox.takePlacement());
        assertTrue(inbox.accept(new StashChannel.Response(inbox.begin("list").request(),
                new StashService.Reply("current", reply.view()))));
        assertFalse(inbox.screenReply());
    }

    @Test void containerReopensOnlyAfterBeingClosed() throws IOException {
        var v = seed(a);
        var bag = entry(v, item(v, "canvas_pack"));
        var windows = new StashWindows();
        assertFalse(windows.open(entry(v, item(v, "flask")), 1080));
        assertTrue(windows.open(bag, 1080));
        assertTrue(windows.open(entry(v, item(v, "safe_case")), 1080));
        assertFalse(windows.open(bag, 1080));
        assertEquals(bag.id(), windows.front().id());
        assertTrue(windows.close());
        assertTrue(windows.open(bag, 1080));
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
