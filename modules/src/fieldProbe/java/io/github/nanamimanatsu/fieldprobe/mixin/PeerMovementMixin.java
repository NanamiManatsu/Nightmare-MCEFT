package io.github.nanamimanatsu.fieldprobe.mixin;

import io.github.nanamimanatsu.fieldprobe.FieldPilot;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The active pilot has its own intent channel. Vanilla still completes dimension and teleport handshakes. */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class PeerMovementMixin {
    @Shadow public ServerPlayer player;

    @Inject(method = "handleMovePlayer", at = @At("HEAD"), cancellable = true)
    private void field$movement(CallbackInfo ci) {
        if (player.server.isSameThread() && FieldPilot.drives(player)) ci.cancel();
    }
}
