package io.github.nanamimanatsu.fieldprobe.mixin;

import io.github.nanamimanatsu.fieldprobe.FieldHud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.majomagic.client.MajoHud", remap = false)
abstract class FieldMagicHudMixin {
    @Inject(method = "onRender", at = @At("HEAD"), cancellable = true)
    private static void field$hide(CallbackInfo ci) {
        if (FieldHud.MAGIC.pause()) ci.cancel();
    }

    @Inject(method = "update", at = @At("RETURN"))
    private static void field$received(@Coerce Object payload, CallbackInfo ci) {
        FieldHud.MAGIC.identity(payload);
    }

    @Inject(method = "clear", at = @At("RETURN"))
    private static void field$cleared(CallbackInfo ci) {
        FieldHud.MAGIC.identity(null);
    }

    // Observe the call that actually draws the label. An idle trial can have zero labels.
    @Inject(method = "onRender", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphics;drawCenteredString(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;III)V"))
    private static void field$label(CallbackInfo ci) {
        FieldHud.MAGIC.label();
    }
}
