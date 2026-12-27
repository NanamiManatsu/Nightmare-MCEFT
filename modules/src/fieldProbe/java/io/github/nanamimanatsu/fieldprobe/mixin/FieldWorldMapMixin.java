package io.github.nanamimanatsu.fieldprobe.mixin;

import io.github.nanamimanatsu.fieldprobe.FieldNavigation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "xaero.map.MapProcessor", remap = false)
abstract class FieldWorldMapMixin {
    // Do not publish the camera level/position to the background writer. Allow queued host work,
    // level-unload and session cleanup to finish, including normal map saves.
    @Inject(method = "setMainValues", at = @At("HEAD"), cancellable = true)
    private void field$camera(CallbackInfo ci) {
        if (FieldNavigation.Channel.MAP.pause()) ci.cancel();
    }
}
