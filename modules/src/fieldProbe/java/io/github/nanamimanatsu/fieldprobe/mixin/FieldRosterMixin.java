package io.github.nanamimanatsu.fieldprobe.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.nanamimanatsu.fieldprobe.FieldRoster;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Per-connection, development server only. A normal mod installation has no player-list override. */
@Mixin(ServerCommonPacketListenerImpl.class)
abstract class FieldRosterMixin {
    @Unique private final FieldRoster mceftFields$roster = new FieldRoster();

    @WrapMethod(method = "send(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketSendListener;)V")
    private void mceftFields$scopeList(Packet<?> packet, PacketSendListener after, Operation<Void> send) {
        if ((Object) this instanceof ServerGamePacketListenerImpl game) {
            packet = mceftFields$roster.visible(game.player, packet);
            if (packet == null) {
                if (after != null) after.onSuccess();
                return;
            }
        }
        send.call(packet, after);
    }
}
