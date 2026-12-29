package io.github.nanamimanatsu.fieldprobe.mixin;

import io.github.nanamimanatsu.fieldprobe.PlayerBoundary;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "com.exm.pastdimension.PastPortalManager", remap = false)
abstract class FieldPastPortalMixin {
    // A rejected teleport is too late to protect the host's remembered coordinates or portal cooldown.
    @Inject(method = {"rememberReturn", "clearReturn", "returnToOverworld"}, at = @At("HEAD"), cancellable = true)
    private static void field$point(ServerPlayer player, CallbackInfo ci) {
        if (PlayerBoundary.inside(player)) ci.cancel();
    }

    @Inject(method = "teleportToPast", at = @At("HEAD"), cancellable = true)
    private static void field$portal(ServerPlayer player, @Coerce Object frame, CallbackInfo ci) {
        if (PlayerBoundary.inside(player)) ci.cancel();
    }

    @Inject(method = "teleportCommand", at = @At("HEAD"), cancellable = true)
    private static void field$command(ServerPlayer player, CallbackInfoReturnable<Boolean> result) {
        if (PlayerBoundary.inside(player)) result.setReturnValue(false);
    }
}
