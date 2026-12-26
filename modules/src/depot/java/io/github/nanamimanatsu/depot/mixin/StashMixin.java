package io.github.nanamimanatsu.depot.mixin;

import io.github.nanamimanatsu.depot.DepotServer;
import io.github.nanamimanatsu.mceft.storage.StashService;
import java.util.UUID;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(StashService.class)
abstract class StashMixin {
    @Inject(method = "handle", at = @At("RETURN"), remap = false)
    private void depot$observe(UUID player, boolean operator, UUID token, long version, String command,
                               CallbackInfoReturnable<StashService.Reply> cir) {
        DepotServer.observe(player, cir.getReturnValue());
    }
}
