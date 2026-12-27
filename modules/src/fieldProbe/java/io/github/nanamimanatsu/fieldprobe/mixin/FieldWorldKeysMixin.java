package io.github.nanamimanatsu.fieldprobe.mixin;

import io.github.nanamimanatsu.fieldprobe.FieldNavigation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "xaero.map.events.ClientEvents", remap = false)
abstract class FieldWorldKeysMixin {
    @Inject(method = {"handlePlayerTickStart", "handlePlayerSetSpawnEvent"},
            at = @At("HEAD"), cancellable = true, require = 2)
    private void field$ignore(CallbackInfo ci) {
        if (FieldNavigation.inField()) ci.cancel();
    }
}
