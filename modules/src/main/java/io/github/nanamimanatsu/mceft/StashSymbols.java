package io.github.nanamimanatsu.mceft;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;

import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;

/** Small monochrome controls share one antialiased mask. Content and foreground are tinted separately. */
enum StashSymbols {
    DROPLET, ENERGY, MASS, GRID, CASE, AMMO, TOOL, BLADE, SAVE, LOCK, GEAR, KNOB, CHECK,
    PERSON, VEST, HEALTH, SHIRT, SKILL, PIN, TASK, CUP, RETURN, CART, MARKET, PRESET, BOOK, MAIL,
    SEARCH, BOX, TACK, INFO, OPEN_BOX, USE_ITEM, SHIELD, RELATION, HEART, TRASH, RIFLE, MAG, FOOD,
    BAG, COIN, SPECIAL, TAG, STAR, MASK;

    static final int SIZE = 48, COLS = 8;
    private static final int W = COLS * SIZE, H = Math.ceilDiv(values().length, COLS) * SIZE;
    private static ResourceLocation atlas;

    static void clear() {
        if (atlas != null) net.minecraft.client.Minecraft.getInstance().getTextureManager().release(atlas);
        atlas = null;
    }

    void draw(GuiGraphics g, int x, int y, int ink) { draw(g, x, y, 18, ink); }

    void draw(GuiGraphics g, int x, int y, int size, int ink) {
        if (atlas == null) atlas = GearArt.upload(raster());
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderColor((ink >> 16 & 255) / 255f, (ink >> 8 & 255) / 255f,
                (ink & 255) / 255f, (ink >>> 24) / 255f);
        g.blit(atlas, x, y, size, size, ordinal() % COLS * SIZE, ordinal() / COLS * SIZE, SIZE, SIZE, W, H);
        RenderSystem.setShaderColor(1, 1, 1, 1);
        RenderSystem.disableBlend();
    }

    static BufferedImage raster() {
        var source = new BufferedImage(W, H, BufferedImage.TYPE_INT_ARGB);
        for (var symbol : values()) {
            var g = source.createGraphics();
            try {
                g.translate(symbol.ordinal() % COLS * SIZE, symbol.ordinal() / COLS * SIZE);
                g.clipRect(1, 1, SIZE - 2, SIZE - 2);
                g.scale(2, 2);
                g.setColor(Color.WHITE);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g.setStroke(new BasicStroke(2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                symbol.paint(g);
            } finally {
                g.dispose();
            }
        }
        return source;
    }

    private static void fill(Graphics2D g, int... points) {
        var path = new Path2D.Float();
        path.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
        path.closePath();
        g.fill(path);
    }

    private void paint(Graphics2D g) {
        switch (this) {
            case DROPLET -> {
                var drop = new Path2D.Double();
                drop.moveTo(12, 1); drop.curveTo(10, 7, 5, 11, 5, 15);
                drop.curveTo(5, 25, 19, 25, 19, 15); drop.curveTo(19, 11, 14, 7, 12, 1);
                g.fill(drop);
            }
            case ENERGY -> fill(g,14,1,4,14,11,14,9,23,20,10,13,10);
            case MASS -> {
                g.drawOval(9,2,6,6);
                fill(g,7,7,17,7,22,22,2,22);
                g.setComposite(AlphaComposite.Clear);
                g.fillOval(8,10,8,8);
            }
            case GRID -> {
                for (int i=0;i<4;i++) g.fillRect(3+i%2*10,3+i/2*10,8,8);
            }
            case CASE -> {
                g.fillRoundRect(2,6,20,14,4,4);
                g.drawRoundRect(8,3,8,6,3,3);
                g.setComposite(AlphaComposite.Clear);
                g.fillRect(2,12,7,2); g.fillRect(15,12,7,2);
            }
            case AMMO -> {
                g.rotate(.67,12,12);
                for (int x=4;x<=18;x+=6) {
                    fill(g,x,9,x+2,2,x+4,9,x+4,18,x,18);
                    g.fillRect(x,19,4,2);
                }
            }
            case TOOL, FOOD -> {
                g.rotate(.78,12,12);
                g.fillRoundRect(10,2,4,21,2,2);
                g.fillOval(8,2,8,7); g.setComposite(AlphaComposite.Clear);
                g.fillRect(11,1,2,5);
                g.setComposite(AlphaComposite.SrcOver);
                g.rotate(-1.56,12,12);
                g.fillRoundRect(11,2,3,20,2,2);
                if (this == FOOD) fill(g,11,1,9,5,9,11,13,12,13,2);
                else g.fillRect(7,4,9,3);
            }
            case BLADE -> {
                fill(g,2,20,6,16,8,18,4,22);
                fill(g,7,14,17,4,22,2,20,8,10,17);
                g.drawLine(5,13,11,19);
            }
            case SAVE -> {
                fill(g,3,2,18,2,22,6,22,22,3,22);
                g.setComposite(AlphaComposite.Clear); g.fillRect(7,3,9,6);
                g.fillOval(8,12,8,8);
            }
            case LOCK -> {
                g.drawOval(6,2,12,14); g.fillRoundRect(4,10,16,12,3,3);
                g.setComposite(AlphaComposite.Clear); g.fillOval(10,13,4,4); g.fillRect(11,16,2,4);
            }
            case GEAR -> {
                g.fillOval(4,4,16,16);
                for (int j=0;j<4;j++) {g.fillRect(10,1,4,22); g.rotate(Math.PI/4,12,12);}
                g.setComposite(AlphaComposite.Clear); g.fillOval(8,8,8,8);
            }
            case KNOB -> { for (int j=0;j<3;j++) g.fillRect(2,4+7*j,20,3); }
            case CHECK -> {g.drawOval(3,3,18,18);g.drawLine(7,11,11,15);g.drawLine(11,15,22,4);}
            case PERSON -> {
                g.fillOval(8,2,8,8); g.fillRoundRect(8,11,8,10,4,3);
                g.setStroke(new BasicStroke(4,1,1));
                g.drawArc(3,4,18,17,180,180);
            }
            case VEST -> {
                fill(g,6,1,10,2,10,6,14,6,14,2,18,1,21,4,19,10,21,13,21,22,3,22,3,13,5,10,3,4);
                g.setComposite(AlphaComposite.Clear);
                g.fillRect(11,6,2,16);g.fillRect(5,13,4,4); g.fillRect(15,13,4,4);
            }
            case HEALTH -> {
                for(int j=0;j<3;j++) { g.fillRect(9,1,6,22); g.rotate(Math.PI/3,12,12); }
            }
            case SHIRT -> fill(g,1,6,7,2,10,5,14,5,17,2,23,6,20,11,18,9,18,22,6,22,6,9,4,11);
            case SKILL -> {g.fillOval(5,2,14,14);g.fillRect(9,15,6,4);g.fillRect(10,20,4,2);}
            case PIN -> {
                g.fillOval(4,1,16,16);fill(g,5,13,19,13,12,23);
                g.setComposite(AlphaComposite.Clear);g.fillOval(9,6,6,6);
            }
            case TASK -> {
                g.fillRoundRect(3,1,18,22,2,2);
                g.setComposite(AlphaComposite.Clear);g.fillRect(6,1,2,22);g.fillRect(10,11,9,2);g.fillRect(10,15,7,2);
            }
            case CUP -> {
                fill(g,12,1,22,6,22,18,12,23,2,18,2,6);
                g.setComposite(AlphaComposite.Clear); STAR.paint(g);
            }
            case STAR -> fill(g,12,5,14,9,19,10,15,14,16,19,12,16,7,19,8,14,5,10,10,9);
            case RETURN, BOOK -> {
                fill(g,1,5,10,9,10,22,1,16);fill(g,23,5,14,9,14,22,23,16);
                if (this == RETURN) fill(g,12,1,18,4,12,12,6,4);
            }
            case CART -> {
                fill(g,4,5,23,5,20,14,7,14);
                g.drawLine(2,3,5,3);g.drawLine(5,3,8,17);g.drawLine(8,17,20,17);
                g.fillOval(7,18,4,4);g.fillOval(16,18,4,4);
            }
            case MARKET -> {
                for(int i=0;i<2;i++) {
                    fill(g,2,3,10,2,8,5,17,6,21,13,15,9,8,9,8,12);
                    g.rotate(Math.PI,12,12);
                }
            }
            case PRESET -> {
                for(int j=0;j<3;j++) {
                    g.fillRect(2,4+7*j,20,2); g.fillRect(j==1?15:6,2+7*j,3,6);
                }
            }
            case MAIL -> {g.fillRoundRect(2,4,20,16,2,2);g.setComposite(AlphaComposite.Clear);g.drawLine(2,5,12,13);g.drawLine(12,13,22,5);}
            case SEARCH -> {g.drawOval(8,2,13,13);g.drawLine(3,21,10,13);}
            case BOX -> {g.drawRect(3,4,18,17);g.fillRect(5,12,14,3);g.fillRect(10,8,4,11);}
            case TACK -> fill(g,4,21,10,12,6,8,10,9,15,4,14,1,23,10,20,9,15,14,16,19,12,15);
            case INFO -> {g.fillOval(10,1,5,5);fill(g,5,10,12,7,16,8,12,18,18,16,16,20,9,22,7,19,10,11);}
            case OPEN_BOX -> {g.drawLine(4,8,4,21);g.drawLine(4,21,20,21);g.drawLine(20,21,20,9);fill(g,3,7,15,1,19,3,5,11);}
            case USE_ITEM -> fill(g,12,1,21,11,15,11,15,22,4,22,4,17,9,17,9,11,3,11);
            case SHIELD -> {var path=new Path2D.Float();path.moveTo(3,4);path.lineTo(12,2);path.lineTo(21,4);
                path.curveTo(21,14,18,18,12,22);path.curveTo(6,18,3,14,3,4);g.draw(path);}
            case RELATION -> {
                g.drawOval(9,2,6,6);g.drawOval(2,15,6,6);g.drawOval(16,15,6,6);
                g.drawLine(11,8,6,15);g.drawLine(13,8,18,15);g.drawLine(8,18,16,18);
            }
            case HEART -> { g.fillOval(1,3,12,12);g.fillOval(11,3,12,12);fill(g,2,12,22,12,12,22); }
            case TRASH -> {
                g.drawRect(5,7,14,15);g.drawLine(2,4,22,4);g.drawLine(10,1,14,1);
                g.drawLine(10,10,10,19);g.drawLine(14,10,14,19);
            }
            case RIFLE -> {
                g.rotate(-.78,12,12);g.fillRect(2,10,15,4);g.fillRect(16,10,9,2);
                g.fillRect(6,14,2,4);g.fillRect(11,13,3,5);g.fillRect(8,8,5,2);g.fillRect(0,10,3,6);
            }
            case MAG -> {
                var magazine = new Path2D.Float();
                magazine.moveTo(10,2);
                magazine.lineTo(21,2);
                magazine.curveTo(20,11,16,17,9,23);
                magazine.lineTo(2,16);
                magazine.quadTo(10,10,10,2);
                g.fill(magazine);
                g.setComposite(AlphaComposite.Clear);
                g.setStroke(new BasicStroke(1.25f));
                for (int j=0; j<2; j++)
                    g.draw(new java.awt.geom.QuadCurve2D.Float(13+j*4,4,12+j*4,10,6+j*3,16+j*3));
            }
            case BAG -> {g.fillRoundRect(5,2,14,20,7,7);g.fillRoundRect(2,10,20,10,4,4);
                g.setComposite(AlphaComposite.Clear);g.drawLine(7,12,17,12);}
            case COIN -> {g.drawOval(2,5,13,13);g.drawOval(9,8,13,13);g.fillOval(6,9,5,5);}
            case SPECIAL -> {g.fillRoundRect(3,1,18,22,3,3);g.setComposite(AlphaComposite.Clear); STAR.paint(g);}
            case TAG -> {fill(g,2,14,14,2,22,2,22,10,10,22);g.setComposite(AlphaComposite.Clear);g.fillOval(15,5,4,4);}
            case MASK -> {g.fillOval(3,1,18,22);g.setComposite(AlphaComposite.Clear);g.fillRoundRect(4,8,16,5,3,3);}
        }
    }
}
