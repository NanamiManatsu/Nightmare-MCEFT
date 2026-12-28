package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.FieldLabels;
import io.github.nanamimanatsu.mceft.QuickBar;
import java.util.List;
import io.github.nanamimanatsu.mceft.motion.MotionKeys;
import io.github.nanamimanatsu.mceft.storage.StashService.View;
import net.minecraft.client.Minecraft;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

import java.util.Locale;

/** Only the current subscription's equipment and navigation permissions live here. */
final class FieldNotebook {
    private final CarriedNavigation.Selection page = new CarriedNavigation.Selection();
    private final FieldLabels labels = new FieldLabels();
    private int direction;
    private final FieldShortcuts shortcuts = new FieldShortcuts();
    private final QuickBar quick = new QuickBar();
    private List<String> captions = QuickBar.DEFAULT;

    void receive(PeerProtocol.Bind binding, CarriedGear update) {
        shortcuts.receive(binding,update);
    }

    void update(CarriedNavigation access, float yaw, MotionKeys keys) {
        captions = keys.slotLabels();
        page.update(shortcuts.update(access));
        int key = keys.takeShortcut();
        if (key >= 0 && Minecraft.getInstance().screen == null && FieldInput.owns())
            page.shortcut(key);
        direction = CarriedNavigation.bearing(yaw);
    }

    void open(Minecraft mc) {
        if (view() == null || !FieldNavigation.inField()) throw new IllegalStateException("Missing carried equipment");
        page.bag(true);
        if (!(mc.screen instanceof PaperScreen)) mc.setScreen(new PaperScreen(page, shortcuts, captions));
    }

    void close(Minecraft mc) {
        if (mc.screen instanceof PaperScreen) mc.setScreen(null);
        page.bag(false);
    }

    void clear() {
        close(Minecraft.getInstance());
        shortcuts.clear();
        quick.clear();
        page.update(CarriedNavigation.EMPTY);
        labels.clear();
    }

    View view() { return shortcuts.view(); }
    CarriedNavigation.Selection page() { return page; }
    int direction() { return direction; }

    void render(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.screen != null || !FieldInput.owns() || mc.options.hideGui) return;
        var g = event.getGuiGraphics();
        quick.draw(g,captions,view(),shortcuts.slots(),page.compass() ? page.access().compassSlot() : -1);
        if (!page.compass()) return;
        var pose = g.pose();
        pose.pushPose();
        try {
            pose.translate(g.guiWidth(), g.guiHeight(), 0);
            float scale = Math.min(g.guiWidth() / 1920f, g.guiHeight() / 1080f);
            pose.scale(scale, scale, 1);
            g.fill(-133, -92, -45, -51, 0x8605090a);
            String value = String.format(Locale.ROOT, "%03d°", direction);
            labels.draw(g, value, -59, -85, 24, 0xffffc675, true);
        } finally {
            pose.popPose();
        }
    }
}
