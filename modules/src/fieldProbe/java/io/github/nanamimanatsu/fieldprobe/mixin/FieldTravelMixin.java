package io.github.nanamimanatsu.fieldprobe.mixin;

import io.github.nanamimanatsu.fieldprobe.FieldPilot;
import io.github.nanamimanatsu.mceft.StepRouting;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;

import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Player.class)
abstract class FieldTravelMixin implements StepRouting.Isolated {
    @Override public boolean mceft$isolatedSteps() {
        return FieldPilot.ownsSteps((Player) (Object) this);
    }

    @Inject(method = "travel", at = @At("HEAD"), cancellable = true)
    private void field$travel(Vec3 input, CallbackInfo ci) {
        if (FieldPilot.drives((Player) (Object) this)) ci.cancel();
    }
}
