package io.github.nanamimanatsu.depot.mixin;

import io.github.nanamimanatsu.depot.DepotControls;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LocalPlayer.class)
abstract class LocalPlayerMixin {
    @Inject(method = "sendPosition", at = @At("HEAD"), cancellable = true)
    private void depot$authoritative(CallbackInfo ci) {
        if (DepotControls.owns((LocalPlayer) (Object) this)) ci.cancel();
    }
}
