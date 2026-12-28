package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.storage.QuickSlots;
import io.github.nanamimanatsu.mceft.storage.StashService.View;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

import java.util.List;

/** Equipment footer and in-field strip use the same order, labels, icons and hit geometry. */
public final class QuickBar {
    public static final List<String> DEFAULT = List.of("G","U","1","2","3","4","5","6","7","8","9","0");
    static final int LEFT = 558, STEP = 70, SIZE = 65;
    private static final int WIDTH = 11 * STEP + SIZE;
    private final StashText labels = new StashText();
    private int generation = -1;

    static String caption(List<String> keys, int key) { return keys.get(key == 0 ? 11 : key+1); }

    static int top(int height) { return height - 121; }

    static int slotAt(int x, int y, int height) {
        int dx = x - LEFT, dy = y - top(height);
        if (dy < 0 || dy >= SIZE || dx < 0 || dx >= WIDTH || dx % STEP >= SIZE) return -1;
        return key(dx / STEP);
    }

    // G and melee are fixed equipment positions. -1 only means outside the strip.
    private static int key(int index) {
        return index == 11 ? 0 : index < 2 ? index + 10 : index - 1;
    }

    static void row(GuiGraphics g, StashText text, List<String> keys, View view, QuickSlots slots,
                    int left, int y, boolean hud, int active, int hover, int drop) {
        var mc = Minecraft.getInstance();
        float scale = g.pose().last().pose().m00() * (float) mc.getWindow().getGuiScale();
        int px = StashType.pixels(14, scale), small = StashType.pixels(13, scale);
        for (int j = 0; j < DEFAULT.size(); j++) {
            int x = left + j * STEP, key = key(j);
            var item = slots.resolve(key, view.items());
            boolean selected = item != null && key == active;
            boolean hot = key == hover && (drop != 0 || item != null);
            int border = selected ? 0xffffd477 : hot ? (drop < 0 ? 0xffde6048 : 0xffb0e985)
                    : hud ? 0x956e7778 : 0xff616565;
            if (!hud) g.fill(x-2,y-2,x+67,y+67,0x66000000);
            if (selected) g.fill(x,y,x+SIZE,y+SIZE,0xd34b4129);
            else if (hot) g.fill(x,y,x+SIZE,y+SIZE,drop < 0 ? 0xb961211a : 0xbd30492c);
            else if (hud) g.fill(x,y,x+SIZE,y+SIZE,item == null ? 0x68070b0e : 0xa3131b1f);
            else g.fillGradient(x,y,x+SIZE,y+SIZE,0xff0b0d0e,0xff222325);
            if (item != null) {
                StashIcons.draw(g,item.template(),x+6,y+6,54);
                if (item.template().capacity() > 0) {
                    text.draw(g,mc.font,item.remaining()+"/"+item.template().capacity(),
                            x+62,y+48,small,0xffffa262,true,true);
                }
                String name = item.template().key().equals("mceft:flask") ? "水壶" : StashScreen.name(item);
                name = text.fit(mc.font,name,small,Math.round(scale*SIZE));
                text.draw(g,mc.font,name,x+32-Math.round(text.width(mc.font,name,small)/(2*scale)),
                        y+67,small,selected ? 0xffffda85 : 0xffd2dcdf,false,true);
            }
            String label = text.fit(mc.font,keys.get(j),px,Math.round(54*scale));
            int tag = Math.clamp(Math.round(text.width(mc.font,label,px)/scale)+10,22,60);
            GearArt.mark(g,GearDrawing.Mark.TAG_KEY,x+2,y+2,tag,22);
            text.draw(g,mc.font,label,x+5,y+5,px,0xff16202a,false,false);
            StashScreen.lines(g,x,y,SIZE,SIZE,border,1,1);
            if (selected || hot) StashScreen.lines(g,x+1,y+1,SIZE-2,SIZE-2,border,1,1);
        }
    }

    public void draw(GuiGraphics g, List<String> keys, View view, QuickSlots slots, int active) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null || mc.options.hideGui || view == null) return;
        if (generation != StashIcons.generation()) {
            labels.clear();
            generation = StashIcons.generation();
        }
        for (int key : slots.items().keySet()) {
            var entry = slots.resolve(key,view.items());
            if (entry != null) StashIcons.prepare(g,entry.template());
        }
        float scale = Math.min(g.guiWidth() / 1920f, g.guiHeight() / 1080f);
        var pose = g.pose();
        pose.pushPose();
        try {
            pose.translate((g.guiWidth() - WIDTH * scale) / 2, 0, 0);
            pose.scale(scale,scale,1);
            row(g,labels,keys,view,slots,0,16,true,active,-1,0);
        } finally {
            pose.popPose();
        }
    }

    public void clear() {
        labels.clear();
        generation = -1;
    }
}
