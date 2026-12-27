package io.github.nanamimanatsu.fieldprobe.mixin;


import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(MouseHandler.class)
public interface FieldMouseFeed {
    @Invoker("onMove") void field$moveEvent(long window, double x, double y);
    @Invoker("onScroll") void field$scrollEvent(long window, double x, double y);
    @Invoker("onPress") void field$buttonEvent(long window, int button, int action, int mods);
}
