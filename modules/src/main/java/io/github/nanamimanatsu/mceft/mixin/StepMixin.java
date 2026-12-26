package io.github.nanamimanatsu.mceft.mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import io.github.nanamimanatsu.mceft.StepRouting;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(Entity.class)
abstract class StepMixin {
    @WrapMethod(method = "walkingStepSound")
    private void mceft$step(BlockPos pos, BlockState floor, Operation<Void> original) {
        if ((Object) this instanceof Player player) StepRouting.vanillaContact(player, () -> original.call(pos, floor));
        else original.call(pos, floor);
    }
}
