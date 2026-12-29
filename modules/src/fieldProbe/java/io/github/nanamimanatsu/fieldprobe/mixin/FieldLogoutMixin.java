package io.github.nanamimanatsu.fieldprobe.mixin;

import com.llamalad7.mixinextras.sugar.Local;
import io.github.nanamimanatsu.fieldprobe.PlayerBoundary;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Optional;

@Mixin(PlayerList.class)
abstract class FieldLogoutMixin {
    @Inject(method = "placeNewPlayer", cancellable = true, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerPlayer;setServerLevel(Lnet/minecraft/server/level/ServerLevel;)V"))
    private void mceftFields$beforeJoin(Connection connection, ServerPlayer player, CommonListenerCookie cookie,
                                         CallbackInfo ci, @Local Optional<CompoundTag> data) {
        if (data.isEmpty() || PlayerBoundary.authorizeLogin(player, data.get())) return;
        var reason = Component.literal("主世界返回点暂不可用，请稍后重试。");
        connection.send(new ClientboundDisconnectPacket(reason));
        connection.disconnect(reason);
        ci.cancel();
    }

    @Inject(method = "remove", at = @At("RETURN"))
    private void mceftFields$afterSave(ServerPlayer player, CallbackInfo ci) {
        PlayerBoundary.removed(player);
    }
}
