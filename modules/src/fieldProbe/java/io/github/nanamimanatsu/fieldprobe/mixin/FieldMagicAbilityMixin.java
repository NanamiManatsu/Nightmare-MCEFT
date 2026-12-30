package io.github.nanamimanatsu.fieldprobe.mixin;

import io.github.nanamimanatsu.fieldprobe.PlayerBoundary;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.majomagic.ability.AbilityHandler", remap = false)
abstract class FieldMagicAbilityMixin {
    @Inject(method = {"onMagicKey", "onAcceptKey", "refreshFlight"}, at = @At("HEAD"), cancellable = true)
    private static void field$input(ServerPlayer player, CallbackInfo ci) {
        if (PlayerBoundary.inside(player)) ci.cancel();
    }

    @Inject(method = "onSetName", at = @At("HEAD"), cancellable = true)
    private static void field$name(ServerPlayer player, String name, CallbackInfo ci) {
        if (PlayerBoundary.inside(player)) ci.cancel();
    }

    @Inject(method = "onChatSpell", at = @At("HEAD"), cancellable = true)
    private static void field$spell(ServerPlayer player, String message, CallbackInfoReturnable<Boolean> result) {
        if (PlayerBoundary.inside(player)) result.setReturnValue(false);
    }

    @Inject(method = "swap", at = @At("HEAD"), cancellable = true)
    private static void field$swap(ServerPlayer first, ServerPlayer second, CallbackInfo ci) {
        if (PlayerBoundary.inside(first) || PlayerBoundary.inside(second)) ci.cancel();
    }
}
