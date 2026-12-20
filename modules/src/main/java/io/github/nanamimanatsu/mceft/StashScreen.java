package io.github.nanamimanatsu.mceft;

import com.mojang.blaze3d.systems.RenderSystem;
import io.github.nanamimanatsu.mceft.audio.InventoryAudio.Cue;
import io.github.nanamimanatsu.mceft.domain.Placement;
import io.github.nanamimanatsu.mceft.storage.StashService;
import io.github.nanamimanatsu.mceft.StashWindows.GridPreview;
import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import io.github.nanamimanatsu.mceft.storage.StashService.View;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.*;

import static io.github.nanamimanatsu.mceft.StashLayout.*;
import static org.lwjgl.glfw.GLFW.*;
import static io.github.nanamimanatsu.mceft.StashSymbols.*;

/** Server snapshots supply the stash and equipped containers. */
final class StashScreen extends Screen {
    private static final int WHITE = 0xffe1e7e8, DIM = 0xff92a5ad, EDGE = 0xff3c464a;
    private static final int GOLD = 0xffecce6a, BLUE = 0xff8fd3ea;
    private static final ResourceLocation FRAME = ResourceLocation.parse("mceft:textures/gui/frame.png");
    private static final String[] TABS = {"总览","装备","健康","自定义","技能","地图","任务","成就","转生"};
    private static final StashSymbols[] TAB_ICONS = {PERSON,VEST,HEALTH,SHIRT,SKILL,PIN,TASK,CUP,RETURN};
    private static final StashSymbols[] FOOT_ICONS = {PERSON,CART,MARKET,PRESET,BOOK,MAIL,SEARCH,BOX};
    private static final String[] FILTERS = {"▦","◇","◈","✚","◐","⚡","◆","▣","▥","☰","✦","◉","⌖","✧","✓"};
    private static final String[] HOTKEYS = {"G","Mb5","1","2","3","4","5","6","7","8","9","0"};
    private static final String[] FOOT = {"角色","商人","市场","预设","手册","消息","调查","扩展"};
    private final Map<String, Entry> equipped = new HashMap<>();
    private ContainerPanel panel = ContainerPanel.measure(0, 0, 0);
    private StashLayout layout;
    private int scroll, equipmentScroll;
    private UUID selected;
    private Click firstClick;
    private StashMenu menu;
    private final StashText labels = new StashText();
    private Entry hovered;
    private GridDrag held;
    private boolean dragging;
    private boolean split;
    private Entry quickClick;
    private long noSpaceUntil;
    private StashAmount draft;
    private boolean validDrop;
    private final Map<UUID,String> insertions = new HashMap<>();
    private int pressX, pressY;
    private int dragX, dragY;
    private final StashWindows windows=new StashWindows();
    private int closeX, closeY;
    private View last;
    private List<Entry> items = List.of();
    private boolean customFrame;
    private UUID mapSubscription;
    private int iconGeneration = -1;

    StashScreen() { super(Component.literal("物资整备")); }

    // Called once after setScreen succeeds. init() also runs on resize and resource reload.
    void opened() {
        mapSubscription = Mceft.MAP.subscription();
        if (mapSubscription != null) notifyBag(true);
        AudioPreviewCommands.openInventory(minecraft, Mceft.INBOX.view().session(), mapSubscription != null);
    }

    private void notifyBag(boolean open) {
        var connection = minecraft.getConnection();
        if (connection == null || !connection.getConnection().isConnected()
                || !connection.hasChannel(BagChannel.State.TYPE) || !connection.hasChannel(BagChannel.Sound.TYPE)) return;
        var state = Mceft.MAP.bagState(open);
        if (state != null) PacketDistributor.sendToServer(state);
    }

    private void openContainer(Entry entry) {
        if (windows.open(entry,layout.height())) AudioPreviewCommands.ui(Cue.CONTAINER);
    }

    @Override protected void init() {
        firstClick=null;
        draft = null;
        menu = null;
        cancelDrag();
        layout = StashLayout.fit(width, height);
        equipmentScroll = Math.min(equipmentScroll, maxEquipmentScroll());
        if (last != null) {
            scroll = Math.min(scroll, maxScroll());
            windows.sync(last.items(),layout.height());
        }
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public void onClose() {
        if (draft != null) { draft=null; return; }
        if (held != null || quickClick!=null) { cancelDrag(); return; }
        if (menu != null) { menu = null; return; }
        if (selected != null) selected = null;
        else if (windows.close()) AudioPreviewCommands.ui(Cue.CLOSE);
        else super.onClose();
        firstClick=null;
    }

    @Override public void removed() {
        labels.clear();
        StashIcons.clear();
        if (mapSubscription != null) {
            if (mapSubscription.equals(Mceft.MAP.subscription())) {
                notifyBag(false);
                AudioPreviewCommands.ui(Cue.CLOSE);
            }
            Mceft.INBOX.hideScreen();
            return;
        }
        AudioPreviewCommands.closeInventory();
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
        panel = ContainerPanel.measure(gridHeight("rig"), gridHeight("bag"), gridHeight("secure"));
        equipmentScroll = Math.min(equipmentScroll, maxEquipmentScroll());
        if (view.items().stream().noneMatch(i -> i.id().equals(selected))) selected = null;
        scroll = Math.min(scroll, maxScroll());
    }

    private String slotAt(int x, int y) {
        if (windows.at(x,y)!=null) return null;
        if (x >= 656 && x < 784 && y >= 50 && y < layout.bottom()) {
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
        if (layout.inside(x,y)) {
            var root = new GridDrag.Surface(null,"main",last.layout().grids().get("main"),X,Y-scroll,CELL);
            return root.contains(x,y) ? root : null;
        }
        if (x<791 || x>=1213 || y<50 || y>=layout.bottom()) return null;
        for (var bag : equipped.values()) {
            int top = switch (bag.slot()) {
                case "rig" -> panel.rig();
                case "bag" -> panel.bag();
                default -> panel.secure();
            };
            var grid = new GridPreview(bag);
            var s=grid.surface(x,y,791,top+20-equipmentScroll,grid.scale());
            if (s!=null) return s;
        }
        return null;
    }

    private void cancelDrag() {
        insertions.clear();
        held = null;
        quickClick = null;
        dragging = false;
        split = false;
    }

    private void prepareDrag() {
        if (!dragging) AudioPreviewCommands.ui(Cue.DRAG);
        dragging = true;
        firstClick = null;
        insertions.clear();
        for (var entry : last.items()) {
            if (entry.template().layout().grids().isEmpty()) continue;
            String command = held.insertInto(entry,last.items());
            if (command!=null) insertions.put(entry.id(),command);
        }
    }

    private String insertionAt(int x,int y) {
        var entry = at(x,y);
        return entry==null ? null : insertions.get(entry.id());
    }

    private String dropCommand(int x,int y) {
        var target=at(x,y);
        if (!split) {
            if (held.canMerge(target)) return "merge "+held.item().id()+" "+target.id();
            if (target!=null && insertions.containsKey(target.id())) return insertions.get(target.id());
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
        if (windows.moving()) {
            if (button==0) windows.drag(layout.x(mx),layout.y(my),layout.height());
            return true;
        }
        if (button==0 && quickClick!=null && held==null) {
            if (Math.abs(layout.x(mx)-pressX)>=5 || Math.abs(layout.y(my)-pressY)>=5) cancelDrag();
            return true;
        }
        if (button!=0 || held==null) return false;
        dragX=layout.x(mx);
        dragY=layout.y(my);
        if (Math.abs(dragX-pressX)>=5 || Math.abs(dragY-pressY)>=5) {
            if (!dragging) prepareDrag();
        }
        return true;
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
        if (held!=null && (key==GLFW_KEY_LEFT_CONTROL || key==GLFW_KEY_RIGHT_CONTROL)) {
            split=held.item().template().maxStack()>1;
            return true;
        }
        if (held != null && key == GLFW_KEY_R) {
            if (held.item().template().rotatable()) {
                held = held.rotate();
                prepareDrag();
            }
            return true;
        }
        return super.keyPressed(key,scan,mods);
    }

    @Override public boolean keyReleased(int key,int scan,int mods) {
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
        if (windows.moving()) {
            if (button==0) windows.release();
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
        if (Mceft.INBOX.waiting() || last != Mceft.INBOX.view()) return true;
        if (menu != null) {
            var current = menu;
            var action = current.hit(x,y);
            if (button==0 && action!=null) {
                if (!current.enabled(action,equipped.keySet())) return true;
                menu = null;
                switch (action) {
                    case INSPECT -> selected=current.item().id();
                    case OPEN -> openContainer(current.item());
                    case USE -> draft=StashAmount.use(current.item(),x,y,layout.height());
                    case EQUIP, UNEQUIP -> toggle(current.item());
                }
                return true;
            }
            menu = null;
            if (button==0) return true;
        }
        if (selected != null) {
            int actionY = layout.height()/2+86;
            if (button==0 && x>=1050 && x<1218 && y>=actionY && y<actionY+34) {
                last.items().stream().filter(i -> i.id().equals(selected) && !i.template().layout().grids().isEmpty())
                        .findFirst().ifPresent(i -> {
                            selected=null;
                            openContainer(i);
                        });
                return true;
            }
            if (button == 0 && x >= 876 && x < 1044 && y >= actionY && y < actionY+34) {
                last.items().stream().filter(i -> i.id().equals(selected)).findFirst().ifPresent(i -> {
                    if (i.template().capacity()>0) draft=StashAmount.use(i,x,y,layout.height());
                    else toggle(i);
                });
                return true;
            }
            if (button == 0 && x >= closeX && x < closeX+32 && y >= closeY && y < closeY+26) onClose();
            return true;
        }
        int count = windows.layers().size();
        if (windows.press(x,y,button)) {
            if (windows.layers().size() < count) AudioPreviewCommands.ui(Cue.CLOSE);
            firstClick=null;
            return true;
        }
        if (windows.at(x,y)==null && button == 0 && x >= 1740 && x < 1908 && y >= 0 && y < 44) {
            onClose();
            return true;
        }
        var hit = at(x, y);
        if (button==1) {
            firstClick = null;
            if (hit!=null) menu = StashMenu.at(hit,x,y,layout.height());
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
        if (hit != null && hit.grid()!=null) {
            var s = surface(x,y);
            split=ctrl && hit.template().maxStack()>1;
            held = new GridDrag(hit,s.col(x)-hit.grid().x(),s.row(y)-hit.grid().y(),hit.grid().rotation());
            dragX=pressX=x;
            dragY=pressY=y;
            return true;
        }
        return selectOrOpen(hit);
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
            case OPEN -> openContainer(hit);
            case INSPECT -> selected = hit.id();
        }
        return true;
    }

    private void toggle(Entry i) {
        if (Mceft.INBOX.waiting() || !StashMenu.canToggle(i,equipped.keySet())) return;
        PacketDistributor.sendToServer(Mceft.INBOX.begin((i.slot() == null ? "equip " : "unequip ") + i.id()));
        selected = null;
    }

    private int maxScroll() { return Math.max(0, last.layout().grids().get("main").height()*CELL - layout.gridHeight()); }
    private int maxEquipmentScroll() { return Math.max(0, panel.bottom() - layout.bottom()); }

    @Override public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (draft!=null || menu!=null || windows.moving() || windows.at(layout.x(mx),layout.y(my))!=null) return true;
        if (last == null || selected != null) return false;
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

    private String name(Entry i) {
        return switch (i.template().key()) {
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
        var view = Mceft.INBOX.view();
        if (view == null) { super.onClose(); return; }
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
        g.fillGradient(0,0,width,height,0xff203444,0xff03070c);
        var p = g.pose();
        p.pushPose();
        p.translate(layout.left(), layout.top(), 0);
        p.scale(layout.scale(), layout.scale(), 1);
        int bottom = layout.bottom();
        g.fillGradient(0,0,WIDTH,layout.height(),0xff1d3242,0xff06090b);
        g.fillGradient(0,48,WIDTH,bottom,0xff0b1821,0xff040608);
        g.fillGradient(12,49,616,bottom,0x551d2232,0xaa000104);
        g.fillGradient(621,49,1216,bottom,0x6026444a,0x70030607);
        g.fill(617,49,621,bottom,0xff111e26);
        frame(g,11,48,1897,bottom-48);
        if (dragging) validDrop = dropCommand(dragX,dragY)!=null;
        hovered = draft == null && menu == null && selected == null && !dragging && !windows.moving() ? at(x,y) : null;
        equipment(g);
        containers(g);
        stash(g);
        chrome(g, x >= 1740 && y < 44 && windows.at(x,y)==null);
        var target=dragging ? windows.at(dragX,dragY) : null;
        if (dragging && target==null) previewCells(g,dragX,dragY,false);
        for (var window : windows.layers()) {
            containerWindow(g,window);
            if (window==target) previewCells(g,dragX,dragY,true);
        }
        if (dragging) preview(g,dragX,dragY);
        if (!dragging && net.minecraft.Util.getMillis()<noSpaceUntil) {
            text(g,"没有可用空间，请检查装备容器或仓库",650,55,1.7f,0xffffbd85);
        } else if (!dragging && (Mceft.INBOX.status().equals("rejected") || Mceft.INBOX.status().equals("stale"))) {
            text(g,"操作未完成，请检查槽位或仓库空间",650,55,1.7f,0xffffbd85);
        }
        if (selected != null) {
            view.items().stream().filter(i -> i.id().equals(selected)).findFirst().ifPresent(i -> detail(g,i));
        }
        if (draft!=null) {
            drawAmount(g,x,y);
        } else if (menu != null) {
            drawMenu(g,x,y);
        } else if (hovered != null) {
            String label = name(hovered);
            int px = fontPx(g,1.75f);
            label = labels.fit(font,label,px,(int)(428*pixels(g)));
            int w = Math.round(labels.width(font,label,px)/pixels(g))+22;
            int tx = Math.min(WIDTH-w-8,x+16), ty = y+16;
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

    private void drawMenu(GuiGraphics g,int mx,int my) {
        int x=menu.x(), y=menu.y(), w=StashMenu.WIDTH, h=StashMenu.ROW;
        g.fill(x-2,y-2,x+w+2,y+menu.rows().size()*h+1,0xf0000000);
        for (var action : menu.rows()) {
            boolean enabled = menu.enabled(action,equipped.keySet());
            boolean hot = enabled && menu.hit(mx,my)==action;
            int ink = hot ? 0xff14191b : enabled ? WHITE : 0xff686d70;
            g.fill(x,y,x+w,y+h-2,hot ? 0xffc4ced0 : enabled ? 0xff242728 : 0xff111314);
            text(g,action.icon,x+16,y+3,1.7f,ink);
            text(g,action.label,x+43,y+3,1.625f,ink);
            y += h;
        }
    }

    private void chrome(GuiGraphics g, boolean back) {
        int h = layout.height();
        for (int j = TABS.length-1; j >= 0; j--) {
            int x = 12+j*122;
            boolean active = j==1;
            for (int k = 0; k < 30; k++) {
                int color = active ? 0xfff4f7fa-k*0x020202 : 0xff2a3a47-(k/2)*0x010101;
                g.fill(x,12+k,x+116+k,13+k,color);
            }
            int ink = active ? 0xff14202e : WHITE;
            TAB_ICONS[j].draw(g,x+20,18,ink);
            text(g,TABS[j],x+46,18,2.125f,ink);
        }
        text(g,"返回",1768,11,2.8f,back ? GOLD : WHITE);
        int row = h - 121;
        header(g,558,row-25,128,"快捷栏",false);
        for (int j=0; j<HOTKEYS.length; j++) {
            int x = 558+j*70;
            g.fillGradient(x,row,x+65,row+65,0xff0b0e10,0xff212327);
            outline(g,x,row,65,65,0xff53595b);
            g.fill(x+2,row+2,x+(j==1?36:22),row+22,0xffc3cbca);
            text(g,HOTKEYS[j],x+5,row+6,1.5f,0xff1c2326);
        }
        text(g,"NIGHTMARE    /    MCEFT   ·   装备预览",12,h-54,1.65f,DIM);
        g.fill(0,h-33,WIDTH,h,0xff030405);
        text(g,"☰   主菜单",18,h-25,1.85f,DIM);
        text(g,"◆   整备区",136,h-25,1.85f,DIM);
        for (int j=0;j<FOOT.length;j++) {
            int x = 1092+j*96;
            g.fill(x,h-30,x+90,h-2,j==0?0xffbab7a0:0xff16191c);
            int ink=j==0?0xff101518:DIM;
            FOOT_ICONS[j].draw(g,x+8,h-25,ink);
            text(g,FOOT[j],x+32,h-24,1.7f,ink);
        }
        text(g,"⚙",1880,h-27,2.3f,DIM);
    }

    private void header(GuiGraphics g, int x, int y, int w, String label, boolean arrow) {
        g.fillGradient(x,y,x+w,y+18,0xff384145,0xff111518);
        text(g,label,x+4,y+1,1.875f,WHITE);
        if (arrow) right(g,">",x+w-5,y+2,1.6f,DIM);
    }

    private void slot(GuiGraphics g, int x, int y, int w, int h, String label, String ghost) {
        header(g,x,y,w,label,true);
        y += 20;
        g.fill(x,y,x+w,y+h,0x97030508);
        for (int u=0;u<w;u+=10) {
            int v=Math.min(w-u,h);
            stripe(g,x+u,y,v);
        }
        for (int v=10;v<h;v+=10) stripe(g,x,y+v,Math.min(h-v,w));
        outline(g,x,y,w,h,0xff33393c);
        if (ghost == null) return;
        if (ghost.equals("headset") || ghost.equals("glasses")) {
            int sx=x+w/2, sy=y+h/2;
            int c=0xff374248;
            if (ghost.equals("headset")) {
                g.fill(sx-27,sy-37,sx+27,sy-31,c);
                for (int side : new int[]{-1,1}) {
                    g.fill(sx+side*27,sy-32,sx+side*33,sy+20,c);
                    g.fill(sx+side*19,sy,sx+side*37,sy+30,c);
                }
                g.fill(sx-24,sy+32,sx,sy+35,c);
            } else {
                g.fill(sx-43,sy-9,sx+43,sy-5,c);
                outline(g,sx-40,sy-7,34,24,c);
                outline(g,sx+6,sy-7,34,24,c);
            }
            return;
        }
        RenderSystem.enableBlend();
        RenderSystem.setShaderColor(.68f,.75f,.77f,.34f);
        int size = Math.min(w,h)-12;
        g.blit(ResourceLocation.withDefaultNamespace("textures/item/"+ghost+".png"),
                x+(w-size)/2,y+6,size,size,0f,0f,16,16,16,16);
        RenderSystem.setShaderColor(1,1,1,1);
        RenderSystem.disableBlend();
    }

    private void stripe(GuiGraphics g, int x, int y, int length) {
        g.pose().pushPose();
        g.pose().translate(x,y,0);
        g.pose().mulPose(com.mojang.math.Axis.ZP.rotationDegrees(45));
        g.fill(2,-2,(int)(length*1.414)-2,2,0x0d9cb2c4);
        g.pose().popPose();
    }

    private void equipment(GuiGraphics g) {
        g.fill(22,69,103,109,0xff27303a);
        text(g,"◆",55,79,2.3f,WHITE);
        outline(g,122,69,381,40,0xff55636b);
        text(g,"PRESET   01",238,80,2.15f,WHITE);
        g.fill(524,69,605,109,0xff233037);
        text(g,"▣",556,79,2.3f,DIM);
        // Neutral silhouette, independent of the primary server's skin and equipment.
        int body = 0xff25292e;
        g.fill(253,182,362,295,body);
        g.fill(222,300,393,582,body);
        g.fill(157,306,217,583,body);
        g.fill(398,306,458,583,body);
        g.fill(222,588,304,834,body);
        g.fill(311,588,393,834,body);
        slot(g,65,147,128,128,"耳机","headset");
        slot(g,249,147,128,128,"头部装备","iron_helmet");
        slot(g,433,147,128,128,"面部装备","leather_helmet");
        slot(g,65,313,128,46,"臂带","string");
        slot(g,65,393,128,48,"身份牌","name_tag");
        slot(g,249,313,128,128,"身体护甲","iron_chestplate");
        slot(g,433,313,128,128,"眼部装备","glasses");
        slot(g,65,481,312,127,"主武器 (吊索)",null);
        slot(g,433,481,128,127,"枪套",null);
        slot(g,65,652,312,127,"主武器 (背部)",null);
        slot(g,433,652,128,127,"刀鞘",null);
        int y = layout.bottom()-53;
        text(g,"负重",34,y,1.9f,0xffa5cfb1);
        text(g,"--",78,y-7,3.5f,0xffa5cfb1);
        text(g,"kg",110,y,1.9f,0xffa5cfb1);
        text(g,"✚",193,y-2,2.4f,0xffbcdd54);
        text(g,"--",226,y-7,3.5f,0xffbcdd54);
        text(g,"水分",321,y,2,BLUE);
        text(g,"--",365,y-7,3.5f,BLUE);
        text(g,"能量",467,y,2,0xffded5ac);
        text(g,"--",511,y-7,3.5f,0xffded5ac);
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

    private void lines(GuiGraphics g,int x,int y,int w,int h,int color,int cols,int rows) {
        var pose = g.pose();
        var m = pose.last().pose();
        float scale = (float)minecraft.getWindow().getGuiScale();
        int left = Math.round((m.m30()+x*m.m00())*scale);
        int top = Math.round((m.m31()+y*m.m11())*scale);
        int right = Math.round((m.m30()+(x+w)*m.m00())*scale);
        int bottom = Math.round((m.m31()+(y+h)*m.m11())*scale);
        pose.pushPose();
        pose.last().pose().identity().translation(0,0,m.m32()).scale(1/scale,1/scale,1);
        for (int a=1;a<cols;a++) {
            int u = Math.round((m.m30()+(x+a*CELL)*m.m00())*scale);
            g.fill(u,top,u+1,bottom,0xff303638);
        }
        for (int b=1;b<rows;b++) {
            int v = Math.round((m.m31()+(y+b*CELL)*m.m11())*scale);
            g.fill(left,v,right,v+1,0xff303638);
        }
        g.renderOutline(left,top,right-left,bottom-top,color);
        pose.popPose();
    }

    private void cells(GuiGraphics g,int x,int y,int cols,int rows) {
        for (int a=0;a<cols;a++) for (int b=0;b<rows;b++) {
            int u=x+a*CELL, v=y+b*CELL;
            g.fillGradient(u,v,u+CELL,v+CELL,0xff191d20,0xff111416);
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
        equipmentRow(g,"rig",panel.rig(),"战术胸挂","leather_chestplate");
        int pockets = panel.pockets(), y = pockets + 20;
        header(g,656,pockets,128,"口袋",false);
        for (int j=0;j<4;j++) cells(g,656+j*70,y,1,j==1||j==2?2:1);
        header(g,946,pockets,128,"特殊装备栏",false);
        for (int j=0;j<3;j++) {
            int x = 946+j*73;
            g.fill(x,y,x+65,y+65,0xff101417);
            text(g,"SPEC",x+11,y+27,1.8f,0xff50595c);
        }
        equipmentRow(g,"bag",panel.bag(),"背包","bundle");
        equipmentRow(g,"secure",panel.secure(),"安全箱","chest_minecart");
        g.pose().popPose();
        g.disableScissor();
        if (maxEquipmentScroll() > 0) bar(g,1217,51,layout.bottom()-53,equipmentScroll,maxEquipmentScroll());
    }

    private void stash(GuiGraphics g) {
        text(g,"▦",1231,57,2,GOLD);
        g.fill(1265,57,1384,76,0xff263239);
        text(g,"搜索",1272,60,1.5f,DIM);
        g.fill(1390,57,1509,76,0xff263239);
        text(g,"▦  整理栏位",1397,60,1.5f,DIM);
        int rows = last.layout().grids().get("main").height();
        int used = items.stream().mapToInt(i -> i.template().size().width()*i.template().size().height()).sum();
        right(g,"仓库    "+used+" / "+(rows*COLUMNS)+" 格",1893,56,1.85f,WHITE);
        for (int j=0;j<FILTERS.length;j++) {
            int y=79+j*34;
            g.fill(1229,y,1261,y+31,j==0?0xff6e858a:0xff232d33);
            text(g,FILTERS[j],1236,y+7,1.95f,WHITE);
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
            text(g,"仓库末端   /   "+rows+" 行",X+12,end+14,1.5f,DIM);
        }
        g.disableScissor();
        bar(g,1899,Y,layout.gridHeight(),scroll,maxScroll());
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
            case "mceft:field_rig", "mceft:safe_case", "mceft:canvas_pack" -> 0xff352940;
            case "mceft:flask" -> 0xff27434d;
            case "mceft:cell" -> 0xff4e482d;
            default -> 0xff353a3e;
        };
        g.fillGradient(x,y,x+w,y+h,color,0xff191e22);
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
        String label = name(item);
        if (labels.width(font,label,px) > width) {
            label = switch (item.template().key()) {
                case "mceft:cell" -> "电池";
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
            labels.draw(g,font,labels.fit(font,label,px,width),right,top,px,WHITE,true,true);
        }
        String amount = amount(item);
        if (!amount.isEmpty()) {
            int digits = px;
            while (digits>7 && labels.width(font,amount,digits)>width) digits--;
            labels.draw(g,font,amount,right,bottom-digits,digits,item.template().capacity()>0?0xffff8757:GOLD,true,true);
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
        boolean insert=!split && insertionAt(x,y)!=null;
        float pitch = CELL;
        int left = x-Math.round((held.dx()+0.5f)*pitch);
        int top = y-Math.round((held.dy()+0.5f)*pitch);
        int w = Math.round(size.width()*pitch), h = Math.round(size.height()*pitch);
        boolean equip = held.canEquip(slotAt(x,y),equipped.keySet());
        int color = validDrop ? 0xff73eb99 : 0xffff6256;
        icon(g,held.item(),left,top,w,h,held.rotation()==Placement.Rotation.QUARTER_TURN);
        if (split && validDrop) {
            text(g,"÷",left+w-8,top-6,2.2f,color);
        }
        String hint = split ? (validDrop ? "松开拆分" : "请选择空格") : held.canMerge(at(x,y)) ? "松开合并" : equip ? "松开装备" : insert ? "放入容器" : validDrop ? "松开放置" : "不可放置";
        if (!equip && held.item().template().rotatable()) hint += "   R 旋转";
        g.fill(650,53,995,78,0xff10191f);
        text(g,hint+"   Esc 取消",657,57,1.7f,color);
    }

    private int gridHeight(String key) {
        if (!equipped.containsKey(key)) return 0;
        var grid = new GridPreview(equipped.get(key));
        return Math.round(grid.height()*grid.scale());
    }

    private void equipmentRow(GuiGraphics g, String key, int y, String label, String ghost) {
        var item = equipped.get(key);
        if (item == null) {
            slot(g,656,y,128,128,label,ghost);
            if (dragging && held.canEquip(key,equipped.keySet())) {
                outline(g,656,y+20,128,128,0xff00ff16);
            }
            return;
        }
        header(g,656,y,128,label,true);
        drawItem(g,item,656,y+20,128,128);
        outline(g,656,y+20,128,128,highlighted(item) ? GOLD : 0xff59636a);
        var grid = new GridPreview(item);
        g.pose().pushPose();
        g.pose().translate(791,y+20,0);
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
        text(g,"⌕",x+6,y+4,1.8f,active ? GOLD : DIM);
        text(g,labels.fit(font,name(grid.item()),fontPx(g,1.75f),(int)((w-58)*pixels(g))),x+23,y+4,1.75f,WHITE);
        g.fill(x+w-30,y+3,x+w-3,y+21,0xff641c18);
        text(g,"×",x+w-21,y+4,1.8f,WHITE);
        g.pose().pushPose();
        g.pose().translate(window.left(),window.top(),0);
        g.pose().scale(window.scale(),window.scale(),1);
        drawContents(g,grid);
        g.pose().popPose();
    }

    private void detail(GuiGraphics g, Entry i) {
        closeX = 1326;
        closeY = layout.height()/2-258;
        int y = layout.height()/2-258;
        g.fill(560,y,1360,y+516,0xff050607);
        g.fill(562,y+2,1358,y+24,0xff24292c);
        frame(g,560,y,800,516);
        text(g,labels.fit(font,name(i),fontPx(g,1.8f),(int)(750*pixels(g))),572,y+5,1.8f,WHITE);
        g.fill(1328,y+3,1356,y+22,0xff641c18);
        text(g,"×",1336,y+5,1.8f,WHITE);
        var t = i.template();
        right(g,String.format(Locale.ROOT,"%.3f kg",t.weightGrams()*(double)i.quantity()/1000),1342,y+35,1.8f,WHITE);
        StashIcons.draw(g,t,818,y+38,284);
        g.fill(562,y+340,1358,y+383,0xff1c2022);
        if (t.capacity()>0) {
            g.fill(876,y+344,1044,y+378,i.remaining()>0 ? 0xff285463 : 0xff222628);
            text(g,"使用",944,y+352,2f,i.remaining()>0 ? WHITE : DIM);
        } else if (i.container()==null && StashService.equipmentSlot(t) != null) {
            boolean enabled = StashMenu.canToggle(i,equipped.keySet());
            g.fill(876,y+344,1044,y+378,enabled ? 0xff285463 : 0xff222628);
            text(g,i.slot()==null ? "装备" : "卸下回仓",924,y+352,2f,enabled ? WHITE : DIM);
        }
        if (!t.layout().grids().isEmpty()) {
            g.fill(1050,y+344,1218,y+378,0xff2c383c);
            text(g,"打开",1118,y+352,2f,WHITE);
        }
        text(g,"物品检视",582,y+354,1.8f,WHITE);
        right(g,"ESC   返回",1338,y+354,1.7f,DIM);
        row(g,580,y+400,"占用尺寸",t.size().width()+" × "+t.size().height());
        row(g,967,y+400,"物品数量",Integer.toString(i.quantity()));
        if (t.capacity()>0) row(g,580,y+434,"资源量",i.remaining()+" / "+t.capacity());
        else if (i.charge()>=0) row(g,580,y+434,"电量",i.charge()+"%");
        else if (!t.layout().isEmpty()) {
            long cells = t.layout().grids().values().stream().mapToLong(s -> (long)s.width()*s.height()).sum();
            row(g,580,y+434,"内部容量",cells+" 格");
        } else row(g,580,y+434,"堆叠上限",Integer.toString(t.maxStack()));
        if (t.maxDurability()>0) row(g,967,y+434,"耐久度",i.durability()+" / "+t.maxDurability());
    }

    private void row(GuiGraphics g,int x,int y,String label,String value) {
        g.fill(x,y,x+373,y+26,0xff131619);
        text(g,label,x+8,y+6,1.6f,DIM);
        right(g,value,x+364,y+6,1.6f,WHITE);
    }
}
