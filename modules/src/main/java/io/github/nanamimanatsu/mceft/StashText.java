package io.github.nanamimanatsu.mceft;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

import java.util.LinkedHashMap;

/** Per-screen cache of white alpha masks. Tint and shadow do not duplicate textures. */
final class StashText {
    private record Key(String text,int px) {}
    private record Label(int width,ResourceLocation texture,int w,int h) {}
    private final LinkedHashMap<Key,Label> cache = new LinkedHashMap<>(128,0.75f,true);
    private static final int MAX_PIXELS = 2 * 1024 * 1024;
    private final LinkedHashMap<Key,Integer> advances = new LinkedHashMap<>(128,0.75f,true);
    private int cachedPixels;
    private StashType type;
    private boolean fallback;

    private Label label(String text,int px) {
        Key key = new Key(text,px);
        var hit = cache.get(key);
        if (hit!=null) return hit;
        StashType.Line line = null;
        if (!fallback) {
            try {
                if (type==null) type = new StashType();
                line = type.raster(text,px);
            } catch (LinkageError | java.awt.AWTError | RuntimeException unavailable) {
                fallback = true;
            }
        }
        var manager = Minecraft.getInstance().getTextureManager();
        int pixels = line==null ? 0 : line.mask().getWidth()*line.mask().getHeight();
        while (cache.size()>=384 || cachedPixels+pixels>MAX_PIXELS) {
            var old = cache.pollFirstEntry().getValue();
            cachedPixels -= old.w()*old.h();
            if (old.texture()!=null) manager.release(old.texture());
        }
        Label result;
        if (line==null) {
            result = new Label(-1,null,0,0);
        } else {
            var mask = line.mask();
            int w=mask.getWidth(), h=mask.getHeight();
            var image = new NativeImage(w,h,false);
            for (int y=0;y<h;y++) for (int x=0;x<w;x++)
                image.setPixelRGBA(x,y,mask.getRGB(x,y));
            var texture = manager.register("mceft_text",new DynamicTexture(image));
            result = new Label(line.width(),texture,w,h);
        }
        cachedPixels += pixels;
        cache.put(key,result);
        return result;
    }

    void prepare(String value, int px) {
        label(value, px);
    }

    void clear() {
        var manager = Minecraft.getInstance().getTextureManager();
        for (var label : cache.values()) if (label.texture()!=null) manager.release(label.texture());
        cache.clear();
        advances.clear();
        cachedPixels = 0;
    }

    int width(Font font,String text,int px) {
        if (text.isEmpty()) return 0;
        // Fitting a long name may probe many prefixes. Only upload the chosen one.
        var key = new Key(text,px);
        var ready = cache.get(key);
        if (ready!=null && ready.texture()!=null) return ready.width();
        if (!fallback && ready==null) {
            try {
                if (type==null) type = new StashType();
                int measured = advances.computeIfAbsent(key,k -> type.measure(text,px));
                if (advances.size()>768) advances.pollFirstEntry();
                if (measured>=0) return measured;
            } catch (LinkageError | java.awt.AWTError | RuntimeException unavailable) {
                fallback = true;
            }
        }
        return Math.round(font.width(text)*px/8f);
    }

    String fit(Font font,String value,int px,int limit) {
        if (width(font,value,px)<=limit) return value;
        int lo=0,hi=value.codePointCount(0,value.length());
        while (lo<hi) {
            int n=(lo+hi+1)/2;
            if (width(font,value.substring(0,value.offsetByCodePoints(0,n)),px)<=limit) lo=n;
            else hi=n-1;
        }
        return value.substring(0,value.offsetByCodePoints(0,lo));
    }

    void draw(GuiGraphics g,Font font,String value,int x,int y,int px,int color,boolean right,boolean shadow) {
        if (value.isEmpty()) return;
        var pose = g.pose();
        var m = pose.last().pose();
        float gui = (float)Minecraft.getInstance().getWindow().getGuiScale();
        int left = Math.round((m.m30()+x*m.m00())*gui) - (right ? width(font,value,px) : 0);
        int top = Math.round((m.m31()+y*m.m11())*gui);
        var l = label(value,px);
        pose.pushPose();
        try {
            pose.last().pose().identity().translation(left/gui,top/gui,m.m32()).scale(1/gui,1/gui,1);
            if (l.texture()==null) {
                pose.scale(px/8f,px/8f,1);
                g.drawString(font,value,0,0,color,shadow);
                return;
            }
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            if (shadow) blit(g,l,-2,1-px/2,0xf0000000);
            blit(g,l,-3,-px/2,color);
        } finally {
            RenderSystem.setShaderColor(1,1,1,1);
            RenderSystem.disableBlend();
            pose.popPose();
        }
    }

    private static void blit(GuiGraphics g,Label l,int x,int y,int color) {
        RenderSystem.setShaderColor((color>>16&255)/255f,(color>>8&255)/255f,(color&255)/255f,(color>>>24)/255f);
        g.blit(l.texture(),x,y,l.w(),l.h(),0,0,l.w(),l.h(),l.w(),l.h());
    }
}
