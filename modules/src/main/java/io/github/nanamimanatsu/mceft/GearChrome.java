package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.GearDrawing.Mark;
import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;

import static io.github.nanamimanatsu.mceft.StashLayout.*;
import static io.github.nanamimanatsu.mceft.StashSymbols.*;
import static io.github.nanamimanatsu.mceft.GearArt.mark;

/** Shared, immutable furniture. Only the session owner decides which pages and actions exist. */
final class GearChrome {
    private static final int WHITE=0xffd8e3e8, DIM=0xffafc0c6, GOLD=0xffe5c174;
    private static final String[] TABS={"总览","装备","健康","自定义","技能","地图","任务","成就","转生"};
    private static final StashSymbols[] TAB_ICONS={PERSON,VEST,HEALTH,MASK,SKILL,PIN,TASK,CUP,RETURN};
    private static final StashSymbols[] FOOT_ICONS={PERSON,CART,MARKET,PRESET,BOOK,MAIL,SEARCH,BOX};
    private static final String[] KEYS={"G","Mb5","1","2","3","4","5","6","7","8","9","0"};
    private static final String[] FOOT={"角色","商人","跳蚤市场","预设","手册","消息","调查","扩展包"};
    private static final int[] FOOT_W={83,83,115,83,83,83,83,83};
    private static final StashSymbols[] FILTERS={GRID,RIFLE,MAG,AMMO,HEALTH,FOOD,BLADE,GEAR,TAG,
            MARKET,SHIRT,COIN,CASE,BAG,BOOK,PIN,SPECIAL,CHECK};
    private final StashLayout layout;
    private final Font font;
    private final StashText labels;

    GearChrome(StashLayout layout,Font font,StashText labels) {
        this.layout=layout;
        this.font=font;
        this.labels=labels;
    }

    private void text(GuiGraphics g,String name,int x,int y,int size,int color) {
        int px=StashType.pixels(size,g.pose().last().pose().m00()*(float)Minecraft.getInstance().getWindow().getGuiScale());
        labels.draw(g,font,name,x,y,px,color,false,false);
    }

    void navigation(GuiGraphics g,boolean back,int x,int y,boolean lobby,boolean chart,boolean canMap) {
        int hot=tabAt(x,y,lobby);
        int selected=chart ? MAP_TAB : GEAR_TAB;
        for (int j=tabCount(lobby)-1;j>=0;j--) {
            int page=tab(j,lobby);
            if (page!=selected) button(g,j,page,false,hot==page && (page==GEAR_TAB || page==MAP_TAB && canMap));
        }
        button(g,tabIndex(selected,lobby),selected,true,false);
        text(g,"返回",1768,7,27,back ? GOLD : WHITE);
    }

    private void button(GuiGraphics g,int index,int page,boolean selected,boolean hover) {
        int x=tabX(index);
        mark(g,selected?Mark.LIVE_TAB:Mark.TAB,x,12,146,30);
        int ink=selected ? 0xff1d2533 : hover ? GOLD : 0xffc7d9e1;
        TAB_ICONS[page].draw(g,x+22,16,22,ink);
        text(g,TABS[page],x+48,18,16,ink);
    }

    void quickBar(GuiGraphics g,int bound,Entry compass) {
        int row=layout.height()-121;
        header(g,558,row-26,128,"快捷栏",false);
        for (int j=0;j<KEYS.length;j++) {
            int x=558+j*70;
            g.fill(x-2,row-2,x+67,row+67,0x66000000);
            g.fillGradient(x,row,x+65,row+65,0xff0b0d0e,0xff222325);
            g.renderOutline(x,row,65,65,0xff616565);
            if (compass!=null && bound>=0 && KEYS[j].equals(Integer.toString(bound))) {
                StashIcons.draw(g,compass.template(),x+6,row+6,54);
                text(g,"指南针",x+14,row+65,12,DIM);
            }
            mark(g,Mark.TAG_KEY,x+2,row+2,j==1?38:22,22);
            text(g,KEYS[j],x+5,row+5,14,0xff1c2326);
        }
    }

    void footer(GuiGraphics g) {
        int h=layout.height();
        text(g,"NIGHTMARE   /   MCEFT",12,h-57,16,0xff687175);
        g.fillGradient(0,h-64,WIDTH,h-33,0x00000000,0x4080786a);
        g.fill(0,h-33,WIDTH,h,0xff030405);
        g.fill(10,h-30,109,h-2,0xff101214);
        KNOB.draw(g,20,h-25,DIM);
        text(g,"主菜单",48,h-26,16,DIM);
        g.fill(117,h-30,217,h-2,0xff101214);
        BOX.draw(g,125,h-25,DIM);
        text(g,"藏身处",152,h-26,16,DIM);
        int x=1100;
        for (int j=0;j<FOOT.length;j++) {
            g.fill(x,h-30,x+FOOT_W[j],h-2,j==0?0xffb1afa0:0xff101214);
            int ink=j==0?0xff111617:0xffbfbfaf;
            FOOT_ICONS[j].draw(g,x+10,h-25,ink);
            text(g,FOOT[j],x+36,h-26,16,ink);
            x+=FOOT_W[j]+8;
        }
        GEAR.draw(g,1882,h-25,DIM);
    }

    void header(GuiGraphics g,int x,int y,int w,String label,boolean arrow) {
        mark(g,Mark.HEADER,x,y,w,18);
        text(g,label,x+4,y+1,15,WHITE);
        if (arrow) {
            for (int i=0;i<9;i++) {
                int left=x+w-8-Math.abs(4-i);
                g.fill(left,y+4+i,left+2,y+5+i,0xffaebbba);
            }
        }
    }

    void slot(GuiGraphics g,int x,int y,int w,int h,String label,Mark slot) {
        header(g,x,y,w,label,true);
        mark(g,slot,x,y+20,w,h);
    }

    void equipment(GuiGraphics g,boolean lobby,int grams) {
        if (lobby) {
            mark(g,Mark.BUTTON,22,69,81,40);
            SHIRT.draw(g,50,77,24,WHITE);
            g.fill(122,69,503,109,0x3a04080b);
            g.renderOutline(122,69,381,40,0xff55636b);
            text(g,"NEW PRESET 1",244,78,21,0xffd9d8cf);
            mark(g,Mark.BUTTON,524,69,81,40);
            SAVE.draw(g,552,77,24,0xff79848a);
        }
        mark(g,Mark.PERSON,42,168,420,640);
        slot(g,65,147,128,128,"耳机",Mark.EARS);
        slot(g,249,147,128,128,"头部装备",Mark.HELM);
        slot(g,433,147,128,128,"面部装备",Mark.MASK);
        slot(g,65,313,128,46,"臂带",Mark.ARM);
        slot(g,65,393,128,48,"狗牌",Mark.TAG);
        slot(g,249,313,128,128,"身体护甲",Mark.ARMOUR);
        slot(g,433,313,128,128,"眼部装备",Mark.EYES);
        slot(g,65,481,312,127,"主武器(吊索)",Mark.RIFLE);
        slot(g,433,481,128,127,"枪套",Mark.PISTOL);
        slot(g,65,651,312,127,"主武器(背部)",Mark.RIFLE);
        slot(g,433,651,128,127,"刀鞘",Mark.BLADE);
        int y=layout.bottom()-54;
        MASS.draw(g,33,y-3,27,0xffaecfb5);
        String weight=String.format(java.util.Locale.ROOT,"%.1f",grams/1000.);
        float scale=g.pose().last().pose().m00()*(float)Minecraft.getInstance().getWindow().getGuiScale();
        int px=StashType.pixels(29,scale);
        while (px>9 && labels.width(font,weight,px)>84*scale) px--;
        labels.draw(g,font,weight,139,y-6,px,0xffa5cfb1,true,false);
        text(g,"KG",141,y-4,13,0xff819491);
        // Survival attributes are not part of a stash response. Do not substitute vanilla hunger or hearts.
        HEALTH.draw(g,171,y-3,27,0xffb6e625);
        text(g,"—",209,y-6,29,0xffb6e625);
        DROPLET.draw(g,320,y-3,27,0xff6ec7e7);
        text(g,"—",354,y-6,29,0xff6ec7e7);
        ENERGY.draw(g,469,y-3,27,0xffdedab7);
        text(g,"—",503,y-6,29,0xffdedab7);
    }

    void filters(GuiGraphics g) {
        mark(g,Mark.BUTTON,1229,57,34,20);
        VEST.draw(g,1235,58,GOLD);
        mark(g,Mark.BUTTON,1265,57,119,20);
        SEARCH.draw(g,1271,58,DIM);
        text(g,"搜索",1293,60,13,DIM);
        mark(g,Mark.BUTTON,1390,57,119,20);
        GRID.draw(g,1396,58,DIM);
        text(g,"整理栏位",1418,60,13,DIM);
        for (int j=0;j<FILTERS.length;j++) {
            int y=79+j*34;
            g.fillGradient(1229,y,1261,y+32,j==0 ? 0xff6e858a:0xff30393e,j==0?0xff46575b:0xff192326);
            FILTERS[j].draw(g,1233,y+4,24,j==14||j==15 ? 0xff415053 : 0xffbeccce);
        }
        int y=layout.bottom()-99;
        for (var icon:new StashSymbols[]{PIN,LOCK,PRESET}) {
            g.fill(1229,y,1261,y+31,0xff202a30);
            icon.draw(g,1234,y+5,22,0xff64acb9);
            y+=34;
        }
    }
}
