package io.github.nanamimanatsu.mceft;

import com.mojang.blaze3d.systems.RenderSystem;
import io.github.nanamimanatsu.mceft.domain.Placement;
import io.github.nanamimanatsu.mceft.storage.StashService;
import io.github.nanamimanatsu.mceft.storage.QuickSlots;
import io.github.nanamimanatsu.mceft.StashWindows.GridPreview;
import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import io.github.nanamimanatsu.mceft.storage.StashService.View;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.*;
import java.util.function.Supplier;
import io.github.nanamimanatsu.mceft.GearDrawing.Mark;

import static io.github.nanamimanatsu.mceft.StashLayout.*;
import static org.lwjgl.glfw.GLFW.*;
import static io.github.nanamimanatsu.mceft.StashSymbols.*;

/** Server snapshots supply the stash and equipped containers. */
public class StashScreen extends Screen {
    private static final int WHITE = 0xffe1e7e8, DIM = 0xff92a5ad, EDGE = 0xff3c464a;
    private static final int GOLD = 0xffecce6a;
    private static final ResourceLocation FRAME = ResourceLocation.parse("mceft:textures/gui/frame.png");
    private GearChrome chrome;
    // A carried view is a separate server feed. It never uses the lobby inbox or its session.
    private final Supplier<View> carried;
    private final boolean course;
    private List<String> keyNames = QuickBar.DEFAULT;
    private int directUse = -1;
    private int pressedSlot = -1, hoverKey = -1;
    private String quickHint = "";
    private long quickUntil;
    private int grams;
    private final Map<String, Entry> equipped = new HashMap<>();
    private ContainerPanel panel = ContainerPanel.measure(0, 0, 0);
    private StashLayout layout;
    private int scroll, equipmentScroll;
    private UUID selected;
    private Click firstClick;
    private StashMenu menu;
    private final StashText labels = new StashText();
    private Entry hovered, readPress;
    private GridDrag held;
    private boolean dragging;
    private boolean split;
    private Entry quickClick;
    private long noSpaceUntil;
    private StashAmount draft;
    private boolean validDrop;
    private final Map<UUID,GridDrag.Destination> insertions = new HashMap<>();
    private int pressX, pressY;
    private int dragX, dragY;
    private final StashWindows windows=new StashWindows();
    private StashInspect inspection;
    private View last;
    private List<Entry> items = List.of();
    private boolean customFrame;
    private int iconGeneration = -1;

    StashScreen() { this(false); }

    StashScreen(boolean course) {
        super(Component.literal(course ? "装备" : "物资整备"));
        this.course = course;
        this.carried = null;
    }

    protected StashScreen(Component title, Supplier<View> carried) {
        super(title);
        this.carried = Objects.requireNonNull(carried);
        this.course = false;
    }

    private boolean lobby() { return carried == null && !course; }
    private View feed() { return carried == null ? Mceft.INBOX.view() : carried.get(); }
    protected void moveCarried(View origin, Entry item, UUID parent, Placement.Grid grid) {}
    protected boolean hasChart() { return false; }
    protected boolean showMap() { return false; }
    protected void map(boolean on) {}
    protected void chart(GuiGraphics g,int mx,int my,int height) {}
    protected boolean chartClick(int x,int y) { return false; }
    protected boolean chartScroll(int x,int y,double delta) { return false; }
    protected final void keyNames(List<String> keys) { keyNames = List.copyOf(keys); }
    protected QuickSlots bindings() { return last.quickSlots(); }
    protected boolean canBind(Entry item) {
        return carried == null && QuickSlots.accessible(item,last.items());
    }

    protected void setShortcut(int key, Entry item, boolean remove) {
        if (carried != null) return;
        String action = (remove ? "unbind " : "bind ") + key + " " + item.id();
        PacketDistributor.sendToServer(Mceft.INBOX.begin(action));
    }

    private int shortcutAt(int x, int y) {
        if (showMap() || windows.at(x,y) != null) return -1;
        return QuickBar.slotAt(x,y,layout.height());
    }

    private void changeShortcut(int key, Entry item, boolean toggle) {
        firstClick = null;
        if (!QuickSlots.assignable(key) || !canBind(item)) {
            quickHint = !QuickSlots.assignable(key) ? "该位置由武器或投掷物使用"
                    : carried != null ? "此物品不可绑定" : "可绑定已装备胸挂内有余量的水壶";
            quickUntil = net.minecraft.Util.getMillis() + 1800;
            return;
        }
        quickUntil = 0;
        boolean same = bindings().key(item.id()) == key;
        if (toggle || !same) setShortcut(key,item,same);
    }

    /** A fresh key edge in the equipment page assigns an item, never uses it. */
    public final boolean bindHovered(int key) {
        if (!QuickSlots.assignable(key) || last == null || last != feed() || selected != null
                || draft != null || menu != null || held != null || quickClick != null || showMap()
                || windows.moving() || carried == null && Mceft.INBOX.waiting()) return false;
        if (hovered == null) return false;
        changeShortcut(key,hovered,true);
        return true;
    }

    private void activateShortcut(int key) {
        var item = bindings().resolve(key,last.items());
        if (item != null && canBind(item) && carried == null)
            draft = StashAmount.quick(key,item,layout.height());
    }

    /** Only the isolated course may open the amount dialog over the field. */
    final void directUse(int key) {
        if (!course || !QuickSlots.assignable(key)) throw new IllegalArgumentException("Not a course shortcut");
        directUse = key;
    }
    protected String mapHint() { return ""; }
    protected final int screenX(int x) { return layout.screenX(x); }
    protected final int screenY(int y) { return layout.screenY(y); }
    protected final int logicalX(double x) { return layout.x(x); }
    protected final int logicalY(double y) { return layout.y(y); }
    protected final int logicalHeight() { return layout.height(); }

    protected final int[] tabCenter(boolean map) {
        return new int[]{layout.screenX(tabX(tabIndex(map ? MAP_TAB : GEAR_TAB,lobby())) + 61), layout.screenY(27)};
    }

    @Override protected void init() {
        firstClick=null;
        draft = null;
        menu = null;
        cancelDrag();
        layout = StashLayout.fit(width, height);
        chrome = new GearChrome(layout,font,labels);
        if (directUse >= 0 && last == null && feed() != null) {
            sync(feed());
            activateShortcut(directUse);
        }
        if (inspection!=null) inspection.fit(layout.height());
        equipmentScroll = Math.min(equipmentScroll, maxEquipmentScroll());
        if (last != null) {
            scroll = Math.min(scroll, maxScroll());
            windows.sync(last.items(),layout.height());
        }
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void onClose() {
        if (directUse >= 0) { super.onClose(); return; }
        if (draft != null) { draft=null; return; }
        if (held != null || quickClick!=null) { cancelDrag(); return; }
        if (menu != null) { menu = null; return; }
        if (selected != null) selected = null;
        else if (!windows.close()) super.onClose();
        firstClick=null;
    }

    @Override public void removed() {
        cancelDrag();
        labels.clear();
        StashIcons.clear();
        if (carried != null) return;
        if (Mceft.INBOX.showing() && Mceft.INBOX.view() != null && minecraft.getConnection() != null
                && minecraft.getConnection().getConnection().isConnected()) {
            PacketDistributor.sendToServer(Mceft.INBOX.begin("leave"));
        }
        Mceft.INBOX.clear();
    }

    private void sync(View view) {
        if (view == last) return;
        firstClick = null;
        cancelDrag();
        menu = null;
        draft = null;
        noSpaceUntil=0;
        last = view;
        windows.sync(view.items(),layout.height());
        items = view.items().stream().filter(i -> i.container() == null && i.slot() == null && i.grid().name().equals("main"))
                .sorted(Comparator.comparingInt((Entry i) -> i.grid().y()).thenComparingInt(i -> i.grid().x())).toList();
        equipped.clear();
        for (var i : view.items()) if (i.slot() != null) equipped.put(i.slot(), i);
        grams = GearWeight.grams(view.items());
        panel = ContainerPanel.measure(gridHeight("rig"), gridHeight("bag"), gridHeight("secure"));
        equipmentScroll = Math.min(equipmentScroll, maxEquipmentScroll());
        if (view.items().stream().noneMatch(i -> i.id().equals(selected))) selected = null;
        scroll = Math.min(scroll, maxScroll());
    }

    private int slotTop(String key) {
        int row = switch (key) {
            case "rig" -> panel.rig();
            case "bag" -> panel.bag();
            case "secure" -> panel.secure();
            default -> throw new IllegalArgumentException("Unknown equipment slot");
        };
        return row + 20 - equipmentScroll;
    }

    private String slotAt(int x, int y) {
        if (windows.at(x,y)!=null) return null;
        if (x >= SLOT_X && x < SLOT_X+SLOT && y >= 50 && y < layout.bottom()) {
            int rowY = y + equipmentScroll - 20;
            if (rowY >= panel.rig() && rowY < panel.rig()+128) return "rig";
            if (rowY >= panel.bag() && rowY < panel.bag()+128) return "bag";
            if (rowY >= panel.secure() && rowY < panel.secure()+128) return "secure";
        }
        return null;
    }

    private Entry at(int x, int y) {
        String slot = slotAt(x,y);
        if (slot != null) return equipped.get(slot);
        var s = surface(x,y);
        if (s != null) for (var i : last.items()) {
            if (s.overlaps(i,s.col(x),s.row(y),1,1)) return i;
        }
        return null;
    }

    private GridDrag.Surface surface(int x, int y) {
        if (last == null) return null;
        var window=windows.at(x,y);
        if (window!=null) return window.surface(x,y);
        if (carried == null && layout.inside(x,y)) {
            var root = new GridDrag.Surface(null,"main",last.layout().grids().get("main"),X,Y-scroll,CELL);
            return root.contains(x,y) ? root : null;
        }
        if (x<GRID_X-3 || x>=1213 || y<50 || y>=layout.bottom()) return null;
        for (var bag : equipped.values()) {
            var grid = new GridPreview(bag);
            var s=grid.surface(x,y,gridLeft(bag.slot()),slotTop(bag.slot()),grid.scale());
            if (s!=null) return s;
        }
        return null;
    }

    protected final void cancelDrag() {
        insertions.clear();
        held = null;
        pressedSlot = hoverKey = -1;
        readPress = null;
        quickClick = null;
        dragging = false;
        validDrop = false;
        split = false;
    }

    private void prepareDrag() {
        dragging = true;
        firstClick = null;
        insertions.clear();
        for (var entry : last.items()) {
            if (entry.template().layout().grids().isEmpty()) continue;
            var destination = held.insertion(entry,last.items());
            if (destination!=null) insertions.put(entry.id(),destination);
        }
    }

    private GridDrag.Destination insertionAt(int x,int y) {
        var entry = at(x,y);
        return entry==null ? null : insertions.get(entry.id());
    }

    private boolean validTarget(int x,int y) {
        int key = shortcutAt(x,y);
        if (key >= 0) return QuickSlots.assignable(key) && canBind(held.item());
        return carried == null ? dropCommand(x,y) != null : carriedTarget(x,y) != null;
    }

    private GridDrag.Destination carriedTarget(int x, int y) {
        var insert = insertionAt(x,y);
        return insert != null ? insert : held.carried(surface(x,y),x,y,last.items());
    }

    private String dropCommand(int x,int y) {
        var target=at(x,y);
        if (!split) {
            if (held.canMerge(target)) return "merge "+held.item().id()+" "+target.id();
            if (target!=null && insertions.containsKey(target.id())) return held.command(insertions.get(target.id()));
            if (held.canEquip(slotAt(x,y),equipped.keySet())) return "equip "+held.item().id();
        }
        var s=surface(x,y);
        return held.command(s,held.target(s,x,y,last.items()),split);
    }

    @Override public boolean mouseDragged(double mx, double my, int button, double dx, double dy) {
        if (draft!=null) {
            if (button==0 && draft.sliding) draft.slide(layout.x(mx));
            return true;
        }
        if (selected != null) {
            if (button == 0) inspection.drag(layout.x(mx), layout.y(my), layout.height());
            return true;
        }
        if (windows.moving()) {
            if (button==0) windows.drag(layout.x(mx),layout.y(my),layout.height());
            return true;
        }
        if (button==0 && quickClick!=null && held==null) {
            if (Math.abs(layout.x(mx)-pressX)>=5 || Math.abs(layout.y(my)-pressY)>=5) cancelDrag();
            return true;
        }
        if (button!=0 || held==null) return false;
        dragTo(layout.x(mx),layout.y(my));
        return true;
    }

    private void dragTo(int x, int y) {
        dragX=x;
        dragY=y;
        if (!dragging && (Math.abs(x-pressX)>=5 || Math.abs(y-pressY)>=5)) prepareDrag();
        if (dragging) validDrop=validTarget(x,y);
    }

    @Override public boolean keyPressed(int key, int scan, int mods) {
        if (draft!=null) {
            switch (key) {
                case GLFW_KEY_ESCAPE -> draft=null;
                case GLFW_KEY_ENTER, GLFW_KEY_KP_ENTER -> acceptAmount();
                case GLFW_KEY_BACKSPACE, GLFW_KEY_DELETE -> draft.erase();
                case GLFW_KEY_LEFT, GLFW_KEY_DOWN -> draft.step(-1);
                case GLFW_KEY_RIGHT, GLFW_KEY_UP -> draft.step(1);
                case GLFW_KEY_A -> { if ((mods & GLFW_MOD_CONTROL)!=0) draft.selected=true; }
                default -> { }
            }
            return true;
        }
        if (lobby() && mods == 0 && QuickSlots.assignable(key - GLFW_KEY_0)) {
            hoverKey = key;
            return true;
        }
        if (held!=null && (key==GLFW_KEY_LEFT_CONTROL || key==GLFW_KEY_RIGHT_CONTROL)) {
            split=carried==null && held.item().template().maxStack()>1;
            return true;
        }
        if (held != null && key == GLFW_KEY_R) {
            if (held.item().template().rotatable()) {
                held = held.rotate();
                prepareDrag();
                validDrop=validTarget(dragX,dragY);
            }
            return true;
        }
        return super.keyPressed(key,scan,mods);
    }

    @Override public boolean keyReleased(int key,int scan,int mods) {
        if (key == hoverKey && hoverKey >= 0) {
            hoverKey = -1;
            if (mods == 0) bindHovered(key - GLFW_KEY_0);
            return true;
        }
        if (held!=null && (key==GLFW_KEY_LEFT_CONTROL || key==GLFW_KEY_RIGHT_CONTROL)) {
            split=false;
            return true;
        }
        return super.keyReleased(key,scan,mods);
    }

    @Override public boolean mouseReleased(double mx, double my, int button) {
        if (draft!=null) {
            if (button==0) draft.sliding=false;
            return true;
        }
        if (selected != null) {
            inspection.release();
            return true;
        }
        if (windows.moving()) {
            if (button==0) windows.release();
            return true;
        }
        if (pressedSlot >= 0) {
            int key = pressedSlot;
            pressedSlot = -1;
            if (button == 0 && key == shortcutAt(layout.x(mx),layout.y(my)) && last == feed()
                    && carried == null && !Mceft.INBOX.waiting()) activateShortcut(key);
            return true;
        }
        // Within one frame MouseHandler can deliver button-up before the accumulated drag callback.
        if (carried != null && button == 0 && held != null && !dragging && last == feed()) {
            dragTo(layout.x(mx),layout.y(my));
        }
        if (button == 0 && dragging && held != null) {
            int x = layout.x(mx), y = layout.y(my);
            int key = shortcutAt(x,y);
            if (key >= 0 || carried != null) {
                try {
                    if (last != feed()) return true;
                    if (key >= 0) {
                        if (carried != null || !Mceft.INBOX.waiting()) changeShortcut(key,held.item(),false);
                    } else {
                        var dest = carriedTarget(x,y);
                        if (dest != null) moveCarried(last,held.item(),dest.parent(),dest.grid());
                    }
                } finally {
                    cancelDrag();
                }
                return true;
            }
        }
        if (carried != null) {
            if (button != 0) return true;
            var hit=readPress;
            cancelDrag();
            if (hit!=null && last==feed() && hit==at(layout.x(mx), layout.y(my))) selectOrOpen(hit);
            return true;
        }
        if ((held==null && quickClick==null) || button!=0) return false;
        int x=layout.x(mx), y=layout.y(my);
        try {
            if (Mceft.INBOX.waiting() || last!=Mceft.INBOX.view()) return true;
            if (!dragging) {
                var released=at(x,y);
                if (quickClick!=null) {
                    if (released==quickClick) return transfer(quickClick);
                } else if (released==held.item()) return selectOrOpen(held.item());
                return true;
            }
            String command=dropCommand(x,y);
            if (split) draft=StashAmount.split(command,held.item().quantity(),x,y,layout.height());
            else if (command!=null) PacketDistributor.sendToServer(Mceft.INBOX.begin(command));
        } finally {
            cancelDrag();
        }
        return true;
    }

    @Override public boolean charTyped(char c,int mods) {
        if (draft==null) return super.charTyped(c,mods);
        draft.type(c);
        return true;
    }

    private void acceptAmount() {
        String command=draft.command();
        if (command==null) return;
        draft=null;
        if (!Mceft.INBOX.waiting() && last==Mceft.INBOX.view())
            PacketDistributor.sendToServer(Mceft.INBOX.begin(command));
    }

    private void clickAmount(int x,int y,int button) {
        int u=x-draft.x, v=y-draft.y;
        if (button==1 || (u>=390 && u<420 && v>=0 && v<21)) draft=null;
        else if (u>=266 && u<400 && v>=162 && v<184) acceptAmount();
        else if (u>=345 && u<407 && v>=81 && v<113) draft.selected=true;
        else if (u>=15 && u<342 && v>=76 && v<127) {
            draft.sliding=true;
            draft.slide(x);
        }
    }

    @Override public boolean mouseClicked(double mx, double my, int button) {
        return click(mx,my,button,hasControlDown(),hasAltDown());
    }

    boolean click(double mx,double my,int button,boolean ctrl,boolean alt) {
        int x = layout.x(mx), y = layout.y(my);
        if (button != 0 && button != 1) return false;
        if (draft!=null) { clickAmount(x,y,button); return true; }
        if (windows.moving()) return true;
        if (held!=null || quickClick!=null) {
            if (button==1) { cancelDrag(); firstClick=null; }
            return true;
        }
        if (last == null || last != feed() || carried == null && Mceft.INBOX.waiting()) return true;
        if (menu != null) {
            var current = menu;
            var action = current.hit(x,y);
            if (button==0 && action!=null) {
                if (!allowed(current.item(), action)) return true;
                menu = null;
                act(current.item(),action,x,y);
                return true;
            }
            menu = null;
            if (button==0) return true;
        }
        if (selected != null) {
            if (button != 0) return true;
            if (inspection.close(x,y)) {
                onClose();
                return true;
            }
            var action = inspection.hit(x,y);
            if (action == null) inspection.press(x,y);
            else last.items().stream().filter(i -> i.id().equals(selected)).findFirst().ifPresent(i -> act(i,action,x,y));
            return true;
        }
        if (windows.press(x,y,button)) {
            firstClick=null;
            return true;
        }
        if (windows.at(x,y)==null && button == 0 && x >= 1740 && x < 1908 && y >= 0 && y < 44) {
            onClose();
            return true;
        }
        if (carried != null && button == 0 && windows.at(x,y) == null) {
            int tab = tabAt(x,y,lobby());
            if (tab == MAP_TAB || tab == GEAR_TAB) {
                firstClick = null;
                if (tab == GEAR_TAB || hasChart()) {
                    while (windows.close()) { /* Switching tabs closes child panels. */ }
                    map(tab == MAP_TAB);
                }
                return true;
            }
            if (showMap()) return chartClick(x,y);
        }
        if (showMap()) return true;
        int key = shortcutAt(x,y);
        if (key >= 0) {
            firstClick = null;
            var bound = bindings().resolve(key,last.items());
            if (button == 1 && bound != null) changeShortcut(key,bound,true);
            else if (button == 0 && bound != null) pressedSlot = key;
            return true;
        }
        var hit = at(x, y);
        if (button==1) {
            firstClick = null;
            if (hit!=null) menu = StashMenu.at(hit,x,y,layout.height(),lobby());
            return true;
        }
        if (carried != null) {
            // Clicking equipped containers remains inspect/open. Only a grid item starts a field drag.
            if (hit == null) firstClick = null;
            else {
                readPress = hit;
                if (hit.grid()!=null && hit.container()!=null) {
                    var s = surface(x,y);
                    if (s == null || !s.includes(hit)) return true;
                    held = new GridDrag(hit,s.col(x)-hit.grid().x(),s.row(y)-hit.grid().y(),hit.grid().rotation());
                    dragX=pressX=x;
                    dragY=pressY=y;
                }
            }
            return true;
        }
        if (hit!=null && alt) {
            firstClick = null;
            toggle(hit);
            return true;
        }
        if (hit!=null && ctrl) {
            firstClick=null;
            quickClick=hit;
            pressX=x;
            pressY=y;
            if (hit.grid()==null) return true;
        }
        if (hit == null) return selectOrOpen(null);
        if (hit.slot()!=null) {
            held = GridDrag.fromSlot(hit,x-SLOT_X,y-slotTop(hit.slot()));
        } else {
            var s = surface(x,y);
            split=ctrl && hit.template().maxStack()>1;
            held = new GridDrag(hit,s.col(x)-hit.grid().x(),s.row(y)-hit.grid().y(),hit.grid().rotation());
        }
        dragX=pressX=x;
        dragY=pressY=y;
        return true;
    }

    private boolean transfer(Entry item) {
        firstClick=null;
        var command=GridDrag.quickMove(item,last);
        if (command==null) noSpaceUntil=net.minecraft.Util.getMillis()+2000;
        else {
            noSpaceUntil=0;
            PacketDistributor.sendToServer(Mceft.INBOX.begin(command));
        }
        return true;
    }

    private boolean selectOrOpen(Entry hit) {
        Click previous = firstClick;
        firstClick = null;
        if (hit == null) return false;
        var click = new Click(hit.id(), net.minecraft.Util.getMillis());
        switch (click.action(previous,!hit.template().layout().grids().isEmpty())) {
            case SELECT -> firstClick = click;
            case OPEN -> windows.open(hit,layout.height());
            case INSPECT -> inspect(hit);
        }
        return true;
    }

    private void inspect(Entry item) {
        inspection = new StashInspect(item,lobby(),layout.height());
        selected = item.id();
    }

    private void act(Entry item, StashMenu.Action action, int x, int y) {
        if (!allowed(item,action)) return;
        switch (action) {
            case INSPECT -> inspect(item);
            case OPEN -> {
                selected = null;
                windows.open(item,layout.height());
            }
            case USE -> draft=StashAmount.use(item,x,y,layout.height());
            case EQUIP, UNEQUIP -> toggle(item);
            default -> { }
        }
    }

    private void toggle(Entry i) {
        if (Mceft.INBOX.waiting() || !StashMenu.canToggle(i,equipped.keySet())) return;
        if (i.slot()!=null) transfer(i);
        else PacketDistributor.sendToServer(Mceft.INBOX.begin("equip " + i.id()));
        selected = null;
    }

    private int maxScroll() { return carried != null ? 0 : Math.max(0, last.layout().grids().get("main").height()*CELL - layout.gridHeight()); }
    private int maxEquipmentScroll() { return Math.max(0, panel.bottom() - layout.bottom()); }

    @Override public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (draft!=null || menu!=null || windows.moving() || windows.at(layout.x(mx),layout.y(my))!=null) return true;
        if (last == null || selected != null) return false;
        if (showMap()) return chartScroll(layout.x(mx),layout.y(my),vertical);
        firstClick = null;
        int x = layout.x(mx), y = layout.y(my), delta = (int)Math.round(vertical * CELL);
        if (x >= 620 && x <= 1225 && y >= 48 && y < layout.bottom()) {
            equipmentScroll = Math.clamp(equipmentScroll - delta, 0, maxEquipmentScroll());
        } else if (layout.inside(x,y)) scroll = Math.clamp(scroll - delta, 0, maxScroll());
        else return false;
        return true;
    }

    private float pixels(GuiGraphics g) {
        return g.pose().last().pose().m00()*(float)minecraft.getWindow().getGuiScale();
    }

    private int fontPx(GuiGraphics g,float size) {
        return StashType.pixels(size*8,pixels(g));
    }

    private void text(GuiGraphics g,String label,int x,int y,float size,int color) {
        labels.draw(g,font,label,x,y,fontPx(g,size),color,false,false);
    }

    private void right(GuiGraphics g,String label,int x,int y,float size,int color) {
        labels.draw(g,font,label,x,y,fontPx(g,size),color,true,false);
    }

    private String bindingHint(Entry item) {
        if (!canBind(item)) return "";
        int key = bindings().key(item.id());
        if (key >= 0) return "  ·  再按 " + QuickBar.caption(keyNames,key) + " 解绑";
        for (int n = 4; n <= 10; n++) {
            if (!bindings().items().containsKey(n % 10)) return "  ·  按 " + QuickBar.caption(keyNames,n % 10) + " 绑定";
        }
        return "  ·  拖至快捷栏换绑";
    }

    static String name(Entry i) {
        return switch (i.template().key()) {
            case "mceft:depot_plan" -> "转运仓平面图";
            case "mceft:yard_plan" -> "货场平面图";
            case "mceft:field_compass" -> "指南针";
            case "mceft:field_rig" -> "分袋胸挂";
            case "mceft:safe_case" -> "便携安全箱";
            case "mceft:canvas_pack" -> "帆布背包";
            case "mceft:cell" -> "便携电池";
            case "mceft:ceramic_bead" -> "陶珠";
            case "mceft:flask" -> "野外水壶";
            default -> Component.translatableWithFallback("item." + i.template().key().replace(':','.'),
                    i.template().key()).getString();
        };
    }

    private static String amount(Entry i) {
        if (i.template().capacity() > 0) return i.remaining() + "/" + i.template().capacity();
        if (i.charge() >= 0) return i.charge() + "%";
        if (i.quantity() > 1) return Integer.toString(i.quantity());
        return "";
    }

    private void frame(GuiGraphics g, int x, int y, int w, int h) {
        if (!customFrame) {
            outline(g,x, y, w, h, EDGE);
            return;
        }
        int[] xx = {x, x+8, x+w-8, x+w}, yy = {y, y+8, y+h-8, y+h};
        RenderSystem.enableBlend();
        for (int a = 0; a < 3; a++) for (int b = 0; b < 3; b++) {
            g.blit(FRAME, xx[a], yy[b], xx[a+1]-xx[a], yy[b+1]-yy[b], a*8f, b*8f, 8, 8, 24, 24);
        }
        RenderSystem.disableBlend();
    }

    @Override public void render(GuiGraphics g, int mx, int my, float partial) {
        var view = feed();
        if (view == null) { super.onClose(); return; }
        if (directUse >= 0) {
            if (draft == null || view != last || Mceft.INBOX.waiting()) { super.onClose(); return; }
            var pose = g.pose();
            pose.pushPose();
            pose.translate(layout.left(),layout.top(),0);
            pose.scale(layout.scale(),layout.scale(),1);
            drawAmount(g,layout.x(mx),layout.y(my));
            pose.popPose();
            return;
        }
        boolean reload = iconGeneration != StashIcons.generation();
        if (reload) {
            labels.clear();
            customFrame = minecraft.getResourceManager().getResource(FRAME).isPresent();
        }
        if (reload || last != view) {
            for (var i : view.items()) StashIcons.prepare(g, i.template());
            iconGeneration = StashIcons.generation();
        }
        sync(view);
        int x = layout.x(mx), y = layout.y(my);
        g.fill(0,0,width,height,0xff030609);
        var p = g.pose();
        p.pushPose();
        p.translate(layout.left(), layout.top(), 0);
        p.scale(layout.scale(), layout.scale(), 1);
        int bottom = layout.bottom();
        GearArt.background(g,layout.height());
        boolean back = x>=1740 && y<44 && windows.at(x,y)==null;
        if (showMap()) {
            hovered=null;
            chart(g,x,y,layout.height());
            chrome.navigation(g,back,x,y,lobby(),true,hasChart());
            p.popPose();
            return;
        }
        g.fillGradient(12,49,616,bottom,0x38131522,0x63000104);
        g.fillGradient(621,49,1216,bottom,0x14122630,0x52030607);
        g.fill(617,49,621,bottom,0x62111e26);
        frame(g,11,48,carried == null ? 1897 : 1213,bottom-48);
        if (dragging) validDrop = validTarget(dragX,dragY);
        hovered = draft == null && menu == null && selected == null && !dragging && !windows.moving() ? at(x,y) : null;
        chrome.equipment(g,lobby(),grams);
        containers(g);
        if (carried == null) stash(g);
        chrome.navigation(g,back,x,y,lobby(),false,hasChart());
        int row = QuickBar.top(layout.height());
        chrome.header(g,QuickBar.LEFT,row-26,128,"快捷栏",false);
        int over = shortcutAt(x,y);
        QuickBar.row(g,labels,keyNames,last,bindings(),QuickBar.LEFT,row,false,pressedSlot,over,
                dragging ? validDrop ? 1 : -1 : 0);
        if (lobby()) chrome.footer(g);
        var target=dragging ? windows.at(dragX,dragY) : null;
        if (dragging && target==null && over < 0) previewCells(g,dragX,dragY,false);
        for (var window : windows.layers()) {
            containerWindow(g,window);
            if (window==target) previewCells(g,dragX,dragY,true);
        }
        if (dragging) preview(g,dragX,dragY);
        if (!dragging && net.minecraft.Util.getMillis() < quickUntil) {
            text(g,quickHint,650,55,1.7f,0xffffbd85);
        } else if (!dragging && net.minecraft.Util.getMillis()<noSpaceUntil) {
            text(g,"没有可用空间，请检查装备容器或仓库",650,55,1.7f,0xffffbd85);
        } else if (carried == null && !dragging && (Mceft.INBOX.status().equals("rejected") || Mceft.INBOX.status().equals("stale"))) {
            text(g,"操作未完成，请检查槽位或仓库空间",650,55,1.7f,0xffffbd85);
        }
        if (selected != null) {
            view.items().stream().filter(i -> i.id().equals(selected)).findFirst().ifPresent(i -> detail(g,i,x,y));
        }
        if (draft!=null) {
            drawAmount(g,x,y);
        } else if (menu != null) {
            drawMenu(g,x,y);
        } else if (carried!=null && selected==null && tabAt(x,y,false)==MAP_TAB && !hasChart()) {
            String hint=mapHint();
            int px=fontPx(g,1.675f);
            int w=Math.round(labels.width(font,hint,px)/pixels(g))+22;
            g.fill(x+16,48,x+w+16,78,0xf9000000);
            outline(g,x+16,48,w,30,EDGE);
            labels.draw(g,font,hint,x+27,55,px,DIM,false,false);
        } else if (!dragging && selected == null && (hovered != null || bindings().resolve(over,last.items()) != null)) {
            var item = hovered != null ? hovered : bindings().resolve(over,last.items());
            String label = name(item) + (hovered != null ? bindingHint(item) :
                    carried == null ? "  ·  左键使用  ·  右键解绑" : "  ·  右键解绑");
            int px = fontPx(g,1.75f);
            label = labels.fit(font,label,px,(int)(428*pixels(g)));
            int w = Math.round(labels.width(font,label,px)/pixels(g))+22;
            int tx = Math.max(2,Math.min(WIDTH-w-8,x+16)), ty = Math.min(y+16,layout.height()-35);
            g.fill(tx,ty,tx+w,ty+32,0xf9000000);
            outline(g,tx,ty,w,32,EDGE);
            labels.draw(g,font,label,tx+10,ty+8,px,WHITE,false,false);
        }
        p.popPose();
    }

    private void drawAmount(GuiGraphics g,int mx,int my) {
        var d=draft;
        int x=d.x, y=d.y, w=StashAmount.WIDTH, h=StashAmount.HEIGHT;
        g.fill(0,0,WIDTH,layout.height(),0x73000000);
        g.fill(x,y,x+w,y+h,0xff030404);
        g.fill(x+2,y+2,x+w-2,y+20,0xff1c1e1f);
        outline(g,x,y,w,h,0xff5a6163);
        text(g,d.title,x+8,y+3,1.75f,WHITE);
        g.fill(x+390,y+2,x+418,y+19,0xff581716);
        text(g,"×",x+399,y+2,1.8f,WHITE);
        g.fill(x+10,y+76,x+410,y+127,0xff201c1d);
        int left=x+30, line=y+97;
        g.fill(left,line,left+301,line+3,0xff545254);
        int ticks=Math.min(d.max,61);
        for (int j=0;j<ticks;j++) {
            int u=left+(ticks==1 ? 300 : j*300/(ticks-1));
            g.fill(u,line,u+2,line+3,WHITE);
        }
        int knob=left+d.knob();
        g.fill(knob-8,line+7,knob+9,line+24,0xff363536);
        g.fill(knob-1,line+12,knob+1,line+18,WHITE);
        g.fill(x+346,y+84,x+404,y+109,0xff070707);
        String value=d.digits();
        int px=fontPx(g,2.2f);
        while (px>8 && labels.width(font,value,px)>54*pixels(g)) px--;
        int width=Math.round(labels.width(font,value,px)/pixels(g));
        int start=x+375-width/2;
        if (d.selected) g.fill(start-1,y+86,start+width+2,y+107,0xff557a9d);
        boolean valid=d.command()!=null;
        labels.draw(g,font,value,start,y+96-Math.round(px/pixels(g)/2),px,valid ? WHITE : 0xffff766a,false,false);
        if (!valid) text(g,"请输入 1 – "+d.max,x+20,y+165,1.6f,0xffff887d);
        boolean hot=mx>=x+266 && mx<x+400 && my>=y+162 && my<y+184;
        g.fill(x+266,y+162,x+400,y+184,hot && valid ? 0xff454d50 : 0xff191b1c);
        text(g,"接受",x+320,y+166,1.625f,valid ? WHITE : DIM);
    }

    private boolean allowed(Entry item, StashMenu.Action action) {
        return carried == null ? StashMenu.supported(item,action,equipped.keySet())
                : action == StashMenu.Action.INSPECT || action == StashMenu.Action.OPEN;
    }

    private void actionButton(GuiGraphics g, Entry item, StashMenu.Action action, int x, int y, int w, boolean hover) {
        boolean active = allowed(item,action);
        int ink = !active ? 0xff727676 : hover ? 0xff14191b : WHITE;
        int bg = switch (action) {
            case DISCARD -> 0xff310f10;
            case WISH -> 0xff0d2630;
            default -> !active ? 0xff17191a : hover ? 0xffc4ced0 : 0xff252728;
        };
        g.fill(x+2,y,x+w,y+16,bg);
        g.fill(x,y+2,x+2,y+16,bg);
        g.fill(x,y+16,x+w-2,y+18,bg);
        if (action == StashMenu.Action.FIXED) {
            g.fill(x+w/2-1,y,x+w/2+1,y+18,0xff0b0c0d);
            TACK.draw(g,x+w/4-6,y+3,12,ink);
            LOCK.draw(g,x+w*3/4-6,y+3,12,ink);
            return;
        }
        var mark = switch (action) {
            case INSPECT -> INFO;
            case EQUIP, UNEQUIP -> VEST;
            case OPEN -> OPEN_BOX;
            case USE -> USE_ITEM;
            case MODIFY -> GEAR;
            case INSURE -> SHIELD;
            case REPAIR -> TOOL;
            case OFFER -> CART;
            case FIND -> SEARCH;
            case RELATED, REQUIRED -> RELATION;
            case WISH -> HEART;
            case DISCARD -> TRASH;
            default -> GRID;
        };
        mark.draw(g,x+15,y+3,12,ink);
        text(g,action.label,x+43,y+3,1.43f,ink);
        if (action == StashMenu.Action.WISH) text(g,"›",x+w-13,y-1,2f,ink);
    }

    private void drawMenu(GuiGraphics g,int mx,int my) {
        int x=menu.x(), y=menu.y(), w=StashMenu.WIDTH;
        g.fill(x-5,y-5,x+w+5,y+menu.height()+4,0x48000000);
        g.fill(x-2,y-2,x+w+2,y+menu.height(),0xfa000000);
        for (int i=0; i<menu.rows().size(); i++) {
            var action=menu.rows().get(i);
            if (action == StashMenu.Action.DISCARD) g.fill(x,menu.top(i)-5,x+w,menu.top(i)-4,EDGE);
            actionButton(g,menu.item(),action,x,menu.top(i),w,menu.hit(mx,my)==action);
        }
    }

    private void clip(GuiGraphics g, int x, int y, int w, int h) {
        // Scissors use whole GUI units. Round outward so snapped pixel borders survive GUI scaling.
        float scale = layout.scale();
        g.enableScissor(layout.left()+(int)Math.floor(x*scale),layout.top()+(int)Math.floor(y*scale),
                layout.left()+(int)Math.ceil((x+w)*scale),layout.top()+(int)Math.ceil((y+h)*scale));
    }

    // Snap grid lines to framebuffer pixels after all GUI and container scales.
    private void outline(GuiGraphics g,int x,int y,int w,int h,int color) {
        lines(g,x,y,w,h,color,1,1);
    }

    static void lines(GuiGraphics g,int x,int y,int w,int h,int color,int cols,int rows) {
        var pose = g.pose();
        var m = pose.last().pose();
        float scale = (float)net.minecraft.client.Minecraft.getInstance().getWindow().getGuiScale();
        int left = Math.round((m.m30()+x*m.m00())*scale);
        int top = Math.round((m.m31()+y*m.m11())*scale);
        int right = Math.round((m.m30()+(x+w)*m.m00())*scale);
        int bottom = Math.round((m.m31()+(y+h)*m.m11())*scale);
        pose.pushPose();
        pose.last().pose().identity().translation(0,0,m.m32()).scale(1/scale,1/scale,1);
        for (int a=1;a<cols;a++) {
            int u = Math.round((m.m30()+(x+a*CELL)*m.m00())*scale);
            g.fill(u,top,u+1,bottom,0xff292c2d);
        }
        for (int b=1;b<rows;b++) {
            int v = Math.round((m.m31()+(y+b*CELL)*m.m11())*scale);
            g.fill(left,v,right,v+1,0xff292c2d);
        }
        g.renderOutline(left,top,right-left,bottom-top,color);
        pose.popPose();
    }

    private void cells(GuiGraphics g,int x,int y,int cols,int rows) {
        for (int a=0;a<cols;a++) for (int b=0;b<rows;b++) {
            int u=x+a*CELL, v=y+b*CELL;
            g.fillGradient(u,v,u+CELL,v+CELL,0xff1a1b1b,0xff111213);
        }
        lines(g,x,y,cols*CELL,rows*CELL,0xff51595c,cols,rows);
    }

    private void bar(GuiGraphics g,int x,int y,int h,int value,int max) {
        int len = h*h/(h+max), pos = y + (h-len)*value/Math.max(max,1);
        g.fill(x,y,x+6,y+h,0xff11181b);
        g.fill(x,pos,x+6,pos+len,0xffa4b6bd);
    }

    private void containers(GuiGraphics g) {
        clip(g,623,50,590,layout.bottom()-50);
        g.pose().pushPose();
        g.pose().translate(0,-equipmentScroll,0);
        equipmentRow(g,"rig",panel.rig(),"战术胸挂",Mark.RIG);
        int pockets = panel.pockets(), y = pockets + 20;
        chrome.header(g,SLOT_X,pockets,128,"口袋",false);
        for (int j=0;j<4;j++) cells(g,SLOT_X+j*70,y,1,j==1||j==2?2:1);
        chrome.header(g,946,pockets,128,"特殊装备栏",false);
        for (int j=0;j<3;j++) {
            int x = 946+j*73;
            GearArt.mark(g,Mark.SPECIAL,x,y,65,65);
            text(g,"SPEC",x+10,y+24,2f,0xff52595b);
        }
        equipmentRow(g,"bag",panel.bag(),"背包",Mark.BAG);
        equipmentRow(g,"secure",panel.secure(),"安全箱栏",Mark.SAFE);
        g.pose().popPose();
        g.disableScissor();
        if (maxEquipmentScroll() > 0) bar(g,1217,51,layout.bottom()-53,equipmentScroll,maxEquipmentScroll());
    }

    private void stash(GuiGraphics g) {
        int rows = last.layout().grids().get("main").height();
        if (course) {
            chrome.header(g,X,56,155,"物品",false);
        } else {
            chrome.filters(g);
            int used = items.stream().mapToInt(i -> i.template().size().width()*i.template().size().height()).sum();
            right(g,"仓库    "+used+" / "+(rows*COLUMNS)+" 格",1893,54,2.1f,WHITE);
        }
        clip(g,X,Y,CELL*COLUMNS,layout.gridHeight());
        int start = scroll / CELL;
        int visible = Math.min(rows-start,layout.gridHeight()/CELL+2);
        cells(g,X,Y-scroll%CELL,COLUMNS,visible);
        var visibleItems = new ArrayList<Entry>();
        for (var i : items) {
            int y = Y-scroll+i.grid().y()*CELL;
            if (y < layout.bottom() && y + i.template().footprint(i.grid().rotation()).height()*CELL > Y) {
                visibleItems.add(i);
            }
        }
        drawGridItems(g,visibleItems,X,Y-scroll);
        if (rows*CELL < layout.gridHeight()) {
            int end=Y+rows*CELL;
            g.fill(X,end,X+CELL*COLUMNS,layout.bottom(),0xff0a0e11);
        }
        g.disableScissor();
        if (maxScroll()>0) bar(g,1899,Y,layout.gridHeight(),scroll,maxScroll());
        outline(g,X,Y,COLUMNS*CELL,Math.min(rows*CELL,layout.gridHeight()),0xff51595c);
    }

    private boolean highlighted(Entry item) {
        return !dragging && (hovered != null ? hovered == item : firstClick != null && firstClick.id().equals(item.id()));
    }

    private void drawGridItems(GuiGraphics g, List<Entry> entries, int x, int y) {
        for (var i : entries) drawAt(g,i,x,y);
        // Adjacent backgrounds can overlap by a pixel at fractional GUI scales.
        for (var i : entries) {
            var grid = i.grid();
            var size = i.template().footprint(grid.rotation());
            int color = highlighted(i) ? GOLD : 0xff59636a;
            if (dragging && held.item().id().equals(i.id())) color = validDrop ? 0xff73eb99 : 0xffff6256;
            outline(g,x+grid.x()*CELL,y+grid.y()*CELL,size.width()*CELL,size.height()*CELL,color);
        }
    }

    private void drawAt(GuiGraphics g, Entry i, int x, int y) {
        var s = i.template().footprint(i.grid().rotation());
        if (dragging && held.item().id().equals(i.id())) {
            int left=x+i.grid().x()*CELL, top=y+i.grid().y()*CELL;
            int color = validDrop ? 0xff73eb99 : 0xffff6256;
            g.fill(left,top,left+s.width()*CELL,top+s.height()*CELL,(color & 0xffffff) | 0x55000000);
            return;
        }
        drawItem(g,i,x+i.grid().x()*CELL,y+i.grid().y()*CELL,s.width()*CELL,s.height()*CELL);
    }

    private void drawItem(GuiGraphics g, Entry i, int x, int y, int w, int h) {
        int color = switch (i.template().key()) {
            case "mceft:safe_case", "mceft:canvas_pack" -> 0xff302537;
            case "mceft:field_rig" -> 0xff343638;
            case "mceft:flask" -> 0xff27434d;
            case "mceft:cell" -> 0xff4e482d;
            default -> 0xff353a3e;
        };
        g.fillGradient(x,y,x+w,y+h,color,0xff1b1d1e);
        if (dragging && !split && insertions.containsKey(i.id())) g.fill(x,y,x+w,y+h,0x667c7604);
        icon(g,i,x,y,w,h,i.grid()!=null && i.grid().rotation()==Placement.Rotation.QUARTER_TURN);
        itemLabels(g,i,x,y,w,h);
    }

    private void itemLabels(GuiGraphics g, Entry item, int x, int y, int w, int h) {
        var pose = g.pose();
        var m = pose.last().pose();
        float gui = (float)minecraft.getWindow().getGuiScale();
        int right = Math.round((m.m30()+(x+w)*m.m00())*gui)-3;
        int top = Math.round((m.m31()+y*m.m11())*gui)+2;
        int bottom = Math.round((m.m31()+(y+h)*m.m11())*gui)-3;
        int width = right-Math.round((m.m30()+x*m.m00())*gui)-3;
        int px = fontPx(g,1.5f);
        int key = bindings().key(item.id());
        String hotkey = key < 0 ? "" : labels.fit(font,QuickBar.caption(keyNames,key),px,Math.max(0,width-5));
        int badge = hotkey.isEmpty() ? 0 : labels.width(font,hotkey,px)+5;
        int labelWidth = width - (badge == 0 ? 0 : badge+2);
        String label = name(item);
        if (labels.width(font,label,px) > labelWidth) {
            label = switch (item.template().key()) {
                case "mceft:field_compass" -> "罗盘";
                case "mceft:cell" -> "电池";
                case "mceft:depot_plan", "mceft:yard_plan" -> "地图";
                case "mceft:flask" -> "水壶";
                case "mceft:field_rig" -> "胸挂";
                case "mceft:safe_case" -> "安全箱";
                case "mceft:canvas_pack" -> "背包";
                default -> label;
            };
        }
        pose.pushPose();
        pose.last().pose().identity().translation(0,0,m.m32()).scale(1/gui,1/gui,1);
        if (bottom-top >= 2*px+2) {
            if (badge > 0) {
                GearArt.mark(g,Mark.TAG_KEY,right-width,top,badge,px+3);
                labels.draw(g,font,hotkey,right-width+2,top+1,px,0xff16202a,false,false);
            }
            if (labelWidth > 0) labels.draw(g,font,labels.fit(font,label,px,labelWidth),right,top,px,WHITE,true,true);
        }
        String amount = amount(item);
        if (!amount.isEmpty()) {
            int digits = px;
            while (digits>7 && labels.width(font,amount,digits)>width) digits--;
            labels.draw(g,font,amount,right,bottom-digits,digits,item.template().capacity()>0?0xffff542c:0xffdfdfba,true,true);
        }
        pose.popPose();
    }

    private void icon(GuiGraphics g, Entry i, int x, int y, int w, int h, boolean rotated) {
        int side = Math.min(w,h)-4;
        if (i.template().key().equals("mceft:flask") || i.template().key().equals("mceft:cell")) {
            side = Math.min(Math.max(w,h)-6, Math.min(w,h)*4/3);
        }
        g.pose().pushPose();
        g.pose().translate(x+w/2,y+h/2,0);
        if (rotated) g.pose().mulPose(com.mojang.math.Axis.ZP.rotationDegrees(90));
        StashIcons.draw(g,i.template(),-side/2,-side/2,side);
        g.pose().popPose();
    }

    private void previewCells(GuiGraphics g,int x,int y,boolean floating) {
        var s = surface(x,y);
        var size = held.item().template().footprint(held.rotation());
        // The destination snaps to the grid. The icon moves continuously with the pointer.
        boolean insert = !split && insertionAt(x,y)!=null;
        if (s != null && !insert) {
            int col = s.col(x)-held.dx(), row = s.row(y)-held.dy();
            int x0 = Math.round(s.left()+Math.max(0,col)*s.pitch());
            int y0 = Math.round(s.top()+Math.max(0,row)*s.pitch());
            int x1 = Math.round(s.left()+Math.min(s.area().width(),col+size.width())*s.pitch());
            int y1 = Math.round(s.top()+Math.min(s.area().height(),row+size.height())*s.pitch());
            g.fill(x0,floating ? y0 : Math.max(y0,s.parent()==null ? Y : 50),x1,floating ? y1 : Math.min(y1,layout.bottom()),
                    validDrop ? 0x70059d24 : 0x80bb1915);
        }
    }

    private void preview(GuiGraphics g,int x,int y) {
        var size=held.item().template().footprint(held.rotation());
        float pitch = CELL;
        int left = x-Math.round((held.dx()+0.5f)*pitch);
        int top = y-Math.round((held.dy()+0.5f)*pitch);
        int w = Math.round(size.width()*pitch), h = Math.round(size.height()*pitch);
        int color = validDrop ? 0xff73eb99 : 0xffff6256;
        icon(g,held.item(),left,top,w,h,held.rotation()==Placement.Rotation.QUARTER_TURN);
        if (split && validDrop) {
            text(g,"÷",left+w-8,top-6,2.2f,color);
        }
    }

    private int gridHeight(String key) {
        if (!equipped.containsKey(key)) return 0;
        var grid = new GridPreview(equipped.get(key));
        return Math.round(grid.height()*grid.scale());
    }

    private void equipmentRow(GuiGraphics g, String key, int y, String label, Mark ghost) {
        var item = equipped.get(key);
        if (item == null) {
            chrome.slot(g,SLOT_X,y,SLOT,SLOT,label,ghost);
            if (dragging && held.canEquip(key,equipped.keySet())) {
                outline(g,656,y+20,128,128,0xff00ff16);
            }
            return;
        }
        if (dragging && held.item().id().equals(item.id())) {
            chrome.slot(g,SLOT_X,y,SLOT,SLOT,label,ghost);
            outline(g,656,y+20,128,128,validDrop ? 0xff73eb99 : 0xffff6256);
        } else {
            chrome.header(g,SLOT_X,y,SLOT,label,true);
            drawItem(g,item,656,y+20,128,128);
            outline(g,656,y+20,128,128,highlighted(item) ? GOLD : 0xff59636a);
        }
        var grid = new GridPreview(item);
        g.pose().pushPose();
        g.pose().translate(gridLeft(key),y+20,0);
        g.pose().scale(grid.scale(),grid.scale(),1);
        drawContents(g,grid);
        g.pose().popPose();
    }

    private void drawContents(GuiGraphics g, GridPreview grid) {
        var bag = grid.item();
        var grids = bag.template().layout().grids();
        var keys = grid.keys();
        int offset = 0;
        for (String key : keys) {
            var area = grids.get(key);
            cells(g,offset,0,area.width(),area.height());
            var visibleItems = new ArrayList<Entry>();
            for (var child : last.items()) {
                if (bag.id().equals(child.container()) && child.grid().name().equals(key)) {
                    visibleItems.add(child);
                }
            }
            drawGridItems(g,visibleItems,offset,0);
            offset += area.width()*CELL+7;
        }
    }

    private void containerWindow(GuiGraphics g,StashWindows.Window window) {
        var grid=window.grid();
        int x=window.x(),y=window.y(),w=window.w(),h=window.h();
        boolean active=window==windows.front();
        g.fill(x-3,y-3,x+w+3,y+h+3,0x90000000);
        g.fill(x,y,x+w,y+h,0xff090b0c);
        g.fill(x+2,y+2,x+w-2,y+22,active ? 0xff27292a : 0xff1c2021);
        outline(g,x,y,w,h,active ? GOLD : EDGE);
        SEARCH.draw(g,x+6,y+5,13,active ? GOLD : DIM);
        text(g,labels.fit(font,name(grid.item()),fontPx(g,1.75f),(int)((w-58)*pixels(g))),x+23,y+4,1.75f,WHITE);
        g.fill(x+w-30,y+3,x+w-3,y+21,0xff641c18);
        text(g,"×",x+w-21,y+4,1.8f,WHITE);
        g.pose().pushPose();
        g.pose().translate(window.left(),window.top(),0);
        g.pose().scale(window.scale(),window.scale(),1);
        drawContents(g,grid);
        g.pose().popPose();
    }

    private void detail(GuiGraphics g, Entry i, int mx, int my) {
        var d = inspection;
        int x = d.x(), y = d.y(), w = d.w(), h = d.h(), right = x + w;
        var t = i.template();
        g.fill(x-3,y-3,right+3,y+h+3,0x78000000);
        g.fill(x,y,right,y+h,0xff010101);
        GearArt.mark(g,Mark.INSPECT,x+2,y+22,w-4,d.panelTop()-y-22);
        g.fill(x+2,y+2,right-2,y+22,0xff1a1b1b);
        frame(g,x,y,w,h);
        SEARCH.draw(g,x+8,y+6,13,WHITE);
        text(g,labels.fit(font,name(i),fontPx(g,1.72f),(int)((w-65)*pixels(g))),x+28,y+4,1.72f,WHITE);
        g.fill(right-29,y+3,right-4,y+20,d.close(mx,my)?0xff822c22:0xff541515);
        text(g,"×",right-22,y+3,1.72f,WHITE);
        text(g,category(i),x+12,y+29,1.45f,0xff7b8486);
        var mass = String.format(Locale.ROOT,"%.3f kg",t.weightGrams()*(double)i.quantity()/1000);
        int labelWidth = Math.round(labels.width(font,mass,fontPx(g,1.7f))/pixels(g));
        MASS.draw(g,right-32-labelWidth,y+27,15,DIM);
        right(g,mass,right-12,y+27,1.7f,WHITE);
        int size = Math.min(w/2,d.panelTop()-y-37);
        StashIcons.draw(g,t,x+(w-size)/2,(y+32+d.panelTop()-size)/2,size);
        g.fill(x+2,d.panelTop(),right-2,d.statsTop()-17,0xff1a1b1b);
        var hover = d.hit(mx,my);
        for (int j=0; j<d.actions.size(); j++) {
            var action=d.actions.get(j);
            actionButton(g,i,action,d.buttonX(j),d.buttonY(j),d.buttonWidth(),hover==action);
        }
        int top=d.statsTop(), half=(w-52)/2, col=x+32+half;
        if (t.capacity()>0 || i.charge()>=0) {
            boolean fluid=t.capacity()>0;
            gauge(g,x+20,top,w-40,fluid?"资源量":"电量",fluid?i.remaining():i.charge(),fluid?t.capacity():100,
                    fluid?DROPLET:ENERGY,fluid?"":"%");
            top+=25;
        }
        if (t.maxDurability()>0) {
            gauge(g,x+20,top,w-40,"耐久度",i.durability(),t.maxDurability(),TOOL,"");
            top+=25;
        }
        row(g,x+20,top,half,GRID,"占用尺寸",t.size().width()+" × "+t.size().height());
        if (!t.layout().grids().isEmpty()) {
            long cells = t.layout().grids().values().stream().mapToLong(s -> (long)s.width()*s.height()).sum();
            row(g,col,top,half,BOX,"容器大小",Long.toString(cells));
        } else if (t.maxStack()>1) {
            row(g,col,top,half,BOX,"物品数量",i.quantity()+" / "+t.maxStack());
        } else {
            row(g,col,top,half,BOX,"物品数量",Integer.toString(i.quantity()));
        }
        String info=description(i);
        if (!info.isEmpty()) text(g,info,x+20,top+39,1.61f,0xffcbd0d0);
    }

    private String category(Entry item) {
        return switch (item.template().key()) {
            case "mceft:field_rig" -> "装备  ›  战术胸挂";
            case "mceft:canvas_pack" -> "装备  ›  背包";
            case "mceft:safe_case" -> "装备  ›  安全箱";
            case "mceft:flask" -> "补给品  ›  饮品";
            case "mceft:cell" -> "交换用物品  ›  电子产品";
            case "mceft:ceramic_bead" -> "交换用物品  ›  日常用品";
            case "mceft:depot_plan", "mceft:yard_plan" -> "情报物品  ›  地图";
            case "mceft:field_compass" -> "装备  ›  导航工具";
            default -> "物品";
        };
    }

    private String description(Entry item) {
        return switch (item.template().key()) {
            case "mceft:cell" -> "小型便携电池。外壳上标有正负极，剩余电量以百分比表示。";
            case "mceft:flask" -> "可随身携带的野外水壶。可以一次喝完，也可以选择饮用量。";
            case "mceft:canvas_pack" -> "带独立侧袋的帆布背包。大件物品可放入主袋，侧袋可收纳地图和指南针。";
            case "mceft:field_rig" -> "前胸带有多个独立口袋的战术胸挂。";
            case "mceft:safe_case" -> "带锁扣的便携安全箱，内部有九格收纳空间。";
            case "mceft:ceramic_bead" -> "小颗粒陶珠。可以叠放，也可以分成较小的几堆。";
            case "mceft:depot_plan" -> "描绘转运仓西院、大厅和东侧空地的纸质平面图。";
            case "mceft:yard_plan" -> "货场的纸质平面图。";
            case "mceft:field_compass" -> "指示方向的便携指南针。";
            default -> "";
        };
    }

    private void gauge(GuiGraphics g,int x,int y,int w,String title,int value,int max,StashSymbols icon,String suffix) {
        int fill=Math.round((w-4)*Math.clamp(value/(float)max,0f,1f));
        if (fill>0) g.fillGradient(x+2,y+2,x+2+fill,y+19,0xff565c60,0xff32373a);
        outline(g,x,y,w,21,0xff515959);
        icon.draw(g,x+5,y+4,13,WHITE);
        text(g,title,x+24,y+4,1.46f,WHITE);
        right(g,suffix.isEmpty()?value+" / "+max:value+suffix,x+w-6,y+4,1.46f,WHITE);
    }

    private void row(GuiGraphics g,int x,int y,int w,StashSymbols icon,String label,String value) {
        g.fill(x,y,x+w,y+23,0xff111212);
        icon.draw(g,x+5,y+5,13,DIM);
        text(g,label,x+27,y+5,1.46f,0xffbfc5c6);
        right(g,value,x+w-7,y+5,1.46f,WHITE);
    }
}
