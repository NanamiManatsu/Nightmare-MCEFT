package io.github.nanamimanatsu.packprobe.mixin;

import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(MouseHandler.class)
public interface MouseFeed {
    @Invoker("onMove") void mceftCheck$move(long window, double x, double y);
    @Invoker("onPress") void mceftCheck$button(long window, int button, int action, int mods);
}
