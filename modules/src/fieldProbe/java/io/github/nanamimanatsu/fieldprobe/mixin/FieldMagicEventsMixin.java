package io.github.nanamimanatsu.fieldprobe.mixin;

import io.github.nanamimanatsu.fieldprobe.PlayerBoundary;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Pseudo
@Mixin(targets = "com.majomagic.MajoEvents", remap = false)
abstract class FieldMagicEventsMixin {
    // The host handler also records locations and applies forced input to non-casters.
    @Inject(method = "onPlayerTick", at = @At("HEAD"), cancellable = true)
    private static void field$pause(PlayerTickEvent.Post event, CallbackInfo ci) {
        if (event.getEntity() instanceof ServerPlayer p && PlayerBoundary.inside(p)) ci.cancel();
    }
}
