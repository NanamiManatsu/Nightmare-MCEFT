package io.github.nanamimanatsu.packprobe.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.nanamimanatsu.packprobe.StashMouse;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(InputConstants.class)
abstract class ModifierSample {
    @Inject(method = "isKeyDown", at = @At("HEAD"), cancellable = true)
    private static void sample(long window, int code, CallbackInfoReturnable<Boolean> result) {
        if (StashMouse.sampled(window, code)) result.setReturnValue(true);
    }
}
