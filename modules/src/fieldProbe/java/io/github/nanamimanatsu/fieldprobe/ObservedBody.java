package io.github.nanamimanatsu.fieldprobe;


import io.github.nanamimanatsu.mceft.motion.Avatar;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.RemotePlayer;
import net.neoforged.neoforge.event.entity.EntityEvent;

import static io.github.nanamimanatsu.fieldprobe.PeerProtocol.*;

/** Never spawn, relocate or steer an observer's copy of another player. Vanilla supplies the
 * visible pose and interpolated feet. The trial additionally knows the continuous crouch height. */
final class ObservedBody {
    private RemotePlayer player;
    private float height;

    void apply(Minecraft mc, Bind binding, Update view) {
        var pose = view.observed();
        if (!view.visibleTo(binding, mc.level.dimension().location().toString(), mc.player.getId())
                || !(mc.level.getEntity(pose.entity()) instanceof RemotePlayer other) || other.isRemoved()) {
            clear();
            return;
        }
        if (player != other) clear();
        if (player == null || pose.height() != height) {
            player = other;
            height = pose.height();
            other.refreshDimensions();
        }
        if (other.onGround() != pose.ground()) other.setOnGround(pose.ground());
    }

    void resize(EntityEvent.Size event) {
        if (player != null && event.getEntity() == player) event.setNewSize(Avatar.dimensions(height));
    }

    void clear() {
        var old = player;
        player = null;
        if (old != null && !old.isRemoved()) old.refreshDimensions();
    }

    boolean active() { return player != null; }
}
