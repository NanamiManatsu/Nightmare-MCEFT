package io.github.nanamimanatsu.depot.mixin;

import io.github.nanamimanatsu.depot.DepotControls;
import io.github.nanamimanatsu.depot.DepotWheel;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MouseHandler.class)
abstract class MouseMixin implements DepotWheel {
    @Redirect(method = "turnPlayer", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/player/LocalPlayer;turn(DD)V"))
    private void depot$turn(LocalPlayer player, double x, double y) {
        DepotControls.turn(player, x, y);
    }

    @Override
    @Invoker("onMove")
    public abstract void depot$move(long window, double x, double y);

    @Override
    @Invoker("onPress")
    public abstract void depot$button(long window, int button, int action, int mods);

    @Inject(method = "onPress", at = @At("HEAD"), cancellable = true)
    private void depot$buttonEvent(long window, int button, int action, int mods, CallbackInfo ci) {
        if (DepotControls.button(window, button, action)) ci.cancel();
    }

    @Override
    @Invoker("onScroll")
    public abstract void depot$wheel(long window, double horizontal, double vertical);

    @Inject(method = "onScroll", at = @At("HEAD"), cancellable = true)
    private void depot$scroll(long window, double horizontal, double vertical, CallbackInfo ci) {
        if (DepotControls.scroll(window, vertical)) ci.cancel();
    }
}
