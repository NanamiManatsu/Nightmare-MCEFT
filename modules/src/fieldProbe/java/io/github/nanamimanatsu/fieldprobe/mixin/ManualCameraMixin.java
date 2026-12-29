package io.github.nanamimanatsu.fieldprobe.mixin;

import io.github.nanamimanatsu.fieldprobe.ManualClient;
import io.github.nanamimanatsu.mceft.motion.Avatar;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Camera.class)
abstract class ManualCameraMixin {
    @Shadow protected abstract void setPosition(Vec3 position);
    @Shadow protected abstract void setRotation(float yaw, float pitch, float roll);
    @Shadow private float roll;

    @Inject(method = "setup", at = @At("RETURN"))
    private void field$lean(BlockGetter level, Entity view, boolean detached, boolean reverse,
                            float partial, CallbackInfo callback) {
        if (detached || !(view instanceof LocalPlayer p) || p != Minecraft.getInstance().player) return;
        var look = ManualClient.look();
        if (look == null) return;
        var camera = (Camera) (Object) this;
        var eye = ManualClient.eye(p, camera.getPosition(), partial);
        float yaw = camera.getYRot();
        var offset = Avatar.shift(yaw, Avatar.limit(p, eye, yaw, ManualClient.lean(partial)));
        if (eye != camera.getPosition() || offset.lengthSqr() > 0) setPosition(eye.add(offset));
        double rad = Math.toRadians(yaw);
        double lateral = -Math.cos(rad) * offset.x - Math.sin(rad) * offset.z;
        if (lateral != 0 || look.yaw() != 0 || look.pitch() != 0)
            setRotation(yaw + (float) look.yaw(),
                    Math.clamp(camera.getXRot() + (float) look.pitch(), -90, 90), roll + (float) (lateral * 25));
    }
}
