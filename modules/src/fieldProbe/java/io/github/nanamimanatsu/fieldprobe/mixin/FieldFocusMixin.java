package io.github.nanamimanatsu.fieldprobe.mixin;


import io.github.nanamimanatsu.fieldprobe.FieldInput;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class FieldFocusMixin {
    @Inject(method = "setWindowActive", at = @At("RETURN"))
    private void field$focus(boolean active, CallbackInfo callback) {
        FieldInput.window(active);
    }
}
