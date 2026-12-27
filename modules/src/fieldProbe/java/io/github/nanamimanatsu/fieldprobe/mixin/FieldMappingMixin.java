package io.github.nanamimanatsu.fieldprobe.mixin;


import io.github.nanamimanatsu.fieldprobe.FieldInput;
import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(KeyMapping.class)
abstract class FieldMappingMixin {
    // Cursor recapture polls the keyboard from scratch and would re-latch external bindings.
    @Inject(method = "setAll", at = @At("HEAD"), cancellable = true)
    private static void field$repoll(CallbackInfo callback) {
        if (FieldInput.owns()) callback.cancel();
    }
}
