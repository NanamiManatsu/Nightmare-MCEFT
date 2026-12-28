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
    private final FieldNotebook book;
    private final Path output;
    private final ControlExercise controls;
    private final MotionKeys keys;
    private int step, later, slot, mass, quickStep;
    private double pointerX, pointerY;
    private boolean done, interrupted;
    private long frames, changed = -1;
    private CarriedNavigation atEntry;

    NavigationExercise(Path output, ControlExercise controls, MotionKeys keys, FieldNotebook book) {
        this.book = book;
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                (net.neoforged.neoforge.client.event.RenderFrameEvent.Post event) -> {
                    if (Minecraft.getInstance().getOverlay() == null) frames++;
                });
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
        int[] tab = ((PaperScreen) screen).chartTab();
        double x = tab[0], y = tab[1];
        if (controls.editors != null) controls.editors.tab(mc, x, y);
        else check(screen.mouseClicked(x, y, 0), "map tab not reachable");
        check(book.page().map() == (atEntry.chart() == CarriedNavigation.Chart.DEPOT), "permission mismatch");
    }

    private void checkGear(int grams) {
        var view = book.view();
        check(view != null && view.layout().grids().isEmpty() &&
                io.github.nanamimanatsu.mceft.GearWeight.grams(view.items()) == grams, "unexpected inventory");
        var expected = new java.util.HashSet<>(java.util.Set.of("mceft:canvas_pack", "mceft:cell"));
        if (atEntry.compassSlot() == 4) expected.add("mceft:field_compass");
        if (atEntry.chart() != CarriedNavigation.Chart.NONE) expected.add(atEntry.chart() == CarriedNavigation.Chart.DEPOT
                ? "mceft:depot_plan" : "mceft:yard_plan");
        for (var entry : view.items()) check(expected.remove(entry.template().key()), "unexpected item");
        check(expected.isEmpty(), "incomplete carried view");
    }

    private void clickKit(Minecraft mc, int x, int y, int button) {
        var screen = (PaperScreen) mc.screen;
        int[] p = screen.atPoint(x, y);
        check(screen.mouseClicked(p[0], p[1], button), "equipment press");
        check(screen.mouseReleased(p[0], p[1], button), "equipment release");
    }

    boolean enter(Minecraft mc, int grams) throws IOException {
        // Several ticks may share one framebuffer. Never photograph the preceding sheet.
        if (changed == frames) return false;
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
            if (atEntry.compassSlot() >= 0 && quickStep < 13) {
                quickSlots(mc);
                changed = frames;
                return false;
            }
            check(!book.page().compass(), "compass stayed open");
            checkGear(grams);
            capture(mc, "paperKit");
            clickKit(mc, 720, 574, 0);
            clickKit(mc, 720, 574, 0);
        } else if (step == 20) {
            capture(mc, "paperBag");
            mc.screen.onClose();
            check(mc.screen instanceof PaperScreen, "bag double click ignored");
            clickKit(mc, 818, 544, 1);
        } else if (step == 24) {
            capture(mc, "paperMenu");
            mc.screen.onClose();
            check(mc.screen instanceof PaperScreen, "missing context menu");
            clickKit(mc, 818, 544, 0);
            clickKit(mc, 818, 544, 0);
        } else if (step == 28) {
            capture(mc, "paperDetail");
            mc.screen.onClose();
            check(mc.screen instanceof PaperScreen, "inspect did not open");
            tryMap(mc);
        } else if (step == 34) {
            capture(mc, "paperStart");
            if (book.page().map()) {
                var screen = mc.screen;
                check(screen.mouseScrolled(screen.width / 2., screen.height / 2., 0, 2), "no zoom");
            }
        } else if (step == 38 && book.page().map()) {
            capture(mc, "paperZoom");
            var screen = mc.screen;
            check(screen.mouseScrolled(screen.width / 2., screen.height / 2., 0, -2), "no zoom reset");
        } else if (step == 42) {
            if (controls.editors != null) {
                if (!controls.editors.reload(mc, controls)) return false;
                capture(mc, "paperReload");
            }
            controls.tap(GLFW_KEY_TAB);
            check(keys.takeInventory(), "bag did not close");
            mc.screen.onClose();
            controls.bag(false);
        }
        if (step == 3 || step >= 10 && step % 2 == 0) changed = frames;
        return ++step >= 46;
    }

    private void toggleBag(Minecraft mc, boolean open) {
        controls.tap(GLFW_KEY_TAB);
        check(keys.takeInventory(), "missing inventory key");
        if (open) {
            controls.bag(true);
            book.open(mc);
        } else {
            mc.screen.onClose();
            check(mc.screen == null, "equipment not closed");
            controls.bag(false);
        }
    }

    private void quickSlots(Minecraft mc) throws IOException {
        var window = mc.getWindow();
        var feed = (io.github.nanamimanatsu.fieldprobe.mixin.FieldMouseFeed)mc.mouseHandler;
        switch (quickStep++) {
            case 0 -> {
                var screen = (PaperScreen)mc.screen;
                int[] from = screen.atPoint(1078,541), to = screen.sixthSlot();
                check(screen.mouseClicked(from[0],from[1],0), "compass not reachable");
                check(screen.mouseDragged(to[0],to[1],0,to[0]-from[0],to[1]-from[1]),"drag did not start");
                check(screen.mouseReleased(to[0],to[1],0),"slot release");
            }
            case 1 -> {
                check(book.page().access().compassSlot() == 6, "compass not reassigned");
                capture(mc,"quickBind");
                toggleBag(mc,false);
            }
            case 2 -> controls.tap(GLFW_KEY_4);
            case 3 -> {
                check(!book.page().compass(), "old slot activated");
                ControlExercise.key(GLFW_KEY_6,GLFW_PRESS);
            }
            case 4 -> {
                check(!book.page().compass(), "quick use before key release");
                ControlExercise.key(GLFW_KEY_6,GLFW_RELEASE);
            }
            case 5 -> {
                check(book.page().compass() && book.page().access().compassSlot() == 6, "new slot not active");
            }
            case 6 -> {
                // The key release is consumed during the following tick, before that frame is rendered.
                check(book.page().compass(), "compass did not stay open");
                capture(mc,"quickActive");
                toggleBag(mc,true);
            }
            case 7 -> {
                var screen = (PaperScreen)mc.screen;
                int[] at = screen.sixthSlot();
                check(screen.mouseClicked(at[0],at[1],1), "unbind click");
                screen.mouseReleased(at[0],at[1],1);
            }
            case 8 -> {
                check(book.page().access().compassSlot() == -1, "binding restored by next server frame");
                toggleBag(mc,false);
            }
            case 9 -> controls.tap(GLFW_KEY_6);
            case 10 -> {
                check(!book.page().compass(), "cleared slot activated");
                capture(mc,"quickClear");
                toggleBag(mc,true);
                int[] p = ((PaperScreen)mc.screen).atPoint(1078,541);
                pointerX = mc.mouseHandler.xpos();
                pointerY = mc.mouseHandler.ypos();
                feed.field$moveEvent(window.getWindow(), p[0]*(double)window.getScreenWidth()/window.getGuiScaledWidth(),
                        p[1]*(double)window.getScreenHeight()/window.getGuiScaledHeight());
            }
            case 11 -> {
                try { controls.tap(GLFW_KEY_4); }
                finally { feed.field$moveEvent(window.getWindow(),pointerX,pointerY); }
            }
            case 12 -> {
                check(book.page().access().equals(atEntry) && !book.page().compass(), "hover binding not restored");
                check(mc.player.getInventory().selected == slot, "host slot moved");
                Files.writeString(output.resolve("quick.tsv"),"4\t6\t-1\t4\n",StandardOpenOption.CREATE_NEW);
            }
        }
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
        if (changed == frames) return false;
        if (later == 0 || later == 6) changed = frames;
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

    // Check the actual framebuffer before Tab, during the sheet, after resource reload and at home.
    void verifyMeters() throws IOException {
        var evidence = new StringBuilder("frame\thands_px\tbody_px\tlimit_px\n");
        for (String name : java.util.List.of("bearing", "paperKit", "RETURN", "HOME")) {
            var image = ImageIO.read(output.resolve(name + ".png").toFile());
            int w = image.getWidth(), h = image.getHeight();
            double scale = Math.min(w / 1920., h / 1080.);
            int limit = (int) Math.round(214 * scale);
            int hands = 0, body = 0;
            for (int y = h - (int) Math.ceil(51 * scale); y < h - (int) (32 * scale); y++) {
                int blue = 0, green = 0;
                for (int x = 0; x <= 253 * scale; x++) {
                    int rgb = image.getRGB(x, y) & 0xffffff;
                    if (rgb == 0x8bc7df) blue++;
                    if (rgb == 0xacceb1) green++;
                }
                hands = Math.max(hands, blue);
                body = Math.max(body, green);
            }
            evidence.append(name).append('\t').append(hands).append('\t').append(body).append('\t').append(limit).append('\n');
            if (name.equals("bearing") || name.equals("RETURN")) {
                // This course uses the legs only. Arms stay full and leg stamina is initially partial.
                check(Math.abs(hands - limit) <= 2 && body > 0 && body <= limit + 2, "missing gauges " + name);
                if (name.equals("bearing")) check(body < hands * .8, "shared stamina bar");
            } else {
                check(hands < 3 && body < 3, "gauges left visible " + name);
            }
        }
        Files.writeString(output.resolve("meters.tsv"), evidence, StandardOpenOption.CREATE_NEW);
    }

    private static int highlight(java.awt.image.BufferedImage frame, int key) {
        int w = frame.getWidth();
        double scale = Math.min(w / 1920.,frame.getHeight() / 1080.);
        int start = (int)Math.round(w * .5 + ((key+1)*70 - 417.5) * scale);
        int pixels = 0;
        for (int x=start-1; x<=start+65*scale+1; x++)
            for (int y=(int)(15*scale); y<=82*scale; y++)
                if ((frame.getRGB(x,y) & 0xffffff) == 0xffd477) pixels++;
        return pixels;
    }

    private void verifyImages() throws IOException {
        var screens = java.util.List.of("paperKit", "paperBag", "paperMenu", "paperDetail");
        for (int i=0; i<screens.size(); i++) for (int j=0; j<i; j++) {
            String first = screens.get(i), second = screens.get(j);
            check(Files.mismatch(output.resolve(first + ".png"), output.resolve(second + ".png")) != -1,
                    "stale frame for " + first + " and " + second);
        }
        var a = ImageIO.read(output.resolve("paperStart.png").toFile());
        var b = ImageIO.read(output.resolve("paperHall.png").toFile());
        var c = ImageIO.read(output.resolve("bearing.png").toFile());
        var reloaded = controls.editors == null ? null : ImageIO.read(output.resolve("paperReload.png").toFile());
        int w = a.getWidth(), h = a.getHeight(), paper = 0, amber = 0;
        // Compare the opaque panel at both 16:9 and 16:10, outside the header and quick bar.
        for (int y = h / 5; y < h * 9 / 10; y++) {
            for (int x = w / 12; x < w * 11 / 12; x++) {
                check(a.getRGB(x, y) == b.getRGB(x, y), "static content changed at " + x + "/" + y);
                if (reloaded != null)
                    check(a.getRGB(x, y) == reloaded.getRGB(x, y), "reload changed content at " + x + "/" + y);
                if ((a.getRGB(x, y) & 0xffffff) == 0xdedcc5) paper++;
            }
        }
        for (int y = h - h / 10; y < h - h / 30; y++)
            for (int x = w - w / 14; x < w - w / 49; x++)
                if ((c.getRGB(x, y) & 0xffffff) == 0xffc675) amber++;
        check(atEntry.chart() == CarriedNavigation.Chart.DEPOT ? paper > w * h / 8 : paper == 0, "chart pixels");
        check(atEntry.compassSlot() == 4 ? amber > 10 : amber == 0, "compass pixels");
        check(atEntry.compassSlot() == 4 ? highlight(c,4) > 20 : highlight(c,4) == 0,"default slot frame");
        if (atEntry.compassSlot() == 4) {
            var active = ImageIO.read(output.resolve("quickActive.png").toFile());
            var cleared = ImageIO.read(output.resolve("quickClear.png").toFile());
            check(highlight(active,6) > 20 && highlight(active,4) == 0, "reassigned slot frame");
            check(highlight(cleared,6) == 0 && highlight(cleared,4) == 0, "cleared slot frame");
        }
        if (atEntry.chart() == CarriedNavigation.Chart.DEPOT) {
            var zoomed = ImageIO.read(output.resolve("paperZoom.png").toFile());
            check(Files.mismatch(output.resolve("paperStart.png"), output.resolve("paperZoom.png")) != -1, "zoom frame");
            for (int y=h/3; y<h*2/3; y++) {
                check((zoomed.getRGB(2, y)&0xffffff) != 0xdedcc5 && (zoomed.getRGB(w-3, y)&0xffffff) != 0xdedcc5,
                        "zoom outside viewport");
            }
        }
    }

    void release() {
        book.clear();
        check(book.view() == null && !book.page().map() && !book.page().compass() && book.page().access().equals(CarriedNavigation.EMPTY),
                "field state outlived the pilot");
    }
}
