package io.github.nanamimanatsu.mceft.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.nanamimanatsu.mceft.StepRouting;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(LivingEntity.class)
abstract class LandingMixin {
    @WrapMethod(method = "playBlockFallSound")
    private void mceft$landing(Operation<Void> original) {
        if ((Object) this instanceof Player player) StepRouting.vanillaContact(player, () -> original.call());
        else original.call();
    }
}
