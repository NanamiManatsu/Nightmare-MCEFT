package io.github.nanamimanatsu.fieldprobe;


import io.github.nanamimanatsu.mceft.motion.MotionInput;
import io.github.nanamimanatsu.mceft.motion.MotionKeys;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;

import javax.imageio.ImageIO;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static org.lwjgl.glfw.GLFW.*;

/** The launcher selects the loadout on the server only. Record what reached the actual player. */
final class NavigationExercise {
    final FieldNotebook book = new FieldNotebook();
    private final Path output;
    private final ControlExercise controls;
    private final MotionKeys keys;
    private int step, later, slot, mass;
    private boolean done, interrupted;
    private CarriedNavigation atEntry;

    NavigationExercise(Path output, ControlExercise controls, MotionKeys keys) {
        this.output = output;
        this.controls = controls;
        this.keys = keys;
    }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("Navigation " + reason);
    }

    private void capture(Minecraft mc, String name) throws IOException {
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(output.resolve(name + ".png"));
        }
    }

    private void tryMap(Minecraft mc) {
        var screen = mc.screen;
        check(screen instanceof PaperScreen && !book.page().map(), "bag page missing");
        controls.checkPaper(mc);
        float scale = Math.min(screen.width / 640f, screen.height / 360f);
        double x = screen.width * .5 - 136 * scale, y = screen.height * .5 - 140 * scale;
        if (controls.editors != null) controls.editors.tab(mc, x, y);
        else check(screen.mouseClicked(x, y, 0), "map tab not reachable");
        check(book.page().map() == (atEntry.chart() == CarriedNavigation.Chart.DEPOT), "permission mismatch");
    }

    boolean enter(Minecraft mc, int grams) throws IOException {
        if (step == 0) {
            if (!controls.checkKeys(mc)) return false;
            slot = mc.player.getInventory().selected;
            atEntry = book.page().access();
            mass = grams;
            ControlExercise.key(GLFW_KEY_4, GLFW_PRESS);
        } else if (step == 3) {
            check(!book.page().compass(), "fired before release");
            ControlExercise.key(GLFW_KEY_4, GLFW_RELEASE);
        } else if (step == 10) {
            check(book.page().compass() == (atEntry.compassSlot() == 4) && book.direction() == 90
                    && mc.player.getInventory().selected == slot, "wrong binding, heading or host hotbar");
            capture(mc, "bearing");
            controls.tap(GLFW_KEY_TAB);
            check(keys.takeInventory(), "bag did not open");
            controls.bag(true);
            book.open(mc);
        } else if (step == 16) {
            check(!book.page().compass(), "compass stayed open");
            capture(mc, "paperKit");
            tryMap(mc);
        } else if (step == 24) {
            capture(mc, "paperStart");
        } else if (step == 25) {
            if (controls.editors != null) {
                if (!controls.editors.reload(mc, controls)) return false;
                capture(mc, "paperReload");
            }
            controls.tap(GLFW_KEY_TAB);
            check(keys.takeInventory(), "bag did not close");
            mc.screen.onClose();
            controls.bag(false);
        }
        return ++step >= 29;
    }

    void interrupt(Minecraft mc, double x) {
        if (interrupted || x < 4.2) return;
        check(mc.isWindowActive() && keys.sample(controls.time()).forward() == 1, "not walking before focus change");
        try {
            mc.setWindowActive(false);
            check(controls.paused() && keys.sample(controls.time()).equals(MotionInput.STOP), "focus did not stop W");
        } finally {
            mc.setWindowActive(true);
        }
        ControlExercise.key(GLFW_KEY_W, GLFW_REPEAT);
        check(!controls.paused() && keys.sample(controls.time()).equals(MotionInput.IDLE), "old W resumed");
        interrupted = true;
    }

    void checkCarry(int grams) {
        check(atEntry.equals(book.page().access()) && mass == grams, "navigation equipment changed on route");
    }

    boolean observe(Minecraft mc, int grams) throws IOException {
        check(interrupted, "focus replay skipped");
        check(!done || mc.screen == null, "second screen stuck");
        if (done) return true;
        checkCarry(grams);
        if (later == 0) book.open(mc);
        if (later == 6) tryMap(mc);
        if (later == 14) {
            capture(mc, "paperHall");
            mc.screen.onClose();
        }
        if (++later < 18) return false;
        check(!book.page().map() && !book.page().compass(), "stale page");
        verifyImages();
        Files.writeString(output.resolve("paper.tsv"), atEntry.chart() + "\t" + atEntry.compassSlot()
                + "\t" + grams + "\t" + book.direction() + "\n", StandardOpenOption.CREATE_NEW);
        done = true;
        return true;
    }

    private void verifyImages() throws IOException {
        var a = ImageIO.read(output.resolve("paperStart.png").toFile());
        var b = ImageIO.read(output.resolve("paperHall.png").toFile());
        var c = ImageIO.read(output.resolve("bearing.png").toFile());
        var reloaded = controls.editors == null ? null : ImageIO.read(output.resolve("paperReload.png").toFile());
        int w = a.getWidth(), h = a.getHeight(), paper = 0, amber = 0;
        // At the supported 16:9 sizes, compare only the opaque part of the tab body.
        for (int y = h / 5; y < h * 9 / 10; y++) {
            for (int x = w / 12; x < w * 11 / 12; x++) {
                check(a.getRGB(x, y) == b.getRGB(x, y), "static content changed at " + x + "/" + y);
                if (reloaded != null)
                    check(a.getRGB(x, y) == reloaded.getRGB(x, y), "reload changed content at " + x + "/" + y);
                if ((a.getRGB(x, y) & 0xffffff) == 0xdedcc5) paper++;
            }
        }
        for (int y = h / 11; y < h / 6; y++)
            for (int x = w / 2 - 4; x <= w / 2 + 4; x++)
                if ((c.getRGB(x, y) & 0xffffff) == 0xffc675) amber++;
        check(atEntry.chart() == CarriedNavigation.Chart.DEPOT ? paper > w * h / 8 : paper == 0, "chart pixels");
        check(atEntry.compassSlot() == 4 ? amber > 50 : amber == 0, "compass pixels");
    }

    void release() {
        book.clear();
        check(!book.page().map() && !book.page().compass() && book.page().access().equals(CarriedNavigation.EMPTY),
                "field state outlived the pilot");
    }
}
