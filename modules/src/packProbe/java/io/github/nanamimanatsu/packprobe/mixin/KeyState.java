package io.github.nanamimanatsu.packprobe.mixin;

import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read the queue without consuming a click that belongs to the mod under test. */
@Mixin(KeyMapping.class)
public interface KeyState {
    @Accessor("clickCount") int mceftCheck$pending();
    @Accessor("isDown") boolean mceftCheck$held();
}
