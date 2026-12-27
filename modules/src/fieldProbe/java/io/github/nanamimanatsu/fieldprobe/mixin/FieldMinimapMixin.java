package io.github.nanamimanatsu.fieldprobe.mixin;

import io.github.nanamimanatsu.fieldprobe.FieldNavigation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "xaero.common.events.ClientEvents", remap = false)
abstract class FieldMinimapMixin {
    // In-world waypoint projection is independent of the minimap HUD.
    @Inject(method = "handleRenderGameOverlayEventPre", at = @At("HEAD"), cancellable = true)
    private void field$markers(CallbackInfo ci) {
        if (FieldNavigation.Channel.MARKS.pause()) ci.cancel();
    }

    @Inject(method = "handleClientTickStart", at = @At("HEAD"), cancellable = true)
    private void field$radar(CallbackInfo ci) {
        if (FieldNavigation.Channel.RADAR.pause()) ci.cancel();
    }

    @Inject(method = {"handlePlayerTickStart", "handleRenderTickStart", "handlePlayerSetSpawnEvent"},
            at = @At("HEAD"), cancellable = true, require = 3)
    private void field$stopSampling(CallbackInfo ci) {
        if (FieldNavigation.inField()) ci.cancel();
    }
}
