package io.github.nanamimanatsu.mceft;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import io.github.nanamimanatsu.mceft.GearDrawing.Mark;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

import java.awt.image.BufferedImage;

/** The matte and transparent marks outlive individual windows, like the item atlas. */
final class GearArt {
    private static ResourceLocation atlas, background;

    static ResourceLocation upload(BufferedImage source) {
        int w=source.getWidth(), h=source.getHeight();
        var image=new NativeImage(w,h,false);
        for (int y=0;y<h;y++) for (int x=0;x<w;x++) {
            int c=source.getRGB(x,y);
            image.setPixelRGBA(x,y,(c&0xff00ff00) | (c&255)<<16 | (c>>16&255));
        }
        var texture=new DynamicTexture(image);
        texture.setFilter(true,false);
        return Minecraft.getInstance().getTextureManager().register("mceft_gear",texture);
    }

    static void background(GuiGraphics g,int height) {
        if (background==null) background=upload(GearDrawing.backdrop());
        g.blit(background,0,0,StashLayout.WIDTH,height,0,0,960,600,960,600);
    }

    static void mark(GuiGraphics g,Mark mark,int x,int y,int w,int h) {
        if (atlas==null) atlas=upload(GearDrawing.atlas());
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        g.blit(atlas,x,y,w,h,mark.x,mark.y,mark.w,mark.h,GearDrawing.WIDTH,GearDrawing.HEIGHT);
        RenderSystem.disableBlend();
    }

    static void clear() {
        var manager=Minecraft.getInstance().getTextureManager();
        if (atlas!=null) manager.release(atlas);
        if (background!=null) manager.release(background);
        atlas=background=null;
    }

    private GearArt() {}
}
