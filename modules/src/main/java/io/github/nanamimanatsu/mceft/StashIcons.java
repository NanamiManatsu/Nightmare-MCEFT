package io.github.nanamimanatsu.mceft;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Lighting;
import net.minecraft.core.registries.BuiltInRegistries;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.PoseStack;
import io.github.nanamimanatsu.mceft.domain.ItemTemplate;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;

import java.util.*;

@EventBusSubscriber(modid = Mceft.ID, value = Dist.CLIENT)
public final class StashIcons {
    private static final int SIZE = 256;
    private static final Map<String, ModelResourceLocation> MODELS = new HashMap<>();
    private static final Map<String, Optional<ResourceLocation>> CACHE = new HashMap<>();
    private static final List<ResourceLocation> GENERATED = new ArrayList<>();

    @SubscribeEvent
    public static void models(ModelEvent.RegisterAdditional event) {
        for (var name : List.of("canvas_pack", "cell", "ceramic_bead", "flask", "field_rig", "safe_case")) {
            var model = ModelResourceLocation.standalone(ResourceLocation.fromNamespaceAndPath("mceft", "stash/" + name));
            MODELS.put("mceft:" + name, model);
            event.register(model);
        }
    }

    @SubscribeEvent
    public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) manager -> {
            clear();
            GearArt.clear();
            StashSymbols.clear();
        });
    }

    private static int generation;
    static int generation() { return generation; }

    static void clear() {
        generation++;
        GENERATED.forEach(Minecraft.getInstance().getTextureManager()::release);
        GENERATED.clear();
        CACHE.clear();
    }

    // Prepare before pushing a scissor rectangle or drawing the screen.
    static void prepare(GuiGraphics graphics, ItemTemplate template) {
        CACHE.computeIfAbsent(template.key(), key -> {
            var mc = Minecraft.getInstance();
            var override = ResourceLocation.parse(key).withPrefix("textures/icons/").withSuffix(".png");
            if (mc.getResourceManager().getResource(override).isPresent()) return Optional.of(override);
            var location = MODELS.get(key);
            BakedModel model;
            if (location != null) {
                model = mc.getModelManager().getModel(location);
            } else if (key.startsWith("minecraft:")) {
                var stack = new ItemStack(BuiltInRegistries.ITEM.get(ResourceLocation.parse(key)));
                if (stack.isEmpty()) return Optional.empty();
                model = mc.getItemRenderer().getModel(stack, null, null, 0);
                if (model.isCustomRenderer()) return Optional.empty();
            } else return Optional.empty();
            if (model == mc.getModelManager().getMissingModel()) return Optional.empty();
            graphics.flush();
            var id = render(mc, model);
            GENERATED.add(id);
            return Optional.of(id);
        });
    }

    private static ResourceLocation render(Minecraft mc, BakedModel model) {
        var target = new TextureTarget(SIZE, SIZE, true, Minecraft.ON_OSX);
        try {
            target.setClearColor(0, 0, 0, 0);
            target.clear(Minecraft.ON_OSX);
            target.bindWrite(true);
            var pose = new PoseStack();
            float w = mc.getWindow().getGuiScaledWidth(), h = mc.getWindow().getGuiScaledHeight();
            pose.translate(w / 2, h / 2, 200);
            pose.scale(w, -h, 128);
            var buffers = mc.renderBuffers().bufferSource();
            RenderSystem.enableDepthTest();
            Lighting.setupForFlatItems();
            mc.getItemRenderer().render(new ItemStack(Items.PAPER), ItemDisplayContext.GUI, false, pose,
                    buffers, 15728880, OverlayTexture.NO_OVERLAY, model);
            buffers.endBatch();
            var image = new NativeImage(SIZE, SIZE, false);
            RenderSystem.bindTexture(target.getColorTextureId());
            image.downloadTexture(0, false);
            image.flipY();
            // Lift shadow detail on the dark inventory surface, preserving alpha.
            image.applyToAllPixels(c -> (c & 0xff000000) | light(c >> 16) << 16 | light(c >> 8) << 8 | light(c));
            return mc.getTextureManager().register("mceft_stash", new DynamicTexture(image));
        } finally {
            Lighting.setupFor3DItems();
            target.destroyBuffers();
            mc.getMainRenderTarget().bindWrite(true);
        }
    }

    private static int light(int channel) { return Math.min(255, (channel & 255) * 7 / 4); }

    static void draw(GuiGraphics g, ItemTemplate template, int x, int y, int size) {
        var icon = CACHE.getOrDefault(template.key(), Optional.empty());
        if (icon.isEmpty()) {
            var mark = switch (template.key()) {
                case "mceft:field_compass" -> GearDrawing.Mark.COMPASS;
                case "mceft:depot_plan", "mceft:yard_plan" -> GearDrawing.Mark.PLAN;
                default -> null;
            };
            if (mark != null) {
                GearArt.mark(g,mark,x,y,size,size);
                return;
            }
            g.renderOutline(x + size / 4, y + size / 4, size / 2, size / 2, 0xff7e918d);
            return;
        }
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        g.blit(icon.get(), x, y, size, size, 0f, 0f, SIZE, SIZE, SIZE, SIZE);
        RenderSystem.disableBlend();
    }

    private StashIcons() {}
}
