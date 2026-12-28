package io.github.nanamimanatsu.fieldprobe.mixin;

import io.github.nanamimanatsu.fieldprobe.PlayerBoundary;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.PlayerEnderChestContainer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** Limit only the real ender inventory of an active controller, including wrappers cached before entry. */
@Mixin(PlayerEnderChestContainer.class)
abstract class FieldEnderMixin extends SimpleContainer {
    private FieldEnderMixin() { super(27); }

    @Unique
    private boolean mceftFields$guarded() {
        return PlayerBoundary.guarded((PlayerEnderChestContainer) (Object) this);
    }

    @Override public boolean canPlaceItem(int slot, ItemStack stack) {
        return !mceftFields$guarded() && super.canPlaceItem(slot, stack);
    }

    @Override public boolean canAddItem(ItemStack stack) {
        return !mceftFields$guarded() && super.canAddItem(stack);
    }

    @Override public ItemStack addItem(ItemStack stack) {
        return mceftFields$guarded() ? stack : super.addItem(stack);
    }

    @Override public void setItem(int slot, ItemStack stack) {
        if (!mceftFields$guarded()) super.setItem(slot, stack);
    }
}
