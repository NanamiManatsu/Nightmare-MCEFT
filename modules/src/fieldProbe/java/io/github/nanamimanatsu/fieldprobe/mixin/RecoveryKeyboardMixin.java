package io.github.nanamimanatsu.fieldprobe.mixin;

import io.github.nanamimanatsu.fieldprobe.RecoveryClient;
import io.github.nanamimanatsu.fieldprobe.FieldInput;
import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = KeyboardHandler.class, priority = 1250)
abstract class RecoveryKeyboardMixin {
    @Inject(method = "keyPress", at = @At("HEAD"), cancellable = true)
    private void field$key(long window, int key, int scan, int action, int mods, CallbackInfo callback) {
        if (FieldInput.keyboard(window, key, action) || RecoveryClient.key(window, key, action)) callback.cancel();
    }
}
