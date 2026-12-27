package io.github.nanamimanatsu.fieldprobe;


import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.Entity;
import net.neoforged.neoforge.client.event.RenderNameTagEvent;
import net.neoforged.neoforge.common.util.TriState;

/** Prevent any player's overhead label in a field. Do not rewrite teams, profiles or host options. */
public final class FieldNames {
    private static int host, blocked, unexpected;

    private FieldNames() {}

    static void hide(RenderNameTagEvent event) {
        if (!(event.getEntity() instanceof AbstractClientPlayer player) || !FieldNavigation.inField()) return;
        event.setCanRender(TriState.FALSE);
        if (otherHere(player)) blocked++;
    }

    private static boolean otherHere(Entity entity) {
        var mc = Minecraft.getInstance();
        return mc.player != null && entity != mc.player && entity.level() == mc.level;
    }

    /** Record actual downstream renderer calls as a separate check on event handling. */
    public static void drawing(Entity entity) {
        if (!(entity instanceof AbstractClientPlayer) || !otherHere(entity)) return;
        if (FieldNavigation.inField()) unexpected++;
        else host++;
    }

    static int host() { return host; }
    static int blocked() { return blocked; }
    static int unexpected() { return unexpected; }
}
