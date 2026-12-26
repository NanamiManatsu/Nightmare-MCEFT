package io.github.nanamimanatsu.mceft.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import io.github.nanamimanatsu.mceft.StepRouting;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(PlayerList.class)
abstract class StepBroadcastMixin {
    @WrapWithCondition(method = "broadcast", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;send(Lnet/minecraft/network/protocol/Packet;)V"))
    private boolean mceft$keepOtherListeners(ServerGamePacketListenerImpl connection, Packet<?> packet) {
        return StepRouting.allow(connection.player, packet);
    }
}
