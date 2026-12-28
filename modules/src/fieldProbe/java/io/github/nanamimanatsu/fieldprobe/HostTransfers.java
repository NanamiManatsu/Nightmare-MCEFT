package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.PlayerEnderChestContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.items.IItemHandler;
import net.neoforged.neoforge.items.wrapper.InvWrapper;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.check;

/** Compare a pre-entry capability with one acquired inside the field. Always account for the remainder. */
record HostTransfers(IItemHandler inventory, InvWrapper chest) {
    static HostTransfers capture(ServerPlayer player) {
        var slots = player.getCapability(Capabilities.ItemHandler.ENTITY);
        check(slots != null && slots.getSlots() == 41, "missing player item handler");
        return new HostTransfers(slots, new InvWrapper(player.getEnderChestInventory()));
    }

    void exercise(boolean inside) {
        var sample = HostExtension.ENABLED ? HostExtension.food(1) : new ItemStack(Items.CARROT, 6);
        boolean main = transfer(inventory, 14, sample, inside);
        boolean offhand = inside ? transfer(inventory, 40, sample, true) : inventory.getStackInSlot(40).is(Items.BOOK);
        boolean armor = transfer(inventory, 36, new ItemStack(Items.IRON_BOOTS), inside);
        boolean ender = transfer(chest, 16, sample, inside);
        check(main && offhand && armor && ender, "host item handler accepted the wrong quantity");
        if (inside) {
            var box = (PlayerEnderChestContainer) chest.getInv();
            check(!box.canAddItem(sample) && ItemStack.matches(box.addItem(sample.copy()), sample), "direct add");
            box.setItem(0, sample.copy());
            check(box.isEmpty(), "direct ender write");
            check(transfer(new InvWrapper(new SimpleContainer(1)), 0, sample, false), "unrelated chest blocked");
        }
        LogUtils.getLogger().info("C28 host transfer checks passed, inside={}", inside);
    }

    private static boolean transfer(IItemHandler slots, int index, ItemStack sample, boolean inside) {
        check(slots.getStackInSlot(index).isEmpty(), "occupied test slot");
        boolean valid = slots.isItemValid(index, sample);
        var preview = slots.insertItem(index, sample.copy(), true);
        check(slots.getStackInSlot(index).isEmpty(), "simulated insert changed storage");
        var left = slots.insertItem(index, sample.copy(), false);
        var stored = slots.getStackInSlot(index).copy();
        var peek = slots.extractItem(index, sample.getCount(), true);
        check(ItemStack.matches(stored, slots.getStackInSlot(index)), "simulated extraction changed storage");
        var taken = slots.extractItem(index, sample.getCount(), false);
        var rejected = inside ? sample : ItemStack.EMPTY;
        var accepted = inside ? ItemStack.EMPTY : sample;
        boolean correct = (valid != inside) && ItemStack.matches(preview, rejected)
                && ItemStack.matches(left, rejected) && ItemStack.matches(stored, accepted)
                && ItemStack.matches(peek, accepted) && ItemStack.matches(taken, accepted)
                && slots.getStackInSlot(index).isEmpty();
        if (!correct) LogUtils.getLogger().error(
                "C28 slot={} inside={} valid={} offered={} previewLeft={} actualLeft={} stored={} taken={}",
                index, inside, valid, sample.getCount(), preview.getCount(), left.getCount(), stored.getCount(), taken.getCount());
        return correct;
    }
}
