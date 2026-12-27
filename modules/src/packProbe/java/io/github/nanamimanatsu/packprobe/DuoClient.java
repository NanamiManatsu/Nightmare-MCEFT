package io.github.nanamimanatsu.packprobe;


import net.minecraft.client.Minecraft;
import net.minecraft.world.item.ItemStack;

import java.nio.file.Files;
import java.util.UUID;

import static io.github.nanamimanatsu.packprobe.StashRead.field;

/** Server gives each guest a different host item. Only readiness signals cross the two client directories. */
final class DuoClient {
    final boolean first = PackCheck.WORK.endsWith("client");
    private final String neighbor = first ? "other/" : "client/";
    private UUID heldPack;
    private int frames;
    private boolean waiting;

    boolean signalled(String name) {
        return Files.isRegularFile(PackCheck.ROOT.resolve(neighbor + name));
    }

    void verifyItem(Minecraft mc) {
        if (!ItemStack.matches(mc.player.getInventory().getItem(3), DuoGuard.marker(first)))
            throw new IllegalStateException("Wrong host hotbar item");
    }

    void outside(Minecraft mc) {
        verifyItem(mc);
        try {
            var ref = Class.forName("io.github.nanamimanatsu.mceft.Mceft").getDeclaredField("INBOX");
            if (!ref.trySetAccessible()) throw new IllegalStateException("Cannot read MCEFT inbox");
            Object inbox = ref.get(null);
            if ((boolean) field(inbox,"screen") || field(inbox,"view") != null || field(inbox,"pending") != null)
                throw new IllegalStateException("Unrelated stash session");
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    boolean hold(Minecraft mc) {
        verifyItem(mc);
        var ui = new StashRead(mc);
        var bag = ui.id("canvas_pack");
        if (ui.version() != 6 || ui.entries().size() != 6 || !(boolean) ui.state("dragging")
                || !(boolean) ui.state("validDrop") || mc.mouseHandler.isMouseGrabbed()
                || mc.player.getInventory().selected != 3 || !bag.equals(field(field(ui.state("held"),"item"),"id")))
            throw new IllegalStateException("Unexpected change during drag");
        if (heldPack == null) {
            heldPack = bag;
            PackCheck.write("holding", bag.toString());
        }
        if (!heldPack.equals(bag)) throw new IllegalStateException("Different bag while holding");
        return signalled("observed");
    }

    void hotbar() {
        if (waiting) frames++;
    }

    boolean watching(Minecraft mc) {
        outside(mc);
        if (!signalled("holding")) return false;
        waiting = true;
        if (mc.screen != null || mc.options.hideGui || !mc.mouseHandler.isMouseGrabbed())
            throw new IllegalStateException("Unexpected screen or HUD while peer holds pack");
        return frames >= 3;
    }

    void observed(Minecraft mc) {
        outside(mc);
        if (signalled("returned") || mc.screen != null || !mc.mouseHandler.isMouseGrabbed()
                || mc.player.getInventory().selected != 3)
            throw new IllegalStateException("Missed the overlap or cursor not restored");
        PackCheck.write("observed", Integer.toString(frames));
    }
}
