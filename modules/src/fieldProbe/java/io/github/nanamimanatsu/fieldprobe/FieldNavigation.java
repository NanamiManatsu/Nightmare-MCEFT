package io.github.nanamimanatsu.fieldprobe;


import io.github.nanamimanatsu.mceft.storage.FieldTemplate;
import net.minecraft.client.Minecraft;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.client.event.ScreenEvent;

/** Scene boundary. A client may have a level before it has a pilot or a keyboard focus. */
public final class FieldNavigation {
    private FieldNavigation() {}

    // The render-thread probes also attest that the optional callbacks ran in both worlds.
    public enum Channel {
        MAP, MINI, RADAR, MARKS;

        private int allowed, blocked;

        public boolean pause() {
            if (inField()) {
                blocked++;
                return true;
            }
            allowed++;
            return false;
        }

        int allowed() { return allowed; }
        int blocked() { return blocked; }
    }

    private static boolean restricted(Level level) {
        return level != null && FieldTemplate.SITES.contains(level.dimension().location().toString());
    }

    public static boolean inField() {
        var mc = Minecraft.getInstance();
        if (mc == null) return false;
        var camera = mc.getCameraEntity();
        return restricted(mc.level) || mc.player != null && restricted(mc.player.level())
                || camera != null && restricted(camera.level());
    }

    static void opening(ScreenEvent.Opening event) {
        if (event.getNewScreen() == null || !inField()) return;
        var name = event.getNewScreen().getClass().getName();
        if (FieldHud.deny(event.getNewScreen())
                || name.startsWith("xaero.map.") || name.startsWith("xaero.common.") || name.startsWith("xaero.hud."))
            event.setCanceled(true);
    }
}
