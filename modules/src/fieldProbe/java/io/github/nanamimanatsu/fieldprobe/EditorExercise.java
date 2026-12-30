package io.github.nanamimanatsu.fieldprobe;


import io.github.nanamimanatsu.fieldprobe.mixin.FieldMouseFeed;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import static org.lwjgl.glfw.GLFW.*;

/** Optional single-client replay. Look at the blueprint library's input as well as vanilla mappings. */
public final class EditorExercise {
    public enum Feed {
        KEY, CLICK, WHEEL;
        private int calls;

        public void delivered() { calls++; }
    }

    private record Counts(int keys, int clicks, int wheel) {
        static Counts read() {
            return new Counts(Feed.KEY.calls, Feed.CLICK.calls, Feed.WHEEL.calls);
        }

        String host(Counts before) {
            check(keys > before.keys && clicks > before.clicks && wheel > before.wheel,
                    "No host input observer " + before + " -> " + this);
            return (keys - before.keys) + "\t" + (clicks - before.clicks) + "\t" + (wheel - before.wheel);
        }
    }

    private final Path dir;
    private String baseline, before;
    private Counts start;
    private int field, paper;
    private CompletableFuture<Void> loading;
    private List<String> selected;
    private Screen page;
    private int settled;
    private long stableSince, lastFrame;
    private boolean restored;

    EditorExercise(Path dir) { this.dir = dir; }

    private static void check(boolean ok, String reason) {
        if (!ok) throw new IllegalStateException("Editor checks: " + reason);
    }

    private static Object read(Object object, String name) throws ReflectiveOperationException {
        return object.getClass().getMethod(name).invoke(object);
    }

    // Read the running registry. The independent bindings are not in Options.keyMappings.
    private static String bindings() {
        try {
            var type = Class.forName("fi.dy.masa.malilib.event.InputEventHandler");
            var manager = type.getMethod("getKeybindManager").invoke(null);
            var rows = new ArrayList<String>();
            for (var group : (List<?>) read(manager, "getKeybindCategories")) {
                for (var hotkey : (List<?>) read(group, "getHotkeys")) {
                    var binding = read(hotkey, "getKeybind");
                    var settings = read(binding, "getSettings");
                    rows.add(String.join("\t", read(group, "getModName").toString(),
                            read(hotkey, "getName").toString(), read(binding, "getStringValue").toString(),
                            read(binding, "getDefaultStringValue").toString(), read(settings, "toJson").toString()));
                }
            }
            check(!rows.isEmpty(), "No independent bindings");
            rows.sort(String::compareTo);
            return String.join("\n", rows);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Check the installed blueprint keyboard API", e);
        }
    }

    void outside(boolean after) {
        start = Counts.read();
        if (!after) baseline = bindings();
        else stable();
    }

    void finish(boolean after) throws IOException {
        stable();
        String delta = Counts.read().host(start);
        if (after) {
            check(restored && field == 1 && paper == 3, "Skipped field or reload");
            write("blueprint.tsv", baseline);
            write("editors.tsv", "BEFORE\t" + before + "\nFIELD\t" + field + "\t" + paper +
                    "\nRELOAD\t" + selected.size() + "\nAFTER\t" + delta);
        } else before = delta;
    }

    private void write(String path, String text) throws IOException {
        Files.writeString(dir.resolve(path), text + "\n", StandardOpenOption.CREATE_NEW);
    }

    private void stable() {
        check(baseline.equals(bindings()), "Blueprint bindings changed");
    }

    void exercise(Minecraft mc, ControlExercise controls, boolean inBag) {
        var screen = mc.screen;
        var counters = Counts.read();
        var queues = ControlExercise.queues(mc);
        int slot = mc.player.getInventory().selected;
        check(inBag ? screen instanceof PaperScreen : screen == null, "Unexpected focus");
        for (int key : new int[] {GLFW_KEY_I, GLFW_KEY_J, GLFW_KEY_N, GLFW_KEY_R,
                GLFW_KEY_0, GLFW_KEY_RIGHT_SHIFT, GLFW_KEY_LEFT_ALT}) {
            ControlExercise.key(key, GLFW_PRESS);
            check(queues.equals(ControlExercise.queues(mc)), "External press " + key);
            ControlExercise.key(key, GLFW_REPEAT);
            ControlExercise.key(key, GLFW_RELEASE);
        }
        ControlExercise.key(GLFW_KEY_M, GLFW_PRESS);
        controls.tap(GLFW_KEY_R);
        if (inBag) controls.tap(GLFW_KEY_C);
        ControlExercise.key(GLFW_KEY_M, GLFW_RELEASE);
        if (inBag) {
            ControlExercise.key(GLFW_KEY_A, GLFW_PRESS);
            controls.tap(GLFW_KEY_C);
            ControlExercise.key(GLFW_KEY_A, GLFW_RELEASE);
            for (int modifier : new int[] {GLFW_KEY_LEFT_ALT, GLFW_KEY_LEFT_CONTROL}) {
                ControlExercise.key(modifier, GLFW_PRESS);
                ControlExercise.scroll(-1);
                ControlExercise.scroll(1);
                ControlExercise.key(modifier, GLFW_RELEASE);
            }
        }
        ControlExercise.button(GLFW_MOUSE_BUTTON_MIDDLE, GLFW_PRESS, 0);
        ControlExercise.button(GLFW_MOUSE_BUTTON_MIDDLE, GLFW_RELEASE, 0);
        if (inBag) {
            ControlExercise.scroll(-.5);
            ControlExercise.scroll(-.5);
            ControlExercise.scroll(1);
            paper++;
        } else {
            field++;
        }
        check(mc.screen == screen && queues.equals(ControlExercise.queues(mc))
                && slot == mc.player.getInventory().selected, "Editor or toolbar took a field input");
        check(counters.equals(Counts.read()), "Blueprint input on " + (inBag ? "paper" : "field")
                + " " + counters + " -> " + Counts.read());
        stable();
    }

    void tab(Minecraft mc, double x, double y) {
        var mouse = mc.mouseHandler;
        var window = mc.getWindow();
        var feed = (FieldMouseFeed) mouse;
        double oldX = mouse.xpos(), oldY = mouse.ypos();
        var before = Counts.read();
        try {
            feed.field$moveEvent(window.getWindow(), x * window.getScreenWidth() / window.getGuiScaledWidth(),
                    y * window.getScreenHeight() / window.getGuiScaledHeight());
            ControlExercise.button(GLFW_MOUSE_BUTTON_LEFT, GLFW_PRESS, 0);
            ControlExercise.button(GLFW_MOUSE_BUTTON_LEFT, GLFW_RELEASE, 0);
        } finally {
            feed.field$moveEvent(window.getWindow(), oldX, oldY);
        }
        check(before.equals(Counts.read()), "Tab click reached editor");
    }

    boolean reload(Minecraft mc, ControlExercise controls) {
        if (loading == null) {
            page = mc.screen;
            check(page instanceof PaperScreen, "Missing chart during reload");
            selected = List.copyOf(mc.getResourcePackRepository().getSelectedIds());
            controls.frames.startReload();
            loading = mc.reloadResourcePacks();
            return false;
        }
        if (!loading.isDone() || mc.getOverlay() != null) return false;
        loading.join();
        if (settled == 0) controls.frames.finishReload();
        // A follow-up translation reload can take keyboard focus during the very first held Space.
        // Wait on the open chart instead. Samples stop while an overlay owns input.
        long now = net.minecraft.Util.getMillis();
        if (settled == 0 || now - lastFrame > 250) stableSince = now;
        lastFrame = now;
        if (++settled < 8 || now - stableSince < 2_000) return false;
        check(mc.screen == page && selected.equals(List.copyOf(mc.getResourcePackRepository().getSelectedIds())),
                "Screen or selected resources changed");
        exercise(mc, controls, true);
        restored = true;
        return true;
    }
}
