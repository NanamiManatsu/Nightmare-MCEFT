package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.FieldLabels;
import io.github.nanamimanatsu.mceft.storage.Admission.Reason;
import io.github.nanamimanatsu.mceft.storage.Scav.Action;
import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.*;
import java.util.function.Consumer;

import static io.github.nanamimanatsu.fieldprobe.TransferWire.*;
import static io.github.nanamimanatsu.mceft.storage.Scav.Action.*;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE;

/** A single handoff stays open across temporary sorting and server-priced confirmations. */
final class TransferScreen extends Screen {
    enum Control { MOVE, ROOM, DELETE, SELL, DISCARD, CONFIRM, CANCEL, COLLECT, FINISH, ALL }
    record Box(int x, int y, int w, int h) {
        boolean has(int a, int b) { return a >= x && a < x+w && b >= y && b < y+h; }
    }

    private final FieldLabels labels = new FieldLabels();
    private final boolean fromMail;
    private final Consumer<Request> send;
    private final Map<Control, Box> controls = new EnumMap<>(Control.class);
    private final Map<UUID, Box> areas = new LinkedHashMap<>();
    private final Set<UUID> selected = new LinkedHashSet<>();
    private static final int TEXT = 0xffdce2e1, FAINT = 0xff99aaac, GOLD = 0xffe0c892;
    private static final int LIGHT = 0xff99d5d6, BORDER = 0xff526065, BLACK = 0xff070a0c;
    private Page page;
    private Request pending, preview;
    private boolean inStash;
    private float scale;
    private int dx, dy, mx, my;

    TransferScreen(Page first, Consumer<Request> send) {
        this(first, send, false);
    }

    TransferScreen(Page first, Consumer<Request> send, boolean fromMail) {
        super(Component.literal(fromMail ? "回保物品整理" : "SCAV 物品转移"));
        this.fromMail = fromMail;
        this.send = send;
        this.page = first;
    }

    Page page() { return page; }
    boolean waiting() { return pending != null; }
    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean shouldCloseOnEsc() { return false; }
    @Override public void removed() { labels.clear(); }

    void accept(Page next) {
        if (pending == null || !next.follows(page)) return;
        preview = next.quote() == null ? null : pending;
        if (preview == null) clearSelection();
        page = next;
        pending = null;
        controls.clear();
        areas.clear();
    }

    private void clearSelection() {
        selected.clear();
        inStash = false;
    }

    void issue(Request request) {
        if (waiting() || page.closing()) return;
        pending = request;
        send.accept(request);
    }

    private void simple(Op op) {
        issue(new Request(page.ticket(), page.serial()+1, page.revision(), op, null, null, List.of(),
                op == Op.CANCEL ? page.quote().token() : null));
    }

    private void change(Action action) {
        if (action.sorting() != page.sorting() || !action.whole() && selected.isEmpty()) return;
        issue(new Request(page.ticket(), page.serial()+1, page.revision(), Op.CHANGE, UUID.randomUUID(), action,
                action.whole() ? List.of() : List.copyOf(selected), null));
    }

    private void press(Control control) {
        switch (control) {
            case MOVE -> change(page.sorting() ? STORE_TRAY : TRANSFER);
            case ROOM -> change(MAKE_ROOM);
            case DELETE -> change(DESTROY_TRAY);
            case SELL -> change(SELL_REST);
            case DISCARD -> change(DESTROY_REST);
            case CANCEL -> simple(Op.CANCEL);
            case CONFIRM -> issue(preview.repeat(page.serial()+1, page.quote().token()));
            case COLLECT -> simple(Op.COLLECT);
            case FINISH -> simple(Op.FINISH);
            case ALL -> {
                clearSelection();
                for (var e : source()) if (e.container() == null) selected.add(e.id());
            }
        }
    }

    @Override public boolean keyPressed(int key, int scan, int mods) {
        if (key == GLFW_KEY_ESCAPE) onClose();
        return true;
    }

    @Override public void onClose() {
        if (waiting()) return;
        if (preview != null) simple(Op.CANCEL);
        else if (page.done()) simple(Op.FINISH);
        else clearSelection();
    }

    private List<Entry> source() { return page.sorting() ? page.tray() : page.remaining(); }

    private void select(UUID id) {
        boolean stash = page.stash().stream().anyMatch(e -> e.id().equals(id));
        if (stash != inStash) clearSelection();
        inStash = stash;
        if (selected.remove(id)) return;
        // Keep the selection a forest. A parent action always carries its descendants.
        var parents = new HashMap<UUID, UUID>();
        for (var e : stash ? page.stash() : source()) parents.put(e.id(), e.container());
        for (var p = parents.get(id); p != null; p = parents.get(p)) selected.remove(p);
        selected.removeIf(s -> {
            for (var p = parents.get(s); p != null; p = parents.get(p)) if (p.equals(id)) return true;
            return false;
        });
        selected.add(id);
    }

    @Override public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (waiting() || page.closing() || button != 0 || scale == 0) return true;
        int x = (int) ((mouseX-dx)/scale), y = (int) ((mouseY-dy)/scale);
        for (var c : controls.entrySet()) {
            if (c.getValue().has(x, y)) {
                press(c.getKey());
                return true;
            }
        }
        if (preview != null) return true;
        for (var item : areas.entrySet()) {
            if (!item.getValue().has(x, y)) continue;
            if (hasControlDown()) clearSelection();
            select(item.getKey());
            if (hasControlDown()) press(inStash ? Control.ROOM : Control.MOVE);
            return true;
        }
        clearSelection();
        return true;
    }

    // Exercise the actual scaled hit regions, after at least one rendered frame.
    boolean click(Object target) {
        var box = target instanceof Control c ? controls.get(c) : areas.get(target);
        return box != null && mouseClicked(dx + (box.x+box.w*.5)*scale, dy + (box.y+box.h*.5)*scale, 0);
    }

    private void text(GuiGraphics g, String title, int x, int y, int size, int color) {
        labels.draw(g, title, x, y, size, color, false);
    }

    private void right(GuiGraphics g, String title, int x, int y, int size, int color) {
        labels.draw(g, title, x, y, size, color, true);
    }

    private void button(GuiGraphics g, Control key, int x, int y, int w, String title, boolean on, boolean danger) {
        var rect = new Box(x,y,w,48);
        boolean enabled = on && !waiting();
        boolean hover = enabled && rect.has(mx,my);
        if (enabled) controls.put(key, rect);
        int bg = !enabled ? 0xff171c1e : danger ? (hover ? 0xff923e34 : 0xff512421)
                : (hover ? 0xffe2d8b6 : 0xff35474c);
        g.fill(x,y,x+w,y+48,bg);
        g.fill(x,y,x+3,y+48,!enabled ? 0xff394247 : danger ? 0xffd38268 : LIGHT);
        text(g, title, x+19,y+11,22,!enabled ? 0xff647176 : hover && !danger ? BLACK : TEXT);
    }

    private static String name(Entry entry) {
        return name(entry.template().key());
    }

    static String name(String key) {
        return switch (key) {
            case "mceft:canvas_pack" -> "帆布背包";
            case "mceft:cell" -> "便携电池";
            case "mceft:ceramic_bead" -> "陶珠";
            case "mceft:field_rig" -> "战术胸挂";
            case "mceft:flask" -> "水壶";
            default -> key;
        };
    }

    private void item(GuiGraphics g, Entry entry, Box box, boolean active) {
        int x=box.x, y=box.y, w=box.w, h=box.h;
        active &= preview==null && !waiting();
        if (active) areas.put(entry.id(), box);
        boolean hover = active && box.has(mx,my), picked = selected.contains(entry.id());
        int bg = picked ? 0xff354538 : entry.template().layout().isEmpty() ? 0xff242d30 : 0xff252435;
        g.fillGradient(x,y,x+w,y+h,bg,0xff121718);
        int side = Math.min(w-10,h-14);
        labels.icon(g,entry.template(),x+(w-side)/2,y+(h-side)/2,side);
        right(g,name(entry),x+w-9,y+6,18,TEXT);
        String count = entry.quantity() > 1 ? "×" + entry.quantity() : entry.charge() >= 0 ? entry.charge()+"%"
                : entry.template().capacity() > 0 ? entry.remaining()+"/"+entry.template().capacity() : "";
        if (!count.isEmpty()) right(g,count,x+w-9,y+h-28,20,GOLD);
        if (w>=205) {
            var children=page.stash().stream().filter(e -> entry.id().equals(e.container())).toList();
            if (!children.isEmpty()) {
                g.fill(x+2,y+h-41,x+w-2,y+h-2,0xd006090c);
                var first=children.getFirst();
                String status=children.size()>1 ? "内含 "+children.size()+" 件物品" : "内含 "+name(first)
                        +(first.charge()>=0 ? "   "+first.charge()+"%" : "");
                text(g,status,x+12,y+h-33,18,LIGHT);
            }
        }
        g.renderOutline(x,y,w,h,hover ? GOLD : picked ? 0xffa2cc8e : BORDER);
        if (picked) {
            g.renderOutline(x+1,y+1,w-2,h-2,0xffa2cc8e);
            g.fill(x+4,y+4,x+14,y+14,0xffa2cc8e);
        }
    }
    private int scroll;

    private void stash(GuiGraphics g) {
        int cols=page.grid().width(), rows=page.grid().height();
        int cell=Math.min(370/cols,528/rows);
        int left=1318-cols*cell/2, top=224+(528-rows*cell)/2;
        int used=0;
        text(g,"仓库",1106,151,26,TEXT);
        g.fill(1106,194,1530,196,BORDER);
        for (int i=0;i<cols;i++) for (int j=0;j<rows;j++) {
            int x=left+i*cell, y=top+j*cell;
            g.fillGradient(x,y,x+cell,y+cell,0xff191d1e,0xff101516);
            g.renderOutline(x,y,cell,cell,0xff303a3d);
        }
        for (var e:page.stash()) {
            if (e.container()!=null) continue;
            var pos=e.grid();
            var size=e.template().footprint(pos.rotation());
            used += size.width()*size.height();
            item(g,e,new Box(left+pos.x()*cell,top+pos.y()*cell,cell*size.width(),cell*size.height()),page.sorting());
        }
        right(g,used+" / "+cols*rows+" 格",1528,153,22,used==cols*rows ? GOLD : FAINT);
        if (page.sorting()) button(g,Control.ROOM,1106,776,424,"移到临时仓库腾出空间",inStash && !selected.isEmpty(),false);
        else right(g,used==cols*rows ? "仓库已满" : "转入物品将自动放置",1528,785,20,FAINT);
    }

    private static void flatten(List<Entry> from, UUID parent, List<Entry> out) {
        from.stream().filter(e -> Objects.equals(e.container(),parent))
                .sorted(Comparator.<Entry, Boolean>comparing(e -> e.template().layout().isEmpty())
                        .thenComparing(e -> e.template().key()).thenComparing(Entry::id))
                .forEach(e -> {
                    out.add(e);
                    flatten(from,e.id(),out);
                });
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (!waiting() && preview == null && (x-dx)/scale<1060 && source().size()>8) {
            int rows=(source().size()+3)/4;
            scroll=Math.clamp(scroll-(int)Math.signum(vertical),0,rows-2);
        }
        return true;
    }

    private void contents(GuiGraphics g) {
        boolean sorting=page.sorting();
        if (sorting) {
            text(g,fromMail ? "回保物品" : "SCAV 装备",76,126,23,FAINT);
            right(g,fromMail ? "已领取" : "剩余 "+page.remaining().size()+" 件",1027,126,21,FAINT);
            g.fill(42,119,1060,852,0x70000000);
            g.fill(60,171,1053,846,0xb4000000);
            g.fill(53,165,1048,841,BLACK);
            g.renderOutline(53,165,995,676,0xff6a6e65);
            g.fillGradient(55,167,1046,212,0xff293134,0xff191f20);
            text(g,"临时仓库",76,171,26,GOLD);
            right(g,source().size()+" 件",1027,174,21,TEXT);
        } else {
            text(g,"SCAV 装备",76,145,30,TEXT);
            right(g,source().size()+" 件",1027,151,22,FAINT);
            g.fill(76,194,1028,196,BORDER);
        }
        text(g,sorting ? "清空临时仓库后才能继续。可在右侧选择物品腾出空间。" : "选择要带回的物品。选中容器时，内部物品一并转移。",76,sorting ? 224 : 215,22,FAINT);
        var items=new ArrayList<Entry>();
        flatten(source(),null,items);
        // Keep equipment and its contents on the same row whenever both subtrees fit.
        int second=1;
        while (second<items.size() && items.get(second).container()!=null) second++;
        boolean grouped=!sorting && second<=4 && items.size()-second<=4
                && items.stream().filter(e -> e.container()==null).count()==2;
        scroll=Math.clamp(scroll,0,Math.max(0,(items.size()+3)/4-2));
        for (int i=0; i<8 && i+scroll*4<items.size(); i++) {
            var e=items.get(i+scroll*4);
            int pos=grouped && i>=second ? i+4-second : i;
            int x=76+(pos%4)*242,y=268+pos/4*213;
            if (e.container()!=null) {
                var owner=items.stream().filter(candidate -> candidate.id().equals(e.container())).findFirst().orElseThrow();
                text(g, "└  "+name(owner),x+4,y+2,17,FAINT);
                item(g,e,new Box(x,y+29,226,168),true);
            } else item(g,e,new Box(x,y,226,197),true);
        }
        if (items.size()>8) right(g,"滚轮翻页  "+(scroll+1)+" / "+((items.size()+3)/4-1),1027,697,18,FAINT);
        boolean chosen = !inStash && !selected.isEmpty();
        button(g,Control.ALL,76,776,136,"全选",true,false);
        button(g,Control.MOVE,222,776,246,"转入仓库",chosen,false);
        if (sorting) button(g,Control.DELETE,788,776,240,"销毁所选",chosen,true);
        else {
            button(g,Control.SELL,570,776,224,"出售剩余物品",true,false);
            button(g,Control.DISCARD,804,776,224,"销毁剩余物品",true,true);
        }
        String status=waiting() ? "正在等待服务器确认" : !selected.isEmpty() ? "已选择 "+selected.size()+" 件" : "Ctrl + 左键  快速转移";
        if (page.error()!=null && selected.isEmpty()) status=switch (page.error()) {
            case NO_ROOM -> "仓库空间不足，请先在右侧腾格";
            case VERSION_CHANGED -> "清单已更新，请重新选择";
            case SORT_REQUIRED -> "请先清空临时仓库";
            case CONFIRM_REQUIRED -> "确认已失效，请重新选择";
            default -> "操作未执行，请重新选择";
        };
        text(g,status,76,719,20,page.error()!=null ? GOLD : LIGHT);
    }

    private void confirm(GuiGraphics g) {
        areas.clear();
        controls.clear();
        var quote=page.quote();
        boolean sell = preview.action()==SELL_REST;
        g.fill(0,0,1600,900,0xaf000000);
        g.fill(428,301,1172,599,BLACK);
        g.renderOutline(428,301,744,298,BORDER);
        g.fillGradient(430,303,1170,357,0xff2c3335,0xff161a1b);
        String title=sell ? "出售剩余物品" : preview.action()==DESTROY_TRAY ? "销毁临时仓库所选物品" : "销毁剩余物品";
        text(g,title,457,313,25,TEXT);
        text(g,"共 "+quote.instances()+" 件，已包含容器内的物品。",467,385,25,TEXT);
        text(g,sell ? "预计货款  "+quote.proceeds()+" ₽     ·     领取期限 72 小时" : "物品销毁后无法找回。",467,435,22,sell ? LIGHT : GOLD);
        button(g,Control.CANCEL,707,518,195,"取消",true,false);
        button(g,Control.CONFIRM,921,518,211,sell ? "确认出售" : "确认销毁",true,!sell);
    }

    private void finished(GuiGraphics g) {
        text(g,fromMail ? "整理完成" : "移交完成",76,148,30,TEXT);
        g.fill(76,194,1028,196,BORDER);
        text(g,fromMail ? "临时仓库已清空，可以返回收件箱。" : "转入的物品已保存在仓库中。",76,238,25,FAINT);
        if (page.payment()>0) {
            g.fill(76,311,1028,427,0xff182226);
            text(g,page.paid() ? "货款已领取" : "待领取货款",107,332,25,LIGHT);
            text(g,page.paid() ? "本次货款已到账" : "请在出售后 72 小时内领取",107,373,20,FAINT);
            right(g,page.payment()+" ₽",992,340,36,GOLD);
            if (!page.paid()) button(g,Control.COLLECT,776,451,252,"领取货款",true,false);
        }
        button(g,Control.FINISH,776,776,252,fromMail ? "返回收件箱" : "完成",true,false);
    }

    @Override public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        for (var list:List.of(page.remaining(),page.stash(),page.tray()))
            for (var e:list) labels.prepare(g,e.template());
        controls.clear();
        areas.clear();
        scale=Math.min(width/1600f,height/900f);
        dx=Math.round((width-1600*scale)/2);
        dy=Math.round((height-900*scale)/2);
        mx=(int)((mouseX-dx)/scale);
        my=(int)((mouseY-dy)/scale);
        g.fillGradient(0,0,width,height,0xff122630,0xff040608);
        g.pose().pushPose();
        g.pose().translate(dx,dy,0);
        g.pose().scale(scale,scale,1);
        text(g,fromMail ? "收件箱" : "战局结束",48,41,36,TEXT);
        text(g,fromMail ? "／   回保物品整理" : "／   SCAV 物品转移",231,49,25,FAINT);
        right(g,page.done() ? "已完成" : page.sorting() ? "请先整理" : "转移物品",1541,47,24,page.sorting() ? GOLD : LIGHT);
        g.fill(43,99,1557,101,BORDER);
        g.fill(42,119,1060,852,0xbb060b0f);
        g.fill(1075,119,1558,852,0xc005090c);
        stash(g);
        if (page.done()) finished(g);
        else contents(g);
        if (preview!=null) confirm(g);
        g.pose().popPose();
    }
}
