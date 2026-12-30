package io.github.nanamimanatsu.fieldprobe;


import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.fieldprobe.mixin.FieldKeyRead;
import io.github.nanamimanatsu.fieldprobe.mixin.FieldMouseFeed;
import io.github.nanamimanatsu.mceft.motion.MotionInput;
import io.github.nanamimanatsu.mceft.motion.MotionKeys;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.neoforged.fml.ModList;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.List;

import static io.github.nanamimanatsu.mceft.motion.MotionInput.Action.*;
import static org.lwjgl.glfw.GLFW.*;

/** Invoke callbacks only on the isolated client. Verify every mapping, including keys with no action here. */
final class ControlExercise {
    private final Path dir;
    private final MotionKeys keys;
    private final boolean previous;
    private final boolean peers;
    private final HostUiExercise hostUi;
    final EditorExercise editors;
    private final String phase;
    private int beforeNames;
    private FieldInput input;
    private int hostStep, delay, tested;
    private String saved;
    private double stopped = Double.NaN;
    private boolean checkedBag;
    private final boolean maps = ModList.get().isLoaded("xaerominimap") && ModList.get().isLoaded("xaeroworldmap");
    private final int[] hostCalls = new int[FieldNavigation.Channel.values().length];

    // Fixed mod pair and fresh defaults only. Callback counts alone missed a separate NeoForge HUD.
    private boolean border(String frame) throws IOException {
        var image = javax.imageio.ImageIO.read(dir.resolve(frame + ".png").toFile());
        for (int y = 2; y < 40; y++) {
            int count = 0;
            for (int x = 0; x < 350; x++)
                if ((image.getRGB(x, y) & 0xffffff) == 0x939393 && (image.getRGB(x, y - 2) & 0xffffff) == 0)
                    count++;
            if (count >= 100) return true;
        }
        return false;
    }

    private void navigation(boolean after) throws IOException {
        if (after) {
            for (var frame : List.of("outside", "returned")) require(border(frame) == maps, "host map " + frame);
            if (phase.equals("rejoin")) {
                require(border("witness") && !border("RUN"), "map outside or inside field");
                if (Files.exists(dir.resolve("RESUME.png"))) require(!border("RESUME"), "map on return");
            } else {
                require(!border("ENTER"), "map at entry");
                require(!border(!peers || phase.equals("apart") ? "OBSERVE" : "REVEAL"), "map in field");
                if (!phase.equals("apart")) require(!border("CROSS"), "map at exit");
            }
        }
        if (!maps) return;
        var report = new StringBuilder();
        for (var c : FieldNavigation.Channel.values()) {
            if (after) require(c.allowed() > hostCalls[c.ordinal()] && c.blocked() > 0,
                    "missing navigation boundary " + c + " " + c.allowed() + "/" + c.blocked());
            else hostCalls[c.ordinal()] = c.allowed();
            report.append(c).append('\t').append(hostCalls[c.ordinal()]).append('\t')
                    .append(c.blocked()).append('\t').append(c.allowed()).append('\n');
        }
        if (after) write("navigation.tsv", report.toString().stripTrailing());
    }

    ControlExercise(Path dir, MotionKeys keys, boolean personal, String phase) {
        var home = Path.of("").toAbsolutePath();
        this.phase = phase;
        peers = !phase.equals("controls");
        hostUi = peers ? null : new HostUiExercise();
        editors = !peers && Boolean.getBoolean("mceft.trial.editors") ? new EditorExercise(dir) : null;
        require(personal && dir.equals(peers ? home.resolve(phase) : home) && Files.isRegularFile(home.resolveSibling("field")),
                "Use the isolated launcher with the personal test profile");
        this.dir = dir;
        this.previous = phase.equals("second") || Files.isRegularFile(home.resolveSibling("revisit"));
        this.keys = keys;
    }

    private static void require(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("C15 " + reason);
    }

    private static String settings(Minecraft mc) {
        return String.join("\n", Arrays.stream(mc.options.keyMappings)
                .map(k -> k.getName() + "\t" + k.getKey().getName()).sorted().toList());
    }

    static String queues(Minecraft mc) {
        return String.join("\t", Arrays.stream(mc.options.keyMappings).map(k -> {
            var raw = (FieldKeyRead) k;
            return k.getName() + "=" + raw.field$held() + "/" + raw.field$pending();
        }).sorted().toList());
    }

    static void key(int code, int action) {
        var mc = Minecraft.getInstance();
        mc.keyboardHandler.keyPress(mc.getWindow().getWindow(), code, 0, action, 0);
    }

    void walk(boolean down) { key(GLFW_KEY_W, down ? GLFW_PRESS : GLFW_RELEASE); }

    void tap(int code) {
        key(code, GLFW_PRESS);
        key(code, GLFW_RELEASE);
    }

    static void button(int button, int action, int mods) {
        var mc = Minecraft.getInstance();
        ((FieldMouseFeed) mc.mouseHandler).field$buttonEvent(mc.getWindow().getWindow(), button, action, mods);
    }

    static void scroll(double amount) {
        var mc = Minecraft.getInstance();
        ((FieldMouseFeed) mc.mouseHandler).field$scrollEvent(mc.getWindow().getWindow(), 0, amount);
    }

    private void picture(Minecraft mc, String title) throws IOException {
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(dir.resolve(title + ".png"));
        }
    }

    private void write(String file, String content) throws IOException {
        Files.writeString(dir.resolve(file), content + "\n", StandardOpenOption.CREATE_NEW);
    }

    private boolean hostCursor(Minecraft mc) {
        // Minecraft deliberately skips grabMouse() for a background window. Never force OS focus.
        LogUtils.getLogger().info("C17 host cursor step={} foreground={} grabbed={}",
                hostStep, mc.isWindowActive(), mc.mouseHandler.isMouseGrabbed());
        return mc.mouseHandler.isMouseGrabbed() || peers && !mc.isWindowActive();
    }

    boolean host(Minecraft mc, boolean after) throws IOException {
        // A background screen can close without recapturing the pointer. Do not feed single-client
        // hotkeys until the window is active. An observer in the paired replay can stay in the background.
        if (!peers && !mc.isWindowActive()) return false;
        if (delay-- > 0) return false;
        require(!FieldNavigation.inField(), "navigation still blocked in host world");
        if (hostStep == 0) {
            if (mc.screen != null || mc.getOverlay() != null || !after && mc.player.tickCount < 220) return false;
            require(!FieldInput.owns(), "still routing field keys");
            if (!after) {
                saved = settings(mc);
                write("keys.tsv", saved);
                write("mods.tsv", String.join("\n", ModList.get().getMods().stream()
                        .map(m -> m.getModId() + "\t" + m.getVersion()).sorted().toList()));
            }
            require(saved.equals(settings(mc)), "host bindings changed on return");
            require(hostCursor(mc), "host cursor not restored");
            if (editors != null) editors.outside(after);
            picture(mc, after ? "returned" : "outside");
            int selected = mc.player.getInventory().selected;
            scroll(1);
            require(mc.player.getInventory().selected != selected, "host wheel blocked");
            scroll(-1);
            require(mc.player.getInventory().selected == selected, "host wheel did not reverse");
            var before = queues(mc);
            key(GLFW_KEY_R, GLFW_PRESS);
            require(!before.equals(queues(mc)), "host R blocked");
            key(GLFW_KEY_R, GLFW_RELEASE);
        } else if (hostStep == 1) {
            require(mc.screen != null && mc.screen.getClass().getName().endsWith("$GuapiScreen"), "CAD did not open");
            mc.screen.onClose();
            tap(GLFW_KEY_E);
        } else if (hostStep == 2) {
            require(mc.screen instanceof InventoryScreen, "host inventory blocked");
            if (editors != null) {
                button(GLFW_MOUSE_BUTTON_MIDDLE, GLFW_PRESS, 0);
                button(GLFW_MOUSE_BUTTON_MIDDLE, GLFW_RELEASE, 0);
                require(mc.screen instanceof InventoryScreen, "input displaced host inventory");
            }
            picture(mc, after ? "HOME" : "LOBBY");
            mc.player.closeContainer();
        } else if (maps && hostStep == 3) {
            if (!after && !previous) key(GLFW_KEY_B, GLFW_PRESS);
        } else if (maps && hostStep == 4) {
            if (!after && !previous) {
                key(GLFW_KEY_B, GLFW_RELEASE);
                require(mc.screen != null && mc.screen.getClass().getSimpleName().equals("GuiAddWaypoint"), "no marker editor");
                for (char c : "M3Saved".toCharArray()) mc.screen.charTyped(c, 0);
                picture(mc, "marker");
                mc.screen.keyPressed(GLFW_KEY_ENTER, 0, 0);
            }
        } else if (maps && hostStep == 5) {
            require(mc.screen == null, "unconfirmed waypoint");
            key(GLFW_KEY_M, GLFW_PRESS);
        } else if (maps && hostStep == 6) {
            key(GLFW_KEY_M, GLFW_RELEASE);
            var name = mc.screen == null ? "none" : mc.screen.getClass().getName();
            require(name.startsWith("xaero.map.gui.GuiMap"), "host map did not open " + name);
            picture(mc, after ? "mapBack" : "mapBefore");
            mc.screen.onClose();
        } else {
            navigation(after);
            if (editors != null) editors.finish(after);
            if (hostUi != null) {
                hostUi.host(mc, after);
                if (after) {
                    write("host-ui.tsv", hostUi.verify());
                    if (FieldHud.CHECK_EFFECTS) write("host-effects.tsv", hostUi.effects());
                }
            }
            require(mc.screen == null, "unclosed host screen " + mc.screen);
            require(hostCursor(mc), "host cursor not recaptured");
            require(saved.equals(settings(mc)), "host bindings changed after input");
            if (!after) beforeNames = FieldNames.host();
            else {
                require(peers ? tested > 0 : checkedBag && tested > 5, "incomplete controls");
                write("controls.ok", "PERSONAL host field " + (peers ? "peers" : "bag") + " host");
                if (peers) {
                    int restored = FieldNames.host() - beforeNames;
                    write("names.tsv", beforeNames + "\t" + FieldNames.blocked() + "\t"
                            + FieldNames.unexpected() + "\t" + restored);
                    LogUtils.getLogger().info("C17 names before={} blocked={} drawnInField={} restored={}",
                            beforeNames, FieldNames.blocked(), FieldNames.unexpected(), restored);
                }
            }
            return true;
        }
        delay = hostStep == 5 ? 25 : 6;
        hostStep++;
        return false;
    }

    void enter(Minecraft mc) {
        require(input == null, "double activation");
        if (phase.equals("rejoin")) tested = 0;
        input = new FieldInput(mc.player, keys);
        hostStep = 0;
    }

    void release() {
        if (input != null) {
            input.close();
            input = null;
        }
    }

    void update() { input.update(); }

    void sample(Minecraft mc, double x) { hostUi.sample(mc, x); }
    boolean paused() { return input.paused(); }
    boolean interrupted() { return input.takeInterruption(); }
    void bag(boolean open) { input.bag(open); }
    long time() { return input.time(); }

    void peerKeys(Minecraft mc) {
        if (++tested > 1) return;
        require(FieldNavigation.inField() && FieldInput.owns() && mc.screen == null, "peer outside field");
        var before = queues(mc);
        for (int code : new int[]{GLFW_KEY_M, GLFW_KEY_U, GLFW_KEY_B, GLFW_KEY_R, GLFW_KEY_KP_ADD})
            tap(code);
        require(before.equals(queues(mc)), "peer shortcut leaked");
    }

    void seeHost(Minecraft mc, boolean opened) throws IOException {
        require(!FieldNavigation.inField() && !FieldInput.owns() && saved.equals(settings(mc)), "host interfered");
        if (!opened) {
            picture(mc, "witness");
            int slot = mc.player.getInventory().selected;
            scroll(-1);
            require(mc.player.getInventory().selected != slot, "witness wheel blocked");
            scroll(1);
            require(mc.player.getInventory().selected == slot, "witness wheel stuck");
            key(GLFW_KEY_M, GLFW_PRESS);
        } else {
            key(GLFW_KEY_M, GLFW_RELEASE);
            require(mc.screen != null && mc.screen.getClass().getName().startsWith("xaero.map.gui.GuiMap"),
                    "witness lost map access");
            picture(mc, "witnessMap");
            mc.screen.onClose();
        }
    }

    boolean checkKeys(Minecraft mc) {
        require(FieldInput.owns() && mc.screen == null, "lost focus to external mod");
        if (!mc.isWindowActive()) return false;
        require(FieldNavigation.inField(), "unrestricted field");
        if (++tested == 1) {
            hostUi.field(mc);
            if (editors != null) editors.exercise(mc, this, false);
            int slot = mc.player.getInventory().selected;
            var host = queues(mc);
            for (int code : new int[] {GLFW_KEY_R, GLFW_KEY_U, GLFW_KEY_M, GLFW_KEY_B, GLFW_KEY_KP_ADD, GLFW_KEY_E,
                    GLFW_KEY_I, GLFW_KEY_RIGHT_SHIFT, GLFW_KEY_1, GLFW_KEY_T}) {
                key(code, GLFW_PRESS);
                require(host.equals(queues(mc)), "key leaked on press " + code);
                key(code, GLFW_REPEAT);
                key(code, GLFW_RELEASE);
                require(host.equals(queues(mc)), "key leaked on release " + code);
            }
            button(2, GLFW_PRESS, 0);
            require(keys.looking(), "middle mouse did not engage");
            button(2, GLFW_RELEASE, 0);
            require(!keys.looking(), "middle mouse held after release");
            scroll(-.5);
            scroll(-.5);
            scroll(1);
            var sample = keys.sample(time());
            require(sample.actions().equals(List.of(RIGHT, SLOWER, FASTER)), "expected lean and wheel " + sample);
            require(mc.player.getInventory().selected == slot && host.equals(queues(mc)), "host wheel or buttons leaked");
            // Press W across a focus boundary. Neither the previous press nor an OS repeat should move the body.
            walk(true);
            boolean focused = mc.isWindowActive();
            try {
                mc.setWindowActive(false);
                require(keys.sample(time()).equals(MotionInput.STOP), "focus loss did not block movement");
                mc.setWindowActive(true);
            } finally {
                mc.setWindowActive(focused);
            }
            key(GLFW_KEY_W, GLFW_REPEAT);
            require(keys.sample(time()).equals(MotionInput.IDLE), "stuck key after focus change");
            walk(false);
            LogUtils.getLogger().info("C15 field queues unchanged, personal lean, wheel, middle mouse and focus passed");
        }
        return tested >= 12;
    }

    void checkPaper(Minecraft mc) {
        require(mc.screen instanceof PaperScreen, "missing bag screen");
        hostUi.field(mc);
        if (editors != null) editors.exercise(mc, this, true);
        var before = queues(mc);
        tap(GLFW_KEY_R);
        tap(GLFW_KEY_U);
        require(before.equals(queues(mc)) && mc.screen instanceof PaperScreen, "host input from paper screen");
    }

    void inspectBag(Minecraft mc, double x) {
        if (Double.isNaN(stopped)) {
            stopped = x;
            var before = queues(mc);
            walk(true);
            tap(GLFW_KEY_DELETE);
            require(!keys.takeDiscard(), "default discard in personal profile");
            key(GLFW_KEY_LEFT_CONTROL, GLFW_PRESS);
            button(1, GLFW_PRESS, GLFW_MOD_CONTROL);
            button(1, GLFW_RELEASE, GLFW_MOD_CONTROL);
            key(GLFW_KEY_LEFT_CONTROL, GLFW_RELEASE);
            require(keys.takeDiscard() && !keys.takeDiscard() && before.equals(queues(mc)), "discard chord not isolated");
            walk(false);
        }
        require(Math.abs(stopped - x) < .001 && keys.sample(time()).equals(MotionInput.STOP), "moving with bag open");
        checkedBag = true;
    }
}
