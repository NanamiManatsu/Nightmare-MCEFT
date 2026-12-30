package io.github.nanamimanatsu.fieldprobe.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.nanamimanatsu.fieldprobe.WaitingArea;
import io.github.nanamimanatsu.fieldprobe.PlayerBoundary;
import io.github.nanamimanatsu.fieldprobe.PlayerWriteCut;
import net.minecraft.world.entity.player.Player;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.IOException;
import java.nio.file.Path;

/** Trial only. The private reader is shared by the primary file and the backup before Player.load. */
@Mixin(PlayerDataStorage.class)
abstract class FieldPlayerDataMixin {
    @Inject(method = "save", at = @At("HEAD"), cancellable = true)
    private void mceftFields$deferUnsafeHostSave(Player player, CallbackInfo ci) {
        if (PlayerBoundary.deferSave(player)) {
            com.mojang.logging.LogUtils.getLogger().warn("M3 host save deferred: both authorized return points blocked");
            ci.cancel();
        }
    }

    @WrapOperation(method = "save", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/nbt/NbtIo;writeCompressed(Lnet/minecraft/nbt/CompoundTag;Ljava/nio/file/Path;)V"))
    private void mceftFields$saveOutsideField(CompoundTag tag, Path path, Operation<Void> write,
                                              @Local(argsOnly = true) Player player) throws IOException {
        var saved = PlayerBoundary.saving(player, tag);
        PlayerWriteCut.beforeWrite(player, saved, path);
        write.call(saved, path);
    }

    @ModifyExpressionValue(method = "load(Lnet/minecraft/world/entity/player/Player;Ljava/lang/String;)Ljava/util/Optional;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/nbt/NbtIo;readCompressed(Ljava/nio/file/Path;"
                    + "Lnet/minecraft/nbt/NbtAccounter;)Lnet/minecraft/nbt/CompoundTag;"))
    private CompoundTag mceftFields$beforeDimensionSelection(CompoundTag tag) {
        return WaitingArea.redirect(tag);
    }
}
