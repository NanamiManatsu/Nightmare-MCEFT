package io.github.nanamimanatsu.fieldprobe;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EntityDimensions;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.Set;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.check;

/** Frozen vanilla fields owned by the host. Never re-load a stale full player file or copy MCEFT stacks. */
final class HostState {
    private static final Set<String> KEYS = Set.of(
            "Inventory", "SelectedItemSlot", "EnderItems", "XpP", "XpLevel", "XpTotal", "XpSeed", "Score",
            "foodLevel", "foodTickTimer", "foodSaturationLevel", "foodExhaustionLevel",
            "Health", "AbsorptionAmount", "active_effects", "attributes", "HurtTime", "HurtByTimestamp",
            "DeathTime", "LastDeathLocation", "Air", "Fire", "TicksFrozen", "PortalCooldown",
            "playerGameType", "previousPlayerGameType", "abilities", "Dimension", "Pos", "Rotation", "Motion",
            "OnGround", "FallDistance", "FallFlying", "enteredNetherPosition",
            "SpawnDimension", "SpawnX", "SpawnY", "SpawnZ", "SpawnAngle", "SpawnForced");
    private final CompoundTag host = new CompoundTag();
    private final List<MobEffectInstance> effects;
    private final ServerLevel level;
    private final EntityDimensions standing;
    private final Vec3 point;
    private final float yaw, pitch;
    private boolean restoringEnder;

    boolean restoringEnder() { return restoringEnder; }

    HostState(ServerPlayer player) {
        level = player.serverLevel();
        check(level.dimension() == Level.OVERWORLD && player.gameMode.getGameModeForPlayer() == GameType.SURVIVAL
                && player.isAlive() && !player.isPassenger() && !player.isVehicle() && !player.isSleeping()
                && !player.isUsingItem() && !player.isFallFlying() && !player.isOnFire() && player.hurtTime == 0
                && player.getShoulderEntityLeft().isEmpty() && player.getShoulderEntityRight().isEmpty()
                && player.containerMenu == player.inventoryMenu && player.inventoryMenu.getCarried().isEmpty()
                && player.inventoryMenu.getCraftSlots().isEmpty(), "unsafe host state");
        point = player.position();
        standing = player.getDimensions(Pose.STANDING);
        yaw = player.getYRot();
        pitch = player.getXRot();
        check(safe(point), "unsafe host position");
        var tag = player.saveWithoutId(new CompoundTag());
        for (String k : KEYS) if (tag.contains(k)) host.put(k, tag.get(k).copy());
        effects = player.getActiveEffects().stream().map(MobEffectInstance::new).toList();
    }

    private boolean safe(Vec3 v) {
        var pos = net.minecraft.core.BlockPos.containing(v);
        var box = standing.makeBoundingBox(v);
        var border = level.getWorldBorder();
        return box.minX >= border.getMinX() && box.maxX <= border.getMaxX()
                && box.minZ >= border.getMinZ() && box.maxZ <= border.getMaxZ()
                && box.minY >= level.getMinBuildHeight() && box.maxY <= level.getMaxBuildHeight()
                && level.isEmptyBlock(pos) && level.isEmptyBlock(pos.above())
                && level.getBlockState(pos.below()).isSolidRender(level, pos.below())
                && !level.getBlockCollisions(null, box).iterator().hasNext() && !level.containsAnyLiquid(box);
    }

    // Only the original position and the host's designated waiting point are authorized.
    Vec3 destination() {
        if (safe(point)) return point;
        var waiting = Vec3.atBottomCenterOf(WaitingArea.FEET);
        return safe(waiting) ? waiting : null;
    }

    void preserve(CompoundTag outgoing) {
        var at = destination();
        check(at != null, "no safe login point");
        for (String k : KEYS) {
            if (host.contains(k)) outgoing.put(k, host.get(k).copy());
            else outgoing.remove(k);
        }
        if (!at.equals(point)) WaitingArea.place(outgoing);
    }

    private static void clear(ServerPlayer p) {
        p.getInventory().clearContent();
        p.getEnderChestInventory().clearContent();
        p.removeAllEffects();
        p.setAbsorptionAmount(0);
        p.setDeltaMovement(Vec3.ZERO);
        p.setSprinting(false);
        p.setShiftKeyDown(false);
        p.fallDistance = 0;
        p.clearFire();
        p.setTicksFrozen(0);
        p.setAirSupply(p.getMaxAirSupply());
    }

    static void hide(ServerPlayer player, int health) {
        clear(player);
        player.getInventory().selected = 0;
        player.setScore(0);
        player.experienceLevel = 0;
        player.totalExperience = 0;
        player.experienceProgress = 0;
        var fresh = new CompoundTag();
        new FoodData().addAdditionalSaveData(fresh);
        player.getFoodData().readAdditionalSaveData(fresh);
        player.setHealth(health);
        player.inventoryMenu.broadcastFullState();
    }

    void restore(ServerPlayer p, Vec3 at) {
        check(safe(at), "no authorized host position");
        p.teleportTo(level, at.x, at.y, at.z, yaw, pitch);
        check(p.serverLevel() == level && p.position().distanceToSqr(at) < 1e-6, "return blocked");
        clear(p);
        p.getInventory().load(host.getList("Inventory", Tag.TAG_COMPOUND));
        p.getInventory().selected = host.getInt("SelectedItemSlot");
        // fromTag uses the same setItem path as a foreign slot write. Only allow this particular load.
        restoringEnder = true;
        try {
            p.getEnderChestInventory().fromTag(host.getList("EnderItems", Tag.TAG_COMPOUND), p.registryAccess());
        } finally {
            restoringEnder = false;
        }
        p.setScore(host.getInt("Score"));
        p.experienceLevel = host.getInt("XpLevel");
        p.totalExperience = host.getInt("XpTotal");
        p.experienceProgress = host.getFloat("XpP");
        p.getFoodData().readAdditionalSaveData(host);
        for (var effect : effects) check(p.addEffect(new MobEffectInstance(effect)), "host effect refused");
        p.setHealth(host.getFloat("Health"));
        p.setAbsorptionAmount(host.getFloat("AbsorptionAmount"));
        p.setAirSupply(host.getShort("Air"));
        p.setTicksFrozen(host.getInt("TicksFrozen"));
        p.setPortalCooldown(host.getInt("PortalCooldown"));
        p.inventoryMenu.broadcastFullState();
    }
}
