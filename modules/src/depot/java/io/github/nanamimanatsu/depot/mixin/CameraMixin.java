package io.github.nanamimanatsu.depot.mixin;

import io.github.nanamimanatsu.depot.DepotControls;
import net.minecraft.client.Camera;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
abstract class CameraMixin {
    @Shadow protected abstract void setPosition(Vec3 position);
    @Shadow protected abstract void setRotation(float yaw, float pitch, float roll);
    @Shadow private float roll;

    @Inject(method = "setup", at = @At("RETURN"))
    private void depot$lean(BlockGetter level, Entity view, boolean detached, boolean reverse,
                            float partialTick, CallbackInfo ci) {
        if (detached || !(view instanceof Player player) || !DepotControls.owns(player)) return;
        var camera = (Camera) (Object) this;
        var eye = camera.getPosition();
        var offset = DepotControls.offset(eye, camera.getYRot(), partialTick);
        var look = DepotControls.camera();
        if (offset.lengthSqr() > 0) setPosition(eye.add(offset));
        double yaw = Math.toRadians(camera.getYRot());
        double lateral = -Math.cos(yaw) * offset.x - Math.sin(yaw) * offset.z;
        float sideRoll = DepotControls.roll(partialTick);
        if (sideRoll != 0 || offset.lengthSqr() > 0 || look.yaw() != 0 || look.pitch() != 0)
            setRotation(camera.getYRot() + (float) look.yaw(),
                    Math.clamp(camera.getXRot() + (float) look.pitch(), -90, 90), roll + sideRoll + (float) (lateral * 25));
    }
}
