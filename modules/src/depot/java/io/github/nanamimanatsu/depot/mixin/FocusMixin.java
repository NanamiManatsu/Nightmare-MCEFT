package io.github.nanamimanatsu.depot.mixin;

import io.github.nanamimanatsu.depot.DepotControls;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class FocusMixin {
    @Inject(method = "setWindowActive", at = @At("HEAD"))
    private void depot$focus(boolean active, CallbackInfo ci) {
        DepotControls.windowFocus(active);
    }
}
