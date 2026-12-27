package io.github.nanamimanatsu.fieldprobe.mixin;

import io.github.nanamimanatsu.fieldprobe.FieldNavigation;
import io.github.nanamimanatsu.fieldprobe.EditorExercise.Feed;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Pseudo
@Mixin(targets = "fi.dy.masa.malilib.event.InputEventHandler", remap = false)
abstract class EditorFeedMixin {
    // Decline handling here, not at MouseHandler: vanilla must still forward clicks to the open screen.
    @Inject(method = {"onKeyInput", "onMouseClick", "onMouseScroll"}, at = @At("HEAD"), cancellable = true)
    private void field$decline(CallbackInfoReturnable<Boolean> ci) {
        if (FieldNavigation.inField()) ci.setReturnValue(false);
    }

    // Count only the original returns, independently of how many events came through MouseHandler.
    @Inject(method = "onKeyInput", at = @At("RETURN"))
    private void field$key(CallbackInfoReturnable<Boolean> ci) { Feed.KEY.delivered(); }

    @Inject(method = "onMouseScroll", at = @At("RETURN"))
    private void field$wheel(CallbackInfoReturnable<Boolean> ci) { Feed.WHEEL.delivered(); }

    @Inject(method = "onMouseClick", at = @At("RETURN"))
    private void field$click(CallbackInfoReturnable<Boolean> ci) { Feed.CLICK.delivered(); }
}
