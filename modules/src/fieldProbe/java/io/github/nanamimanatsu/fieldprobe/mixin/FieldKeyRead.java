package io.github.nanamimanatsu.fieldprobe.mixin;


import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(KeyMapping.class)
public interface FieldKeyRead {
    @Accessor("isDown") boolean field$held();
    @Accessor("clickCount") int field$pending();
}
