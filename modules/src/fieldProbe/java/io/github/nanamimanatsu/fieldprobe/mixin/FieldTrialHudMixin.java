package io.github.nanamimanatsu.fieldprobe.mixin;

import io.github.nanamimanatsu.fieldprobe.FieldHud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.majotrial.client.TrialHud", remap = false)
abstract class FieldTrialHudMixin {
    @Inject(method = "onRender", at = @At("HEAD"), cancellable = true)
    private static void field$hide(CallbackInfo ci) {
        if (FieldHud.TRIAL.pause()) ci.cancel();
    }

    // Observe the call that actually draws the label. An idle trial can have zero labels.
    @Inject(method = "onRender", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphics;drawCenteredString(Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;III)V"))
    private static void field$label(CallbackInfo ci) {
        FieldHud.TRIAL.label();
    }
}
