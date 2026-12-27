package io.github.nanamimanatsu.fieldprobe.mixin;

import io.github.nanamimanatsu.fieldprobe.PlayerBoundary;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(PlayerList.class)
abstract class FieldLogoutMixin {
    @Inject(method = "remove", at = @At("RETURN"))
    private void mceftFields$afterSave(ServerPlayer player, CallbackInfo ci) {
        PlayerBoundary.removed(player);
    }
}
