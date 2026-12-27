package io.github.nanamimanatsu.depot.mixin;

import io.github.nanamimanatsu.depot.DepotControls;
import io.github.nanamimanatsu.depot.DepotBag;
import io.github.nanamimanatsu.mceft.DepotBridge;
import io.github.nanamimanatsu.mceft.storage.StashService;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(targets = "io.github.nanamimanatsu.mceft.StashScreen", remap = false)
abstract class BagMixin implements DepotBag {
    @Shadow private StashService.View last;
    @Shadow private StashService.Entry hovered;
    @Shadow private StashService.Entry quickClick;
    @Shadow protected abstract StashService.Entry at(int x, int y);

    @Override
    public StashService.Entry depot$target(int x, int y) {
        if (hovered == null || quickClick != null || DepotBridge.waiting() || last != DepotBridge.view()) return null;
        return hovered == at(x, y) ? hovered : null;
    }

    // Keep widget cleanup. This directly opened bag does not own the underlying map session.
    @Inject(method = "removed", at = @At(value = "INVOKE",
            target = "Lio/github/nanamimanatsu/mceft/StashInbox;clear()V"), cancellable = true)
    private void depot$keepSession(CallbackInfo ci) {
        if (DepotControls.retainBag(this)) ci.cancel();
    }
}
