package io.github.nanamimanatsu.fieldprobe.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.nanamimanatsu.fieldprobe.FieldInput;
import io.github.nanamimanatsu.fieldprobe.ManualClient;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = MouseHandler.class, priority = 1250)
abstract class FieldMouseMixin {
    @WrapOperation(method = "turnPlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
    private void field$turn(LocalPlayer player, double x, double y, Operation<Void> original) {
        if (!ManualClient.turn(player, x, y)) original.call(player, x, y);
    }

    @Inject(method = "onPress", at = @At("HEAD"), cancellable = true)
    private void field$press(long window, int button, int action, int mods, CallbackInfo callback) {
        if (FieldInput.mouse(window, button, action)) callback.cancel();
    }

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void field$scroll(long window, double x, double y, CallbackInfo callback) {
        if (FieldInput.wheel(window, y)) callback.cancel();
    }
}
