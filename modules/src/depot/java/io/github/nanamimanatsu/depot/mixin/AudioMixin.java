package io.github.nanamimanatsu.depot.mixin;

import io.github.nanamimanatsu.depot.Depot;
import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "io.github.nanamimanatsu.mceft.AudioPreviewCommands", remap = false)
abstract class AudioMixin {
    @Inject(method = "step", at = @At("RETURN"))
    private static void depot$sample(Surface surface, Gait gait, long sequence, double gain, boolean own,
                                     CallbackInfoReturnable<Boolean> result) {
        if (own) Depot.playback(sequence, result.getReturnValue());
    }
}
