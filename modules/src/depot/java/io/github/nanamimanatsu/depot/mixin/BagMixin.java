package io.github.nanamimanatsu.depot.mixin;

import io.github.nanamimanatsu.depot.DepotControls;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "io.github.nanamimanatsu.mceft.StashScreen", remap = false)
abstract class BagMixin {
    // Keep widget cleanup. This directly opened bag does not own the underlying map session.
    @Inject(method = "removed", at = @At(value = "INVOKE",
            target = "Lio/github/nanamimanatsu/mceft/StashInbox;clear()V"), cancellable = true)
    private void depot$keepSession(CallbackInfo ci) {
        if (DepotControls.retainBag(this)) ci.cancel();
    }
}
