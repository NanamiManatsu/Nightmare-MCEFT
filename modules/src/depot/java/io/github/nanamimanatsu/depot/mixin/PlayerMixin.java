package io.github.nanamimanatsu.depot.mixin;

import io.github.nanamimanatsu.depot.DepotControls;
import io.github.nanamimanatsu.depot.DepotServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Player.class)
abstract class PlayerMixin {
    @Inject(method = "travel", at = @At("HEAD"), cancellable = true)
    private void depot$travel(Vec3 input, CallbackInfo ci) {
        Player player = (Player) (Object) this;
        if (player instanceof ServerPlayer server ? DepotServer.drives(server) : DepotControls.travel(player)) {
            ci.cancel();
        }
    }
}
