package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.Vec3;
import net.neoforged.fml.ModList;

import java.util.List;
import java.util.Set;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.check;

/** The distribution's server jars are optional and never become compile or release dependencies. */
final class HostExtension {
    private static final String IDS = System.getProperty("mceft.field.host", "");
    static final boolean ENABLED = !IDS.isEmpty();
    static final int TOOL = 11, BOX = 23, FOOD = 19;
    private static final ResourceKey<Level> PAST = ResourceKey.create(Registries.DIMENSION,
            ResourceLocation.parse("pastdimension:past"));

    private HostExtension() {}

    static void loaded(MinecraftServer server) {
        var expected = Set.of(IDS.split(","));
        check(expected.size() == 12 && expected.stream().allMatch(ModList.get()::isLoaded)
                && server.getLevel(PAST) != null, "missing third-party dependencies");
        LogUtils.getLogger().info("C28 loaded {} server mods and pastdimension:past", expected.size());
    }

    private static ItemStack stack(String id, int count) {
        var item = BuiltInRegistries.ITEM.getOptional(ResourceLocation.parse(id)).orElseThrow();
        var stack = new ItemStack(item, count);
        check(!stack.isEmpty() && count <= stack.getMaxStackSize(), "invalid host item");
        return stack;
    }

    private static ItemStack tool(int n) {
        var knife = stack("farmersdelight:iron_knife", 1);
        knife.set(DataComponents.CUSTOM_NAME, Component.literal("Tool" + n));
        knife.setDamageValue(12 + n);
        check(knife.isDamageableItem() && knife.getDamageValue() == 12 + n, "invalid tool component");
        return knife;
    }

    private static ItemStack box(int n) {
        var container = new ItemStack(Items.SHULKER_BOX);
        container.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(
                stack("mcwfurnitures:acacia_chair", n), ItemStack.EMPTY, stack("majotrial:trial_trigger", 1))));
        return container;
    }

    static ItemStack food(int n) { return stack("rusticdelight:baked_potato_slices", 5 + n); }

    static void seed(ServerPlayer p, int n) {
        p.getInventory().setItem(TOOL, tool(n));
        p.getInventory().setItem(BOX, box(n));
        p.getEnderChestInventory().setItem(FOOD, food(n));
    }

    static void home(ServerPlayer p, int n) {
        check(ItemStack.matches(p.getInventory().getItem(TOOL), tool(n))
                && ItemStack.matches(p.getInventory().getItem(BOX), box(n))
                && ItemStack.matches(p.getEnderChestInventory().getItem(FOOD), food(n)), "host component changed");
        for (int i = 0; i < p.getEnderChestInventory().getContainerSize(); i++) {
            if (i != 4 && i != FOOD) check(p.getEnderChestInventory().getItem(i).isEmpty(), "extra ender item");
        }
    }

    static void saved(MinecraftServer server, CompoundTag data, int n) {
        match(server, data, "Inventory", TOOL, tool(n));
        match(server, data, "Inventory", BOX, box(n));
        match(server, data, "EnderItems", FOOD, food(n));
    }

    private static void match(MinecraftServer server, CompoundTag data, String list, int slot, ItemStack expected) {
        var entries = data.getList(list, 10);
        for (int i = 0; i < entries.size(); i++) {
            var tag = entries.getCompound(i);
            if (tag.getInt("Slot") == slot) {
                var value = ItemStack.parse(server.registryAccess(), tag).orElseThrow();
                check(ItemStack.matches(value, expected), "saved item changed");
                return;
            }
        }
        throw new IllegalStateException("missing mod item in slot " + slot);
    }

    static void allowed(ServerPlayer p) {
        var home = p.serverLevel();
        var point = p.position();
        float yaw = p.getYRot(), pitch = p.getXRot();
        var dest = p.server.getLevel(PAST);
        check(home == p.server.overworld() && !PlayerBoundary.inside(p) && dest != null, "wrong host player");
        p.teleportTo(dest, 0.5, 100, 0.5, yaw, pitch);
        check(p.serverLevel() == dest, "host could not visit past");
        p.teleportTo(home, point.x, point.y, point.z, yaw, pitch);
        check(p.serverLevel() == home && p.position().distanceToSqr(point) < 1e-6, "host could not return");
        LogUtils.getLogger().info("C28 host round trip to past succeeded");
    }

    static void blocked(ServerPlayer p) {
        var site = p.serverLevel();
        var at = p.position();
        var dest = p.server.getLevel(PAST);
        p.teleportTo(dest, 0.5, 80, 0.5, 0, 0);
        check(p.serverLevel() == site && !p.teleportTo(dest, 0.5, 80, 0.5, Set.of(), 0, 0)
                && p.serverLevel() == site && p.position().equals(at), "unexpected visit to past");
        var request = new DimensionTransition(dest, new Vec3(0.5, 80, 0.5), Vec3.ZERO,
                0, 0, DimensionTransition.DO_NOTHING);
        check(p.changeDimension(request) == null && p.serverLevel() == site
                && p.position().equals(at), "unexpected dimension transition");
        var item = food(1);
        var drop = new ItemEntity(site, p.getX(), p.getY(), p.getZ(), item.copy());
        drop.setNoPickUpDelay();
        drop.playerTouch(p);
        check(ItemStack.matches(drop.getItem(), item) && p.getInventory().isEmpty(), "mod pickup in raid");
        LogUtils.getLogger().info("C28 rejected pickup and three travel requests");
    }
}
