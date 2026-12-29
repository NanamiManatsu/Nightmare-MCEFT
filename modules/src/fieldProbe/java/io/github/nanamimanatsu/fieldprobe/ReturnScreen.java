package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.FieldLabels;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.function.Consumer;

import static io.github.nanamimanatsu.fieldprobe.ReturnWire.*;
import static org.lwjgl.glfw.GLFW.GLFW_KEY_ESCAPE;

/** Each page is an actual, already delivered batch. Only the host can create a claim offer. */
final class ReturnScreen extends Screen {
    enum Control { PREVIOUS, NEXT, REFRESH, SELECT, PREVIEW, CONFIRM, CANCEL, CLOSE }
    private static final int TEXT = 0xffe1e6e6, MUTED = 0xff9cabad, GOLD = 0xffe0c892;
    private static final int AQUA = 0xff99d5d6, LINE = 0xff465258, BLACK = 0xff070b0e;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd   HH:mm:ss")
            .withZone(ZoneId.systemDefault());
    private final FieldLabels labels = new FieldLabels();
    private final Consumer<Input> send;
    private final Set<UUID> selected = new LinkedHashSet<>();
    private final Map<Object, TransferScreen.Box> buttons = new LinkedHashMap<>();
    private Page page;
    private boolean waiting;
    private float scale;
    private int dx, dy, mx, my, row;

    ReturnScreen(Page page, Consumer<Input> send) {
        super(Component.literal("回保收件箱"));
        this.page = page;
        this.send = send;
    }

    Page page() { return page; }
    boolean waiting() { return waiting; }
    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean shouldCloseOnEsc() { return false; }
    @Override public void removed() { labels.clear(); }

    void accept(Page next) {
        if (!waiting || !next.follows(page)) return;
        waiting = false;
        if (page.index() != next.index()) row = 0;
        if (next.offer() == null) selected.clear();
        page = next;
        buttons.clear();
    }

    void issue(Input input) {
        if (waiting || page.closed()) return;
        waiting = true;
        send.accept(input);
    }

    private void action(Op op, UUID reference) {
        issue(new Input(page.ticket(), page.serial() + 1, op, 0, reference,
                op == Op.PREVIEW ? List.copyOf(selected) : List.of()));
    }

    private void browse(int index) {
        issue(new Input(page.ticket(), page.serial() + 1, Op.BROWSE, index, null, List.of()));
    }

    @Override public void onClose() {
        if (page.offer() != null) action(Op.CANCEL, page.offer().token());
        else if (!selected.isEmpty()) selected.clear();
        else action(Op.CLOSE, null);
    }

    @Override public boolean keyPressed(int key, int code, int mods) {
        if (!waiting && key == GLFW_KEY_ESCAPE) onClose();
        return true;
    }

    private List<Piece> items() {
        return page.letter() == null ? List.of() : page.letter().items();
    }

    private int lastRow() { return Math.max(0, (items().size() + 3) / 4 - 2); }

    @Override public boolean mouseScrolled(double x, double y, double h, double v) {
        if (!waiting && page.offer() == null) row = Math.clamp(row - (int) Math.signum(v), 0, lastRow());
        return true;
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        if (waiting || page.closed() || button != 0 || scale == 0) return true;
        for (var hit : buttons.entrySet()) {
            if (!hit.getValue().has((int)((x-dx)/scale), (int)((y-dy)/scale))) continue;
            if (hit.getKey() instanceof UUID id) {
                if (!selected.remove(id)) selected.add(id);
            } else switch ((Control) hit.getKey()) {
                case CLOSE -> action(Op.CLOSE, null);
                case REFRESH -> browse(page.index());
                case PREVIOUS -> browse(page.index() - 1);
                case NEXT -> browse(page.index() + 1);
                case SELECT -> {
                    if (selected.size() == items().size()) selected.clear();
                    else items().forEach(i -> selected.add(i.id()));
                }
                case PREVIEW -> action(Op.PREVIEW, page.letter().batch());
                case CONFIRM -> action(Op.CONFIRM, page.offer().token());
                case CANCEL -> action(Op.CANCEL, page.offer().token());
            }
            return true;
        }
        return true;
    }

    boolean click(Object target) {
        var b = buttons.get(target);
        return b != null && mouseClicked(dx + (b.x()+b.w()*.5)*scale, dy + (b.y()+b.h()*.5)*scale, 0);
    }

    private void label(GuiGraphics g, String s, int x, int y, int size, int color) {
        labels.draw(g, s, x, y, size, color, false);
    }

    private void right(GuiGraphics g, String s, int x, int y, int size, int color) {
        labels.draw(g, s, x, y, size, color, true);
    }

    private void button(GuiGraphics g, Control key, int x, int y, int w, String caption, boolean enabled) {
        enabled &= !waiting;
        var b = new TransferScreen.Box(x, y, w, 46);
        if (enabled) buttons.put(key, b);
        boolean hot = enabled && b.has(mx, my);
        g.fill(x, y, x+w, y+46, !enabled ? 0xff181f22 : hot ? 0xffe2d8b6 : 0xff36484d);
        g.fill(x, y, x+3, y+46, enabled ? AQUA : LINE);
        label(g, caption, x+16, y+10, 21, !enabled ? 0xff627075 : hot ? BLACK : TEXT);
    }

    private void summary(GuiGraphics g) {
        var letter = page.letter();
        label(g, "承保商人", 185, 220, 20, MUTED);
        String trader = letter == null ? "—" : switch (letter.trader()) {
            case PRAPOR -> "Prapor";
            case THERAPIST -> "Therapist";
            case JAEGER -> "Jaeger";
        };
        label(g, trader, 183, 258, 38, TEXT);
        g.fill(185, 323, 491, 325, LINE);
        if (letter != null) {
            label(g, "投递时间", 185, 354, 19, MUTED);
            label(g, DATE.format(Instant.ofEpochSecond(letter.sent())), 185, 385, 21, TEXT);
            label(g, "领取截止", 185, 450, 19, MUTED);
            label(g, DATE.format(Instant.ofEpochSecond(letter.expires())), 185, 481, 21, GOLD);
            label(g, "已领取", 185, 565, 21, MUTED);
            right(g, letter.claimed()+" 件", 490, 565, 21, TEXT);
            label(g, "已过期", 185, 609, 21, MUTED);
            right(g, letter.expired()+" 件", 490, 609, 21, letter.expired()>0 ? GOLD : TEXT);
        }
        button(g, Control.PREVIOUS, 185, 693, 142, "上一封", page.index()>0);
        button(g, Control.NEXT, 347, 693, 144, "下一封", page.index()+1<page.count());
    }

    private void piece(GuiGraphics g, Piece item, int x, int y) {
        var box = new TransferScreen.Box(x, y, 200, 163);
        if (!waiting) buttons.put(item.id(), box);
        boolean picked = selected.contains(item.id());
        g.fillGradient(x, y, x+200, y+163, picked ? 0xff344b3e : 0xff263338, 0xff121719);
        labels.icon(g, item.template(), x+34, y+18, 132);
        right(g, TransferScreen.name(item.template().key()), x+191, y+7, 18, TEXT);
        String value = item.charge() >= 0 ? item.charge()+"%" : item.quantity()>1 ? "×"+item.quantity()
                : item.template().capacity()>0 ? item.remaining()+"/"+item.template().capacity()
                : item.template().maxDurability()>0 ? item.durability()+"/"+item.template().maxDurability() : "";
        if (!value.isEmpty()) right(g, value, x+191, y+132, 20, GOLD);
        g.renderOutline(x, y, 200, 163, box.has(mx,my) ? GOLD : picked ? 0xffa2cc8e : LINE);
        if (picked) g.fill(x+5, y+5, x+16, y+16, 0xffa2cc8e);
    }

    private void contents(GuiGraphics g) {
        label(g, "返还物品", 575, 216, 28, TEXT);
        right(g, "可领取  "+items().size()+" 件", 1412, 221, 21, AQUA);
        g.fill(575, 263, 1412, 265, LINE);
        if (items().isEmpty()) {
            String status = page.letter()==null ? "暂无回保邮件"
                    : page.letter().expired()>0 ? "未领取的物品已过期" : "本批物品已全部领取";
            label(g, status, 575, 336, 26, MUTED);
        }
        row = Math.min(row, lastRow());
        for (int i=0; i<8 && row*4+i<items().size(); i++)
            piece(g, items().get(row*4+i), 575+(i%4)*212, 284+(i/4)*174);
        if (lastRow()>0) right(g, "滚轮翻页  "+(row+1)+" / "+(lastRow()+1), 1412, 641, 18, MUTED);
        String hint = waiting ? "正在核对物品" : page.stored()>0 ? "已存入仓库  "+page.stored()+" 件"
                : selected.isEmpty() ? "可按件领取，包内物品单独返还" : "已选 "+selected.size()+" 件";
        if (page.error()!=null && selected.isEmpty()) hint = switch (page.error()) {
            case EXPIRED -> "领取期限已过，未移动物品";
            case VERSION_CHANGED -> "物品或仓库有变化，请重新选择";
            case CONFIRM_REQUIRED -> "确认已失效，请重新选择";
            default -> "无法领取，请刷新清单";
        };
        label(g, hint, 575, 641, 20, page.error()!=null ? GOLD : MUTED);
        button(g, Control.SELECT, 575, 693, 165, selected.size()>0 && selected.size()==items().size()
                ? "取消全选" : "全选", !items().isEmpty());
        button(g, Control.REFRESH, 936, 693, 154, "刷新", true);
        button(g, Control.PREVIEW, 1105, 693, 307, "领取所选物品", !selected.isEmpty());
    }

    private void confirmation(GuiGraphics g) {
        buttons.clear();
        var offer = page.offer();
        g.fill(0,0,1600,900,0xaf000000);
        g.fill(430,282,1170,618,BLACK);
        g.renderOutline(430,282,740,336,LINE);
        g.fillGradient(432,284,1168,341,0xff2e3739,0xff171b1b);
        label(g,"确认领取",459,295,25,TEXT);
        label(g,"转入仓库",470,371,23,TEXT);
        right(g,offer.stored()+" 件",1128,371,23,AQUA);
        label(g,"进入临时仓库",470,421,23,TEXT);
        right(g,offer.overflow()+" 件",1128,421,23,offer.overflow()>0 ? GOLD : TEXT);
        label(g,offer.overflow()>0 ? "领取后须清空临时仓库才能继续。" : "确认后，所选物品将从邮件中移出。",
                470,475,20,MUTED);
        button(g,Control.CANCEL,703,540,195,"取消",true);
        button(g,Control.CONFIRM,916,540,209,"确认领取",true);
    }

    @Override public void render(GuiGraphics g, int mouseX, int mouseY, float delta) {
        for (var item : items()) labels.prepare(g, item.template());
        buttons.clear();
        scale = Math.min(width/1600f, height/900f);
        dx = Math.round((width-1600*scale)/2);
        dy = Math.round((height-900*scale)/2);
        mx = (int)((mouseX-dx)/scale);
        my = (int)((mouseY-dy)/scale);
        g.fillGradient(0,0,width,height,0xff122630,0xff040608);
        g.pose().pushPose();
        g.pose().translate(dx,dy,0);
        g.pose().scale(scale,scale,1);
        g.fill(154,108,1446,174,0xff1b292f);
        label(g,"收件箱",183,120,32,TEXT);
        label(g,"／   装备回保",331,128,23,MUTED);
        right(g,(page.count()==0 ? 0 : page.index()+1)+" / "+page.count(),1230,127,22,AQUA);
        button(g,Control.CLOSE,1272,118,140,"关闭",true);
        g.fill(154,184,523,772,0xe5070c0f);
        g.fill(536,184,1446,772,0xe5070c0f);
        summary(g);
        contents(g);
        if (page.offer()!=null) confirmation(g);
        g.pose().popPose();
    }
}
