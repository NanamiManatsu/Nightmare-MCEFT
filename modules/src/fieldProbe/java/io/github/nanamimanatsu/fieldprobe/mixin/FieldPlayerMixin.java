package io.github.nanamimanatsu.fieldprobe.mixin;

import io.github.nanamimanatsu.fieldprobe.PlayerBoundary;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.RelativeMovement;

import java.util.OptionalInt;
import java.util.Set;

@Mixin(ServerPlayer.class)
abstract class FieldPlayerMixin {
    @Inject(method = "teleportTo(DDD)V", at = @At("HEAD"), cancellable = true)
    private void mceftFields$noRecall(CallbackInfo ci) {
        var player = (ServerPlayer) (Object) this;
        if (PlayerBoundary.blocked(player, player.level().dimension())) ci.cancel();
    }

    @Inject(method = "drop(Lnet/minecraft/world/item/ItemStack;ZZ)Lnet/minecraft/world/entity/item/ItemEntity;",
            at = @At("HEAD"), cancellable = true)
    private void mceftFields$noDrop(CallbackInfoReturnable<net.minecraft.world.entity.item.ItemEntity> result) {
        if (PlayerBoundary.inside((ServerPlayer) (Object) this)) result.setReturnValue(null);
    }

    @Inject(method = "openMenu(Lnet/minecraft/world/MenuProvider;Ljava/util/function/Consumer;)Ljava/util/OptionalInt;",
            at = @At("HEAD"), cancellable = true)
    private void mceftFields$menu(CallbackInfoReturnable<OptionalInt> result) {
        if (PlayerBoundary.inside((ServerPlayer) (Object) this)) result.setReturnValue(OptionalInt.empty());
    }

    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDFF)V",
            at = @At("HEAD"), cancellable = true)
    private void mceftFields$travel(ServerLevel target, double x, double y, double z, float yaw, float pitch,
                                    CallbackInfo result) {
        if (PlayerBoundary.blocked((ServerPlayer) (Object) this, target.dimension())) result.cancel();
    }

    @Inject(method = "teleportTo(Lnet/minecraft/server/level/ServerLevel;DDDLjava/util/Set;FF)Z",
            at = @At("HEAD"), cancellable = true)
    private void mceftFields$command(ServerLevel target, double x, double y, double z, Set<RelativeMovement> relative,
                                     float yaw, float pitch, CallbackInfoReturnable<Boolean> result) {
        if (PlayerBoundary.blocked((ServerPlayer) (Object) this, target.dimension())) result.setReturnValue(false);
    }
}
