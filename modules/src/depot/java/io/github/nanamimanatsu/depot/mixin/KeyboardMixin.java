package io.github.nanamimanatsu.depot.mixin;

import io.github.nanamimanatsu.depot.DepotControls;
import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyboardHandler.class)
abstract class KeyboardMixin {
    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void depot$key(long window, int key, int scan, int action, int mods, CallbackInfo ci) {
        if (DepotControls.key(window, key, action)) ci.cancel();
    }
}
