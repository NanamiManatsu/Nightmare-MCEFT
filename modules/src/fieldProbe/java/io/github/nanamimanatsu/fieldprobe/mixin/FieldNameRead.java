package io.github.nanamimanatsu.fieldprobe.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import io.github.nanamimanatsu.fieldprobe.FieldNames;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EntityRenderer.class)
abstract class FieldNameRead {
    @Inject(method = "renderNameTag", at = @At("HEAD"))
    private void field$label(Entity player, Component label, PoseStack stack, MultiBufferSource source,
                             int light, float delta, CallbackInfo ci) {
        FieldNames.drawing(player);
    }
}
