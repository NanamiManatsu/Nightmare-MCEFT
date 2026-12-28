package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.FieldLabels;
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
    private View view;

    void receive(PeerProtocol.Bind binding, CarriedGear update) {
        if (update.accepts(binding, view)) view = update.view();
    }

    void update(CarriedNavigation access, float yaw, MotionKeys keys) {
        page.update(access);
        page.shortcut(keys.takeShortcut());
        direction = CarriedNavigation.bearing(yaw);
    }

    void open(Minecraft mc) {
        if (view == null || !FieldNavigation.inField()) throw new IllegalStateException("Missing carried equipment");
        page.bag(true);
        if (!(mc.screen instanceof PaperScreen)) mc.setScreen(new PaperScreen(page, () -> view));
    }

    void close(Minecraft mc) {
        if (mc.screen instanceof PaperScreen) mc.setScreen(null);
        page.bag(false);
    }

    void clear() {
        close(Minecraft.getInstance());
        view = null;
        page.update(CarriedNavigation.EMPTY);
        labels.clear();
    }

    View view() { return view; }
    CarriedNavigation.Selection page() { return page; }
    int direction() { return direction; }

    void render(RenderGuiEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (!page.compass() || mc.screen != null || !FieldInput.owns() || mc.options.hideGui) return;
        var g = event.getGuiGraphics();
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
