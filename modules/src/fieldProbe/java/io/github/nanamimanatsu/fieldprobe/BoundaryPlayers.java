package io.github.nanamimanatsu.fieldprobe;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.util.Set;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.check;
import static io.github.nanamimanatsu.fieldprobe.TrialTeams.id;

/** Only generated accounts. Score is the host's 100-coin stand-in. */
record BoundaryPlayers(MinecraftServer server) {
    private static final SimpleMenuProvider CHEST = new SimpleMenuProvider(
            (n, inv, player) -> ChestMenu.threeRows(n, inv), Component.literal("Trial chest"));

    ProbePlayer login(int n) {
        var client = new ProbePlayer(server, new GameProfile(id(n), "Host" + n));
        check(client.first(ClientboundLoginPacket.class).commonPlayerSpawnInfo().dimension() == Level.OVERWORLD,
                "unsafe login dimension");
        return client;
    }

    void seed(ServerPlayer player, int n) { seed(player, n, id(n)); }

    void seed(ServerPlayer player, int n, java.util.UUID expected) {
        player.teleportTo(server.overworld(), n - 1.5, 80, 0.5, 30 * n, 0);
        check(player.getInventory().isEmpty(), "host already initialized");
        var nativeItem = new ItemStack(Items.DIAMOND, 10 + n);
        nativeItem.set(DataComponents.CUSTOM_NAME, Component.literal("Host" + n));
        player.getInventory().selected = 2;
        player.getInventory().setItem(2, nativeItem);
        player.getInventory().setItem(38, new ItemStack(Items.LEATHER_CHESTPLATE));
        player.getInventory().setItem(40, new ItemStack(Items.BOOK));
        player.getEnderChestInventory().setItem(4, new ItemStack(Items.HONEYCOMB, 6 + n));
        if (HostExtension.ENABLED) HostExtension.seed(player, n);
        player.giveExperiencePoints(30 + n);
        player.setScore(100);
        player.setHealth(12 + n);
        player.getFoodData().setFoodLevel(10 + n);
        player.getFoodData().setSaturation(2.5f);
        player.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, 6000 + n, 0, false, false));
        checkHome(player, n, false, n - 1.5, expected);
    }

    static void home(ServerPlayer p, int n, boolean later) {
        checkHome(p, n, later, n - 1.5, id(n));
    }

    static void atFallback(ServerPlayer p) {
        checkHome(p, 3, false, 0.5, id(3));
    }

    static void checkHome(ServerPlayer p, int n, boolean later, double x, java.util.UUID expected) {
        check(p.getUUID().equals(expected) && !PlayerBoundary.inside(p) && p.serverLevel() == p.server.overworld()
                && p.gameMode.getGameModeForPlayer() == GameType.SURVIVAL && p.distanceToSqr(x, 80, 0.5) < 1e-5
                && Math.abs(p.getYRot() - 30 * n) < 1e-3, "host identity, location or angle at " + p.position()
                        + ", yaw=" + p.getYRot() + " expected=" + (30 * n));
        var hand = p.getMainHandItem();
        check(p.getInventory().selected == 2 && hand.is(Items.DIAMOND) && hand.getCount() == 10 + n
                && hand.getHoverName().getString().equals("Host" + n)
                && p.getInventory().getItem(38).is(Items.LEATHER_CHESTPLATE) && p.getOffhandItem().is(Items.BOOK),
                "native inventory changed");
        if (HostExtension.ENABLED) HostExtension.home(p, n);
        for (int i = 0; i < p.getInventory().getContainerSize(); i++) {
            if (HostExtension.ENABLED && (i == HostExtension.TOOL || i == HostExtension.BOX)) continue;
            if (i == 2 || i == 38 || i == 40) continue;
            var stack = p.getInventory().getItem(i);
            check(later && i == 9 ? stack.is(Items.APPLE) && stack.getCount() == 2 : stack.isEmpty(), "unexpected item");
        }
        var stored = p.getEnderChestInventory().getItem(4);
        check(stored.is(Items.HONEYCOMB) && stored.getCount() == 6 + n, "ender items");
        // During C33 only the player remaining at home runs 20 ticks of the host's saturation aura.
        float saturation = HostEffects.ENABLED && HostEffects.auraApplied(p, n) ? 2.52f : 2.5f;
        check(p.getScore() == 100 && p.totalExperience == 30 + n && p.getHealth() == 12 + n
                && p.getFoodData().getFoodLevel() == 10 + n && p.getFoodData().getSaturationLevel() == saturation
                && p.hasEffect(MobEffects.NIGHT_VISION), "host vitals, score or XP");
    }

    static void allowed(ServerPlayer p, TrialGround site) {
        var slot = new ItemStack(Items.BREAD);
        check(p.getInventory().add(slot) && slot.isEmpty(), "native insert denied");
        int index = p.getInventory().findSlotMatchingItem(new ItemStack(Items.BREAD));
        check(index >= 0 && p.getInventory().removeItem(index, 1).is(Items.BREAD), "native remove denied");
        check(p.openMenu(CHEST).isPresent(), "native menu denied");
        p.closeContainer();
        p.teleportTo(site.level, 7.5, 64, 7.5, 0, 0);
        check(p.serverLevel() == p.server.overworld(), "host entered a running raid");
    }

    static void blocked(ServerPlayer p, TrialGround site) { blocked(p, site, 20); }

    static void blocked(ServerPlayer p, TrialGround site, int health) {
        check(PlayerBoundary.inside(p) && p.serverLevel() == site.level && p.getInventory().isEmpty()
                && p.getEnderChestInventory().isEmpty() && p.getScore() == 0 && p.totalExperience == 0 && p.getHealth() == health
                && p.getActiveEffects().isEmpty() && p.getFoodData().getFoodLevel() == 20, "host assets visible in raid");
        if (HostExtension.ENABLED) HostExtension.blocked(p);
        var item = new ItemStack(Items.EMERALD);
        check(!p.getInventory().add(item) && item.getCount() == 1, "native inventory accepted deposit");
        p.getInventory().setItem(4, item);
        check(p.getInventory().isEmpty() && p.drop(item, true, true) == null, "native slot or throw");
        var at = p.position();
        p.teleportTo(7.5, 65, 6.5);
        check(at.equals(p.position()), "unapproved same-world travel");
        var drop = new ItemEntity(site.level, p.getX(), p.getY(), p.getZ(), new ItemStack(Items.BREAD));
        drop.setNoPickUpDelay();
        drop.playerTouch(p);
        check(drop.getItem().getCount() == 1 && p.getInventory().isEmpty() && !p.drop(false), "pickup or drop");
        check(p.openMenu(CHEST).isEmpty() && p.containerMenu == p.inventoryMenu, "opened native container");
        check(!p.hurt(site.level.damageSources().generic(), 30) && p.isAlive(), "native damage killed controller");
        p.teleportTo(p.server.overworld(), 0.5, 80, 0.5, 0, 0);
        check(p.serverLevel() == site.level && !p.teleportTo(p.server.overworld(), 0.5, 80, 0.5, Set.of(), 0, 0),
                "escaped instance");
    }

    CompoundTag saved(int n) throws IOException {
        return saved(n, id(n), false);
    }

    CompoundTag saved(int n, java.util.UUID expected, boolean apples) throws IOException {
        var path = server.getWorldPath(LevelResource.PLAYER_DATA_DIR).resolve(expected + ".dat");
        var data = NbtIo.readCompressed(path, NbtAccounter.unlimitedHeap());
        check(data.getUUID("UUID").equals(expected) && data.getString("Dimension").equals("minecraft:overworld")
                && data.getInt("Score") == 100 && data.getInt("XpTotal") == 30 + n
                && data.getFloat("Health") == 12 + n && data.getInt("foodLevel") == 10 + n
                && data.getList("Inventory", 10).size() == (apples ? 4 : 3) + (HostExtension.ENABLED ? 2 : 0)
                && data.getList("EnderItems", 10).size() == (HostExtension.ENABLED ? 2 : 1)
                && data.getList("active_effects", 10).size() == 1, "host file contaminated");
        if (HostExtension.ENABLED) HostExtension.saved(server, data, n);
        if (apples) {
            var slots = data.getList("Inventory", 10);
            for (int i = 0; i < slots.size(); i++) {
                var item = slots.getCompound(i);
                if (item.getInt("Slot") == 9 && item.getString("id").equals("minecraft:apple")
                        && item.getInt("count") == 2) return data;
            }
            throw new IOException("Uninvolved player's apples lost or moved");
        }
        return data;
    }
}
