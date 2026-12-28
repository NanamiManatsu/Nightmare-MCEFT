package io.github.nanamimanatsu.packprobe;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;

import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static io.github.nanamimanatsu.packprobe.StashMouse.Point;
import static io.github.nanamimanatsu.packprobe.StashRead.*;
import static org.lwjgl.glfw.GLFW.*;

/** One operation at a time, gated on the acknowledged stash version and rendered frames. */
final class StashPlayback {
    private static final String BAG = "canvas_pack", CELL = "cell", WATER = "flask";
    private static final String STACK = "ceramic_bead", SAFE = "safe_case";
    private static final Point BAG_SLOT = new Point(720, 574), SPLIT = root(7, 4);
    private record Action(String name, Runnable run, boolean commits) {}
    private final ArrayDeque<Action> actions = new ArrayDeque<>();
    private final StringBuilder trace = new StringBuilder();
    private final Minecraft mc;
    private final String route;
    private final StashMouse mouse;
    private final StashRead ui;
    private long version = 7; // C11 already rotated the original bag.
    private int delay;
    private UUID beads;
    private CompletableFuture<?> reload;

    StashPlayback(Minecraft mc, boolean equipped) {
        this.mc = mc;
        route = equipped ? "C13 " : "C12 ";
        mouse = new StashMouse(mc);
        ui = new StashRead(mc);
        if (equipped) {
            version = 0;
            equipment();
            return;
        }
        ordinary();
        shortcut();
        nested();
        water();
        compareLoadouts();
    }

    private void step(String name, Runnable work) { actions.add(new Action(name, work, false)); }
    private void change(String name, Runnable work) { actions.add(new Action(name, work, true)); }
    private void picture(String name) { step("show " + name, () -> ClientCheck.screenshot(mc, name)); }

    private long previousFrame = -1;

    boolean tick(long frame) {
        if (reload != null) {
            if (!reload.isDone()) return false;
            reload.join();
            reload = null;
            delay = 6;
        }
        // Client ticks can run back-to-back while the renderer is catching up.
        if (delay-- > 0 || frame == previousFrame || ui.version() < version || mc.getOverlay() != null) return false;
        previousFrame = frame;
        check(ui.version() == version, "Unexpected extra commit");
        if (actions.isEmpty()) {
            PackCheck.write("inventory.tsv", trace.toString().strip());
            return true;
        }
        var action = actions.remove();
        String event = version + "\t" + action.name();
        System.out.println(route + event);
        trace.append(event).append('\n');
        action.run().run();
        if (action.commits()) version++;
        delay = 4;
        return false;
    }

    private static void check(boolean ok, String message) {
        if (!ok) throw new IllegalStateException(message);
    }

    private void escape() { ClientCheck.press(mc, GLFW_KEY_ESCAPE); }
    private void ctrl(Point point, int key) { mouse.click(point, 0, key); }

    private void single(Point point, String id) {
        int layers = ui.layers().size();
        mouse.click(point, 0, 0);
        check(ui.id(id).equals(field(ui.state("firstClick"), "id")) && ui.state("selected") == null
                && ui.layers().size() == layers && ui.state("menu") == null, "Single click did not select " + id);
    }

    private void menu(Point point, String id) {
        int layers = ui.layers().size();
        mouse.click(point, 1, 0);
        check(ui.id(id).equals(field(field(ui.state("menu"), "item"), "id"))
                && ui.state("selected") == null && ui.layers().size() == layers, "Missing menu for " + id);
    }

    private void twice(Point point, String id, boolean container) {
        int layers = ui.layers().size();
        long start = Util.getMillis();
        single(point, id);
        mouse.click(point, 0, 0);
        check(Util.getMillis() - start <= 300, "Replay exceeded double-click interval");
        if (container) {
            check(ui.state("selected") == null && ui.layers().size() == layers + 1 && ui.id(id).equals(
                    field(field(field(ui.layers().getLast(), "grid"), "item"), "id")), "Expected space of " + id);
        } else check(ui.id(id).equals(ui.state("selected")) && ui.layers().size() == layers, "Expected detail");
    }

    private void equipment() {
        Point grip = new Point(681, 616), caseGrip = new Point(680, 769), safeCell = new Point(822, 777);
        step("full equipped", () -> {
            ctrl(BAG_SLOT, GLFW_KEY_LEFT_CONTROL);
            boolean notified = (long) ui.state("noSpaceUntil") > Util.getMillis();
            check(notified, "Missing full slot feedback");
        });
        step("full contents", () -> {
            check(ui.hasParent(CELL, BAG), "Missing battery");
            long previous = (long) ui.state("noSpaceUntil");
            ctrl(bagCell(0), GLFW_KEY_LEFT_CONTROL);
            check((long) ui.state("noSpaceUntil") > previous, "Missing full stash feedback");
        });
        picture("full");
        change("first carry to case", () -> {
            mouse.drag(bagCell(0), safeCell, 0);
            mouse.release(0);
        });
        change("first carry back", () -> {
            check(ui.hasParent(CELL, SAFE), "Battery not in case");
            mouse.drag(safeCell, bagCell(0), 0);
            mouse.release(0);
        });
        for (int x = 0; x < 3; x++) {
            int col = x;
            change("clear column " + col, () -> {
                check(ui.hasParent(CELL, BAG) && ui.number(CELL, "charge") == 72, "Changed battery");
                ctrl(root(col, 0), GLFW_KEY_LEFT_CONTROL);
            });
        }
        // Grab bottom left. The pack covers rows 0-2 when the pointer reaches the case's last row.
        step("first whole pack into case", () -> mouse.drag(grip, new Point(822, 903), 0));
        picture("intoCase");
        change("release inside case", () -> {
            check((boolean) ui.state("validDrop") && "bag".equals(field(ui.named(BAG), "slot")),
                    "Pack should fit the 3x3 interior");
            mouse.release(0);
        });
        picture("packed");
        change("return from collapsed panel", () -> {
            check(ui.hasParent(BAG, SAFE) && ui.hasParent(CELL, BAG), "Lost pack or contents");
            // The case rose by 66 pixels when the pack left its slot.
            ctrl(new Point(822, 711), GLFW_KEY_RIGHT_CONTROL);
        });
        change("re-equip whole pack", () -> {
            ui.location(BAG, 0, 0);
            check(ui.hasParent(CELL, BAG), "Lost cell");
            ctrl(ui.item(BAG), GLFW_KEY_RIGHT_ALT);
        });
        step("pull from slot", () -> mouse.drag(grip, root(0, 0), 0));
        picture("source");
        step("turn pack", () -> {
            check((boolean) ui.state("dragging"), "Drag never started on equipped bag");
            check(!(boolean) ui.state("validDrop"), "2x3 should not fit a 3x2 gap");
            ClientCheck.press(mc, GLFW_KEY_R);
        });
        picture("green");
        change("drop on first cell", () -> {
            check((boolean) ui.state("dragging") && (boolean) ui.state("validDrop")
                    && "bag".equals(field(ui.named(BAG), "slot")), "Changed before valid release");
            mouse.release(0);
        });
        change("wear again", () -> {
            ui.location(BAG, 0, 0);
            check("QUARTER_TURN".equals(field(field(ui.named(BAG), "grid"), "rotation").toString()),
                    "Expected rotated pack");
            ctrl(ui.item(BAG), GLFW_KEY_LEFT_ALT);
        });
        for (int x = 1; x <= 3; x++) {
            int col = x;
            change("return flask " + col, () -> ctrl(bagCell(col), GLFW_KEY_LEFT_CONTROL));
        }
        step("inspect slot", () -> {
            twice(BAG_SLOT, BAG, true);
            escape();
            menu(BAG_SLOT, BAG);
            escape();
        });
        step("above case bounds", () -> mouse.drag(grip, safeCell, 0));
        picture("invalid");
        step("release outside case", () -> {
            check((boolean) ui.state("dragging") && !(boolean) ui.state("validDrop"), "Accepted negative top row");
            mouse.release(0);
        });
        step("cancel escape", () -> {
            mouse.drag(caseGrip, BAG_SLOT, 0);
            escape();
            mouse.release(0);
            check(ui.state("held") == null && !(boolean) ui.state("dragging"), "Escape did not cancel");
        });
        step("cancel right", () -> {
            mouse.drag(caseGrip, BAG_SLOT, 0);
            mouse.click(BAG_SLOT, 1, 0);
            mouse.release(0);
            check(ui.state("held") == null && ui.state("menu") == null, "Right did not cancel");
        });
        change("nest equipped case", () -> {
            mouse.drag(caseGrip, BAG_SLOT, 0);
            mouse.release(0);
        });
        step("attempt cycle", () -> {
            check(ui.hasParent(SAFE, BAG), "Expected nested case");
            mouse.drag(grip, bagCell(1), 0);
        });
        picture("nestedSlot");
        step("block cycle", () -> {
            check((boolean) ui.state("dragging") && !(boolean) ui.state("validDrop"), "Accepted cycle");
            mouse.release(0);
        });
        step("full window", () -> {
            twice(BAG_SLOT, BAG, true);
            ctrl(ui.floating(0), GLFW_KEY_RIGHT_CONTROL);
            check((long) ui.state("noSpaceUntil") > Util.getMillis(), "No feedback in floating window");
            escape();
        });
    }

    private void ordinary() {
        step("hover", () -> {
            check(!mc.mouseHandler.isMouseGrabbed() && mc.player.getInventory().selected == 3,
                    "Stash cursor or hotbar not isolated");
            ClientCheck.press(mc, GLFW_KEY_1);
            ClientCheck.press(mc, GLFW_KEY_T);
            ui.location(BAG, 4, 6);
            beads = ui.id(STACK);
            mouse.move(ui.item(CELL));
        });
        step("select", () -> {
            check(mc.player.getInventory().selected == 3, "Hotbar changed inside stash");
            check(ui.id(CELL).equals(field(ui.state("hovered"), "id")), "Missing hover");
            single(ui.item(CELL), CELL);
        });
        step("right button", () -> menu(ui.item(CELL), CELL));
        picture("context");
        step("view", () -> {
            escape();
            twice(ui.item(CELL), CELL, false);
        });
        picture("detail");
        step("move and resize preview", () -> {
            var frame = ui.state("inspection");
            int x = (int) field(frame, "x"), y = (int) field(frame, "y");
            mouse.drag(new Point(x + 64, y + 10), new Point(344, 143), 0);
            mouse.release(0);
            int left = (int) field(frame, "x"), top = (int) field(frame, "y");
            check(Math.abs(left - 280) < 5 && Math.abs(top - 133) < 5, "Inspect caption missed, at " + left + "/" + top
                    + " from " + x + "/" + y + ", focus=" + mc.isWindowActive());
            int right = left + (int) field(frame, "w"), bottom = top + (int) field(frame, "h");
            mouse.drag(new Point(right + 2, bottom + 2), new Point(right + 122, bottom + 112), 0);
            mouse.release(0);
            check(Math.abs((int) field(frame, "w") - 920) < 5 && (int) field(frame, "h") > 640, "Inspect corner missed, size " + field(frame, "w")
                    + "/" + field(frame, "h") + ", focus=" + mc.isWindowActive());
        });
        picture("resized");
        step("container menu", () -> {
            var frame = ui.state("inspection");
            mouse.click(new Point((int) field(frame, "x") + (int) field(frame, "w") - 16,
                    (int) field(frame, "y") + 11), 0, 0);
            check(ui.state("selected") == null, "Close missed after resize");
            menu(ui.item(BAG), BAG);
        });
        picture("containerMenu");
        step("inspect container", () -> {
            var menu = ui.state("menu");
            mouse.click(new Point((int) field(menu, "x") + 40, (int) field(menu, "y") + 9), 0, 0);
            check(ui.id(BAG).equals(ui.state("selected")) && ui.layers().isEmpty(), "Bag inspect via menu");
        });
        picture("containerDetail");
        step("open from preview", () -> {
            // First row = equip, insure, open, offer, measured in the base dialog.
            var frame = ui.state("inspection");
            mouse.click(new Point((int) field(frame, "x") + 489, (int) field(frame, "y") + 345), 0, 0);
            check(ui.state("selected") == null && ui.layers().size() == 1, "Open action missed");
        });
        step("open", () -> {
            escape();
            twice(ui.item(BAG), BAG, true);
        });
        picture("pack");
        step("no space", () -> {
            escape();
            ctrl(ui.item(WATER), GLFW_KEY_LEFT_CONTROL);
            check((long) ui.state("noSpaceUntil") > Util.getMillis(), "Expected no destination");
        });
        step("split right", () -> split(GLFW_KEY_RIGHT_CONTROL));
        picture("split");
        step("cancel split", () -> {
            escape();
            check(ui.state("draft") == null && ui.number(STACK, "quantity") == 8, "Cancelled split changed stack");
        });
        change("split left", () -> {
            split(GLFW_KEY_LEFT_CONTROL);
            ClientCheck.press(mc, GLFW_KEY_ENTER);
        });
        change("merge", () -> {
            var halves = ui.entries().stream().filter(e -> (int) field(e, "quantity") == 4).toList();
            check(halves.size() == 2 && ui.entries().size() == 7, "Expected 4 + 4");
            mouse.drag(SPLIT, root(3, 0), 0);
            mouse.release(0);
        });
    }

    private void split(int code) {
        mouse.drag(ui.item(STACK), SPLIT, code);
        mouse.release(code);
        var draft = ui.state("draft");
        check("4".equals(field(draft, "digits")) && (boolean) field(draft, "selected"), "Expected half selected");
    }

    private void shortcut() {
        change("equip left Alt", () -> {
            check(ui.id(STACK).equals(beads) && ui.number(STACK, "quantity") == 8, "Merge changed stack identity");
            ctrl(ui.item(BAG), GLFW_KEY_LEFT_ALT);
        });
        step("Ctrl down on water", () -> {
            check("bag".equals(field(ui.named(BAG), "slot")), "Alt did not equip");
            mouse.move(ui.item(WATER));
            mouse.button(0, GLFW_PRESS, GLFW_KEY_LEFT_CONTROL);
        });
        change("Ctrl release water", () -> {
            check(ui.state("quickClick") != null && field(ui.named(WATER), "container") == null,
                    "Quick transfer before mouse release");
            mouse.release(GLFW_KEY_LEFT_CONTROL);
        });
        change("return water", () -> {
            check(ui.hasParent(WATER, BAG), "Missing water");
            ctrl(bagCell(0), GLFW_KEY_RIGHT_CONTROL);
        });
        change("whole stack left Ctrl", () -> {
            ui.location(WATER, 0, 0);
            ctrl(ui.item(STACK), GLFW_KEY_LEFT_CONTROL);
        });
        change("whole stack right Ctrl", () -> {
            check(ui.hasParent(STACK, BAG) && ui.number(STACK, "quantity") == 8, "Lost part of stack");
            ctrl(bagCell(0), GLFW_KEY_RIGHT_CONTROL);
        });
        change("battery right Ctrl", () -> {
            check(ui.id(STACK).equals(beads) && ui.number(STACK, "quantity") == 8
                    && field(ui.named(STACK), "container") == null, "Expected whole stack back");
            ctrl(ui.item(CELL), GLFW_KEY_RIGHT_CONTROL);
        });
        step("inline menu", () -> {
            check(ui.hasParent(CELL, BAG), "Expected battery in pack");
            menu(bagCell(0), CELL);
        });
        step("inline detail", () -> {
            escape();
            twice(bagCell(0), CELL, false);
        });
        change("unequip right Alt", () -> {
            escape();
            ctrl(BAG_SLOT, GLFW_KEY_RIGHT_ALT);
        });
        step("hold above slot", () -> mouse.drag(ui.item(BAG), BAG_SLOT, 0));
        step("hold until released", () -> {
            check((boolean) ui.state("dragging") && (boolean) ui.state("validDrop"), "Equip preview missing");
            check(ui.hasParent(CELL, BAG) && field(ui.named(BAG), "slot") == null, "Moved before release");
            ClientCheck.screenshot(mc, "hold");
        });
        change("release over slot", () -> mouse.release(0));
        change("Ctrl unequip", () -> {
            check("bag".equals(field(ui.named(BAG), "slot")), "Expected equipped bag");
            ctrl(BAG_SLOT, GLFW_KEY_LEFT_CONTROL);
        });
        change("Alt equip", () -> ctrl(ui.item(BAG), GLFW_KEY_RIGHT_ALT));
    }

    private void nested() {
        change("case into bag", () -> ctrl(ui.item(SAFE), GLFW_KEY_LEFT_CONTROL));
        step("open inline case", () -> {
            check(ui.hasParent(SAFE, BAG), "Nested case missing");
            twice(bagCell(1), SAFE, true);
        });
        step("open equipped", () -> {
            escape();
            menu(BAG_SLOT, BAG);
            escape();
            twice(BAG_SLOT, BAG, true);
        });
        step("move bag window", () -> {
            Object front = ui.layers().getLast();
            var from = new Point((int) field(front, "x") + 28, (int) field(front, "y") + 10);
            mouse.drag(from, new Point(456, 182), 0);
            mouse.release(0);
        });
        step("window menu", () -> menu(ui.floating(0), CELL));
        step("window detail", () -> {
            escape();
            twice(ui.floating(0), CELL, false);
        });
        step("window nested", () -> {
            escape();
            twice(ui.floating(1), SAFE, true);
        });
        picture("nested");
        step("refuse self", () -> mouse.drag(bagCell(1), ui.floating(0), 0));
        step("release invalid", () -> {
            check((boolean) ui.state("dragging") && !(boolean) ui.state("validDrop"), "Unexpected self drop at " + ui.state("dragX") + "," + ui.state("dragY")
                    + ", dragging=" + ui.state("dragging") + ", preview=" + ui.state("validDrop") + ", expected=" + ui.floating(0));
            mouse.release(0);
        });
        change("window battery left Ctrl", () -> {
            check(ui.layers().size() == 2 && ui.hasParent(SAFE, BAG), "Incorrect nesting");
            escape();
            ctrl(ui.floating(0), GLFW_KEY_LEFT_CONTROL);
        });
        change("window case right Ctrl", () -> {
            check(field(ui.named(CELL), "container") == null && ui.number(CELL, "charge") == 72, "Changed battery");
            ctrl(ui.floating(1), GLFW_KEY_RIGHT_CONTROL);
        });
        change("leave bag in stash", () -> {
            escape();
            check(ui.layers().isEmpty(), "Unclosed container");
            ctrl(BAG_SLOT, GLFW_KEY_LEFT_ALT);
        });
    }

    private void use(int expected) {
        menu(ui.item(WATER), WATER);
        var menu = ui.state("menu");
        mouse.click(new Point((int) field(menu, "x") + 45, (int) field(menu, "y") + 32), 0, 0);
        var draft = ui.state("draft");
        check(String.valueOf(expected).equals(field(draft, "digits")) && (boolean) field(draft, "selected"),
                "Expected current amount preselected");
    }

    private void compareLoadouts() {
        String rig = "field_rig";
        step("park pointer", () -> mouse.move(new Point(1150, 120)));
        picture("emptyGear");
        change("equip rig alone", () -> ctrl(ui.item(rig), GLFW_KEY_LEFT_ALT));
        picture("onlyRig");
        quickSlots();
        change("equip bag and rig", () -> ctrl(ui.item(BAG), GLFW_KEY_LEFT_ALT));
        change("equip safe case", () -> ctrl(ui.item(SAFE), GLFW_KEY_LEFT_ALT));
        step("check loadout", () -> {
            check("rig".equals(field(ui.named(rig), "slot")) && "bag".equals(field(ui.named(BAG), "slot"))
                    && "secure".equals(field(ui.named(SAFE), "slot")), "Missing equipment");
            mouse.move(new Point(1150, 120));
        });
        picture("allGear");
        change("return case", () -> returnItem(new Point(678,766),root(3,0)));
        change("return rig", () -> returnItem(new Point(678,187),root(5,0)));
        picture("onlyBag");
        change("return backpack", () -> returnItem(new Point(678,530),root(8,0)));
    }

    private void expectBinding(int number) {
        Object actual = field(field(ui.state("last"),"quickSlots"),"items");
        var expected = number < 0 ? java.util.Map.of() : java.util.Map.of(number,ui.id(WATER));
        check(expected.equals(actual),"Quick slots " + actual + " expected " + expected);
        check(mc.player.getInventory().selected == 3,"Assignment escaped into host hotbar");
    }

    private Point slot(int key) {
        int height = (int)field(ui.state("layout"),"height");
        return new Point(558+(key == 0 ? 11 : key+1)*70+32,height-89);
    }

    private void quickSlots() {
        var first = new Point(822,198);
        var second = new Point(885,198);
        step("hover private stash", () -> mouse.move(ui.item(WATER)));
        step("refuse private water", () -> ClientCheck.press(mc, GLFW_KEY_4));
        change("flask into worn rig", () -> {
            expectBinding(-1);
            returnItem(ui.item(WATER),first);
        });
        step("aim at flask", () -> {
            check(ui.hasParent(WATER,"field_rig"),"Flask missed worn rig");
            mouse.move(first);
        });
        change("assign 4 by hover", () -> ClientCheck.press(mc,GLFW_KEY_4));
        picture("quickFour");
        step("drag binding", () -> {
            expectBinding(4);
            mouse.drag(first,slot(0),0);
            check((boolean)ui.state("validDrop"),"Slot 0 not accepting flask");
        });
        picture("quickDrag");
        change("release on 0", () -> mouse.release(0));
        step("open assigned water", () -> {
            expectBinding(0);
            check(ui.hasParent(WATER,"field_rig"),"Binding moved the item");
            mouse.click(slot(0),0,0);
            check("40".equals(field(ui.state("draft"),"digits")),"Expected current resource");
            escape();
            check(ui.number(WATER,"remaining")==40,"Cancel spent water");
            mouse.click(slot(0),0,0);
        });
        change("use 7 by assignment", () -> {
            mc.screen.charTyped('7',0);
            ClientCheck.press(mc,GLFW_KEY_ENTER);
        });
        step("confirm 33 left", () -> {
            expectBinding(0);
            check(ui.number(WATER,"remaining")==33 && ui.number(WATER,"durability")==100,"Wrong resource");
            mouse.move(new Point(1150,120));
        });
        picture("quickUsed");
        change("unbind by right click", () -> mouse.click(slot(0),1,0));
        step("prepare rebind", () -> { expectBinding(-1); mouse.move(first); });
        change("rebind 5", () -> ClientCheck.press(mc,GLFW_KEY_5));
        change("same rig new cell", () -> { expectBinding(5); returnItem(first,second); });
        change("back to stash", () -> { expectBinding(5); returnItem(second,root(0,0)); });
        step("discard inaccessible binding", () -> {
            expectBinding(-1);
            mouse.click(slot(5),0,0);
            check(ui.state("draft")==null,"Empty shortcut opened use");
        });
    }

    private void returnItem(Point grip, Point destination) {
        mouse.drag(grip,destination,0);
        mouse.release(0);
    }

    private void water() {
        step("full flask", () -> use(60));
        picture("use");
        change("drink 20", () -> {
            mc.screen.charTyped('2', 0);
            mc.screen.charTyped('0', 0);
            ClientCheck.press(mc, GLFW_KEY_ENTER);
        });
        step("partly full", () -> {
            check(ui.number(WATER, "remaining") == 40, "Expected 40");
            use(40);
            escape();
        });
        step("reload resources", () -> reload = mc.reloadResourcePacks());
        step("after reload", () -> {
            check(ui.entries().size() == 6, "Unexpected entry count");
            twice(ui.item(BAG), BAG, true);
            escape();
            use(40);
            escape();
            menu(ui.item(CELL), CELL);
        });
        picture("reload");
        step("close", this::escape);
    }
}
