package io.github.nanamimanatsu.fieldprobe.mixin;

import io.github.nanamimanatsu.fieldprobe.PlayerBoundary;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.world.entity.player.Inventory;

@Mixin(Inventory.class)
abstract class FieldInventoryMixin {
    @Inject(method = "setItem", at = @At("HEAD"), cancellable = true)
    private void mceftFields$noNativeSlots(CallbackInfo ci) {
        if (PlayerBoundary.inside(((Inventory) (Object) this).player)) ci.cancel();
    }

    @Inject(method = "add(ILnet/minecraft/world/item/ItemStack;)Z", at = @At("HEAD"), cancellable = true)
    private void mceftFields$noNativeDeposits(CallbackInfoReturnable<Boolean> result) {
        if (PlayerBoundary.inside(((Inventory) (Object) this).player)) result.setReturnValue(false);
    }
}
