package io.github.nanamimanatsu.fieldprobe.mixin;

import net.minecraft.server.players.PlayerList;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(PlayerList.class)
public interface FieldHostStorage {
    @Accessor("playerIo") PlayerDataStorage field$storage();
}
