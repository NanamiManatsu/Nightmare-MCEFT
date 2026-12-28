package io.github.nanamimanatsu.mceft;

import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Random;

/** Original inventory artwork. Coordinates are logical units; rasterised once per resource load. */
final class GearDrawing {
    static final int WIDTH = 1024, HEIGHT = 1024;

    enum Mark {
        PERSON(0, 0, 420, 640),
        EARS(430,0), HELM(560,0), MASK(690,0), ARM(820,0),
        TAG(430,130), ARMOUR(560,130), EYES(690,130), PISTOL(820,130),
        BLADE(430,260), RIG(560,260), BAG(690,260), SAFE(820,260),
        RIFLE(430,390,312,128),
        SPECIAL(750,390,65,65), PLAN(820,390,80,80), COMPASS(907,390,80,80),
        HEADER(430,530,320,18), TAG_KEY(756,530,38,23),
        TAB(430,555,146,30), LIVE_TAB(580,555,146,30), BUTTON(730,555,176,24),
        INSPECT(0,650,800,320);

        final int x,y,w,h;
        Mark(int x,int y) { this(x,y,128,128); }
        Mark(int x,int y,int w,int h) { this.x=x; this.y=y; this.w=w; this.h=h; }
    }

    private static final Color CLEAR = new Color(0,0,0,0);
    private static final Color BODY = new Color(0x76222729,true);
    private static final Color EDGE = new Color(0x586d7576,true);
    private static final Color STITCH = new Color(0x40676f70,true);

    static BufferedImage backdrop() {
        var result=new BufferedImage(960,600,BufferedImage.TYPE_INT_ARGB);
        int[] pixels=((DataBufferInt)result.getRaster().getDataBuffer()).getData();
        var random=new Random(42861);
        for (int y=0;y<600;y++) for (int x=0;x<960;x++) {
            double haze = Math.exp(-Math.pow(y/110.,1.5));
            double blue = haze * (Math.exp(-x*x/43000.) + .74*Math.exp(-Math.pow((960-x)/190.,2)));
            double glow = Math.exp(-Math.pow((x-485)/226.,2) - y/76.);
            double bevel = Math.exp(-Math.pow((x-485)/200.,2)-y/185.)
                    * (.5+.5*Math.cos((Math.abs(x-485)+y)*.16)) * .065;
            double rim = Math.exp(-(600-y)/26.);
            double dust = (random.nextDouble()-.5)*(4+8*haze) + ((x-y)&7)*.14;
            int r=(int)(3+blue*20+glow*24+bevel*50+rim*11+dust);
            int g=(int)(6+blue*23+glow*50+bevel*73+rim*15+dust);
            int b=(int)(8+blue*42+glow*61+bevel*89+rim*20+dust);
            pixels[x+y*960]=0xff000000 | Math.max(0,r)<<16 | Math.max(0,g)<<8 | b;
        }
        return result;
    }

    static BufferedImage atlas() {
        var atlas=new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
        for (Mark m: Mark.values()) {
            Graphics2D g=atlas.createGraphics();
            try {
                g.translate(m.x,m.y);
                g.clipRect(0,0,m.w,m.h);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                g.setStroke(new BasicStroke(1.7f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
                draw(g,m);
            } finally {
                g.dispose();
            }
        }
        return atlas;
    }

    private static void draw(Graphics2D g, Mark m) {
        int w=m.w,h=m.h;
        switch(m) {
            case PERSON -> { person(g); return; }
            case HEADER, TAB, LIVE_TAB, BUTTON -> {
                boolean live=m==Mark.LIVE_TAB;
                boolean tab=live || m==Mark.TAB;
                if (tab) g.clip(new Polygon(new int[]{0,w-30,w-1,0},new int[]{0,0,h,h},4));
                g.setPaint(new GradientPaint(0,0,live?Color.WHITE:new Color(m==Mark.HEADER?0x373e40:0x2a3a47),
                        0,h,live?new Color(0xb8c4d3):new Color(0x090c0f)));
                g.fillRect(0,0,w,h);
                stripes(g,w,h,new Color(255,255,255,live ? 34:7),5,1);
                g.setColor(new Color(255,255,255,live?160:28));
                g.fillRect(1,0,w-1,1);
                g.fillRect(0,1,1,h-1);
                g.setColor(new Color(0,0,0,155));
                g.fillRect(0,h-1,w,1);
                return;
            }
            case INSPECT -> {
                g.setColor(Color.BLACK);
                g.fillRect(0,0,w,h);
                stripes(g,w,h,new Color(0x20242a),12,5);
                var fx=new AffineTransform();
                fx.translate(w*.5,h*.5);
                fx.scale(w*.54,h*.63);
                g.setPaint(new RadialGradientPaint(new Point2D.Float(),1,new Point2D.Float(),
                        new float[]{0,.45f,1},new Color[]{CLEAR,new Color(0,0,0,120),Color.BLACK},
                        MultipleGradientPaint.CycleMethod.NO_CYCLE,MultipleGradientPaint.ColorSpaceType.SRGB,fx));
                g.fillRect(0,0,w,h);
                return;
            }
            case TAG_KEY -> {
                g.setPaint(new GradientPaint(0,0,new Color(0xf0f6f6),0,22,new Color(0xa4adab)));
                g.fillPolygon(new int[]{0,37,37,30,0},new int[]{0,0,15,22,22},5);
                return;
            }
            case COMPASS, PLAN -> { navigation(g,m); return; }
            default -> { }
        }
        g.setColor(new Color(1,3,4,148));
        g.fillRect(0,0,w,h);
        stripes(g,w,h,new Color(143,154,163,16),14,6);
        g.setColor(new Color(100,113,116,58));
        g.drawRect(0,0,w-1,h-1);
        g.setColor(EDGE);
        switch(m) {
            case EARS -> {
                g.drawArc(28,18,78,100,0,180);
                g.drawArc(34,23,65,90,0,180);
                g.drawArc(24,14,86,110,15,155);
                plate(g,28,46,34,52,34,78,42,91,34,104,19,98,17,81,25,69);
                plate(g,101,46,96,57,94,78,86,94,97,104,109,99,112,79,106,69);
                g.drawRoundRect(22,74,15,24,9,9);
                g.drawRoundRect(94,74,13,24,9,9);
                line(g,101,91,88,104,68,109,33,108,21,105);
                g.drawRoundRect(12,101,17,7,6,6);
            }
            case HELM -> {
                plate(g,14,66,22,54,25,39,36,26,51,20,78,21,96,31,105,50,103,71,88,78,80,64,65,62,48,71,33,69,18,74);
                line(g,27,65,37,40,66,32,90,40,103,52);
                g.drawRoundRect(45,37,25,18,5,5);
                line(g,36,71,50,98,70,106,90,86,93,77);
                line(g,41,70,54,94,69,99,84,86);
            }
            case MASK -> {
                plate(g,28,111,36,95,36,84,30,69,32,45,39,28,51,19,74,18,88,28,95,51,94,70,88,84,90,96,100,106,88,113,52,116);
                plate(g,40,53,48,50,71,51,87,54,86,63,68,65,47,61);
                line(g,42,69,50,81,72,84,84,75);
                line(g,39,91,59,104,73,106,88,94);
            }
            case ARM -> {
                g.rotate(.38,64,64);
                plate(g,17,43,28,36,94,36,109,43,111,83,104,91,27,92,15,84);
                g.drawRoundRect(39,44,48,37,6,6);
                line(g,54,51,53,72,59,72,64,52,76,53,74,70,62,72);
            }
            case TAG -> {
                g.drawOval(23,22,59,48);
                g.rotate(-.38,63,64);
                g.drawRoundRect(50,50,30,46,8,8);
                g.drawOval(61,53,7,7);
                for (int y=66;y<=85;y+=6) line(g,57,y,73,y);
            }
            case ARMOUR -> {
                plate(g,30,13,47,11,53,26,72,27,81,11,98,15,99,37,109,56,105,100,95,111,35,111,25,100,19,56,28,36);
                g.drawRoundRect(36,37,57,32,11,11);
                g.drawRoundRect(29,78,71,22,5,5);
                line(g,22,72,42,72,50,68,78,68,86,71,108,71);
            }
            case EYES -> {
                g.rotate(-.12,64,64);
                plate(g,10,52,21,45,94,43,115,49,110,74,98,84,78,85,65,73,54,81,33,80,17,72);
                line(g,18,53,24,68,38,75,53,73,62,63,68,63,82,80,98,78,107,57,81,52,65,55,45,52,18,53);
                line(g,24,47,18,38,75,30,103,43);
            }
            case PISTOL -> {
                plate(g,20,37,94,37,99,44,99,53,94,61,106,91,78,93,69,70,57,70,46,58,24,58);
                line(g,22,51,96,51);
                line(g,50,59,77,59,71,67,57,67,55,60);
                for (int x=78;x<=92;x+=4) line(g,x,41,x-2,49);
                line(g,79,64,90,63,99,88,86,89,79,64);
            }
            case BLADE -> {
                g.rotate(-Math.PI/4,64,64);
                plate(g,0,64,24,55,74,55,78,60,128,59,128,72,78,72,76,75,20,73);
                g.drawRoundRect(74,49,5,33,2,2);
                line(g,15,65,30,62,72,62);
                for (int x=84;x<125;x+=6) line(g,x,61,x-3,70);
            }
            case RIG -> {
                plate(g,28,63,32,26,39,16,49,18,92,61,91,71,45,28,41,31,37,66);
                plate(g,95,64,93,26,84,18,77,19,34,60,35,70,82,28,85,31,87,66);
                plate(g,21,65,40,59,70,63,100,58,106,65,106,104,81,110,30,110,21,105);
                for (int u=27;u<100;u+=18) {
                    g.drawRoundRect(u,68,17,38,4,4);
                    g.drawRect(u+2,77,13,5);
                }
            }
            case BAG -> {
                plate(g,22,96,23,66,28,49,36,25,48,15,72,14,88,21,101,47,105,85,96,106,73,115,42,110);
                g.drawRoundRect(38,25,45,39,12,12);
                g.drawRoundRect(33,70,53,36,12,12);
                g.drawRoundRect(89,62,12,35,6,6);
                line(g,38,40,81,40,86,46,85,60,71,66,46,64,36,55);
                line(g,38,83,80,83,85,88);
                line(g,51,20,51,12,66,10,70,16);
                line(g,45,106,46,93,74,93,75,106);
            }
            case SAFE -> {
                plate(g,15,49,24,39,42,39,49,33,88,33,92,37,104,39,111,49,111,87,101,95,25,95,15,85);
                g.drawRoundRect(21,45,84,43,7,7);
                line(g,23,70,36,64,95,64,103,70);
                g.drawRoundRect(48,37,34,7,4,4);
                for (int x:new int[]{26,88}) g.drawRect(x,50,9,28);
            }
            case RIFLE -> {
                g.translate(11,9);
                g.rotate(.025,134,54);
                plate(g,6,49,22,49,28,42,46,42,48,33,54,33,59,42,110,41,114,36,151,35,159,30,202,34,209,39,236,40,254,36,288,41,287,83,278,85,245,60,210,58,198,65,206,86,190,89,179,67,160,68,153,83,135,105,119,94,133,78,138,62,112,62,98,58,61,58,56,54,6,54);
                line(g,61,46,108,46,108,54,60,54,61,46);
                for (int x=68;x<107;x+=7) line(g,x,45,x,58);
                line(g,106,42,181,42,197,47,201,57,138,57,137,62);
                line(g,144,65,140,79,126,97);
                line(g,151,66,146,82,134,101);
                line(g,170,57,169,65,181,65,179,59);
                line(g,198,41,247,47,276,46,274,72,249,54,207,52);
            }
            default -> { }
        }
    }

    private static void navigation(Graphics2D g,Mark m) {
        g.setColor(new Color(0x253232));
        if (m==Mark.COMPASS) {
            g.drawOval(34,1,12,16);
            g.fillOval(11,14,58,58);
            g.setColor(new Color(0x79827a));
            g.fillOval(13,15,54,54);
            g.setColor(new Color(0x12191b));
            g.fillOval(16,18,48,48);
            g.setColor(new Color(0xc3c6a2));
            for (int n=0;n<24;n++) {
                g.drawLine(40,20,40,n%6==0?26:22);
                g.rotate(Math.PI/12,40,42);
            }
            g.rotate(.54,40,42);
            g.fillPolygon(new int[]{36,44,40},new int[]{42,42,61},3);
            g.setColor(new Color(0xd35832));
            g.fillPolygon(new int[]{36,44,40},new int[]{42,42,23},3);
            g.setColor(Color.WHITE);
            g.fillOval(38,40,4,4);
        } else {
            g.rotate(-.35,40,40);
            for (int j=0;j<3;j++) {
                int x=13+18*j, y=j==1?15:19;
                g.setPaint(new GradientPaint(x,y,new Color(j==1?0x938669:0xd7ccac),
                        x+18,y,new Color(j==1?0xd2c5a6:0x9d9274)));
                g.fillPolygon(new int[]{x,x+18,x+18,x},new int[]{y,34-y,80-y,y+46},4);
                g.setColor(new Color(0x647667));
                g.drawRect(x+3,y+8,9,14);
                g.fillRect(x+3,y+30,11,10);
            }
            g.setColor(new Color(0x912e1c));
            line(g,13,26,23,31,35,25,53,40,63,39);
        }
    }

    private static void person(Graphics2D g) {
        // A neutral standing figure, never the player's live skin or an equipment preview from the host.
        var p=shape(221,55,236,43,243,24,259,12,276,9,303,11,316,17,324,30,325,61,318,85,
                331,91,351,100,365,119,374,154,397,177,402,202,418,230,416,273,404,312,
                407,325,393,332,377,322,374,302,379,284,381,249,369,228,358,208,356,243,
                362,258,363,304,348,309,346,337,355,382,357,421,362,452,360,502,368,548,
                363,573,369,591,368,608,356,618,332,618,322,609,321,589,316,575,317,552,
                303,495,298,471,283,443,267,401,254,449,244,470,242,498,225,558,221,586,
                214,596,208,619,197,623,160,617,154,603,164,593,185,581,186,562,190,517,
                191,483,199,433,195,398,197,355,196,318,183,303,182,277,171,270,154,291,
                143,292,134,286,84,333,52,370,28,403,19,393,53,343,89,304,122,275,
                140,255,151,233,168,197,189,166,219,123,226,103,248,91,251,75,241,55);
        g.setPaint(new GradientPaint(0,10,new Color(0x8138393d,true),0,510,new Color(0x482c2526,true)));
        g.fill(p);
        g.setColor(new Color(0x392a3337,true));
        g.draw(p);
        g.clip(p);
        stripes(g,420,636,new Color(0x19555757,true),5,2);
    }

    private static void stripes(Graphics2D g,int w,int h,Color c,int period,int weight) {
        var old=g.getStroke();
        g.setColor(c);
        g.setStroke(new BasicStroke(weight));
        for (int x=-h;x<w;x+=period) g.drawLine(x,0,x+h,h);
        g.setStroke(old);
    }

    private static Path2D shape(int... xy) {
        var p=new Path2D.Float();
        p.moveTo(xy[0],xy[1]);
        for (int i=2;i<xy.length;i+=2) p.lineTo(xy[i],xy[i+1]);
        return p;
    }

    private static void line(Graphics2D g, int... xy) {
        g.setColor(STITCH);
        g.draw(shape(xy));
    }

    private static void plate(Graphics2D g, int... xy) {
        var p=shape(xy);
        p.closePath();
        g.setColor(BODY);
        g.fill(p);
        g.setColor(EDGE);
        g.draw(p);
    }

    private GearDrawing() {}
}
