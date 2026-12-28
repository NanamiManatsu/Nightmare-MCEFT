package io.github.nanamimanatsu.mceft;

import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.RenderingHints;
import java.awt.font.FontRenderContext;
import java.awt.image.BufferedImage;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/** Physical-pixel metrics shared by layout and rasterization. No game or GL dependencies. */
final class StashType {
    private static final FontRenderContext CONTEXT = new FontRenderContext(null,true,true);
    static int pixels(float logicalSize,float scale) {
        return Math.clamp(Math.round(logicalSize*scale),scale<0.6f ? 9 : 11,96);
    }

    private final Map<Integer,Font[]> sizes = new HashMap<>();
    private final String[] families;

    StashType() {
        var available = new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        available.addAll(Arrays.asList(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames(Locale.ENGLISH)));
        families = Arrays.stream(new String[]{"Bahnschrift","DIN Alternate","DejaVu Sans",
                "Source Han Sans SC","Noto Sans CJK SC","Noto Sans SC","Microsoft YaHei","PingFang SC",
                "WenQuanYi Micro Hei","Segoe UI Symbol",Font.SANS_SERIF}).filter(available::contains).toArray(String[]::new);
    }

    private Font face(int cp,int px) {
        Font[] fonts = sizes.computeIfAbsent(px,n -> Arrays.stream(families)
                .map(name -> new Font(name,Font.PLAIN,n)).toArray(Font[]::new));
        for (Font f : fonts) if (f.canDisplay(cp)) return f;
        return null;
    }

    record Line(int width,BufferedImage mask) {}

    private record Run(int[] points,Font[] fonts,float[] offsets,int advance) {}

    int measure(String text,int px) {
        var run = layout(text,px);
        return run==null ? -1 : run.advance();
    }

    private Run layout(String text,int px) {
        if (px < 1 || px > 96 || text.length()>512 || text.isEmpty()) return null;
        var points = text.codePoints().toArray();
        var fonts = new Font[points.length];
        float[] offsets = new float[points.length];
        float width = 0;
        for (int j=0;j<points.length;j++) {
            Font f = face(points[j],px);
            if (f==null) return null;
            fonts[j]=f;
            offsets[j]=Character.isIdeographic(points[j]) ? Math.round(width) : width;
            width += (float)f.getStringBounds(Character.toString(points[j]),CONTEXT).getWidth();
        }
        int advance = Math.round(width);
        return advance>2040 ? null : new Run(points,fonts,offsets,advance);
    }

    Line raster(String text,int px) {
        var run = layout(text,px);
        if (run==null) return null;
        int advance=run.advance();
        var points=run.points();
        var fonts=run.fonts();
        var offsets=run.offsets();
        var mask = new BufferedImage(advance+6,px*2,BufferedImage.TYPE_INT_ARGB);
        var g = mask.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,RenderingHints.VALUE_FRACTIONALMETRICS_ON);
            for (int j=0;j<points.length;j++) {
                g.setFont(fonts[j]);
                String glyph = Character.toString(points[j]);
                g.drawString(glyph,3+offsets[j],Math.round(px*1.36f));
                if (px >= 13 && Character.UnicodeScript.of(points[j]) == Character.UnicodeScript.HAN)
                    g.drawString(glyph,3.38f+offsets[j],Math.round(px*1.36f));
            }
        } finally {
            g.dispose();
        }
        // Compensate for thin strokes when blending a grayscale mask over dark panels.
        for (int y=0;y<mask.getHeight();y++) for (int x=0;x<mask.getWidth();x++) {
            int a = mask.getRGB(x,y) >>> 24;
            int coverage = a + (a*(255-a)*3)/(4*255);
            mask.setRGB(x,y,(coverage<<24) | 0xffffff);
        }
        return new Line(advance,mask);
    }
}
