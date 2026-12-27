package io.github.nanamimanatsu.fieldprobe.mixin;

import io.github.nanamimanatsu.fieldprobe.FieldNavigation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "xaero.common.events.ModClientEvents", remap = false)
abstract class FieldMapOverlayMixin {
    // NeoForge draws the actual HUD independently of the pre/post overlay events.
    @Inject(method = "handleRenderModOverlay", at = @At("HEAD"), cancellable = true)
    private void field$hud(CallbackInfo ci) {
        if (FieldNavigation.Channel.MINI.pause()) ci.cancel();
    }
}
