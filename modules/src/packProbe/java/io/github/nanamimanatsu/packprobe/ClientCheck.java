package io.github.nanamimanatsu.packprobe;

import io.github.nanamimanatsu.packprobe.mixin.KeyState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.nio.file.Files;

@EventBusSubscriber(modid = PackCheck.ID, value = Dist.CLIENT)
public final class ClientCheck {
    private enum Phase { JOIN, CHAT, BEFORE, OPEN, CLOSE, STASH, ROTATED, MOVED, ACTIONS, BACK, CHAT_BACK, AFTER, RETURN,
        WATCH, WATCH_CHAT, WATCH_R, WATCH_OPEN, WATCH_CLOSE, SWITCH, FINISH, DONE }
    private static final DuoClient duo = PackCheck.DUO ? new DuoClient() : null;

    @SubscribeEvent
    public static void layer(net.neoforged.neoforge.client.event.RenderGuiLayerEvent.Post event) {
        if (duo != null && phase == Phase.WATCH && net.neoforged.neoforge.client.gui.VanillaGuiLayers.HOTBAR.equals(event.getName()))
            duo.hotbar();
    }

    private static long frames;

    @SubscribeEvent
    public static void rendered(net.neoforged.neoforge.client.event.RenderFrameEvent.Post event) {
        var mc = Minecraft.getInstance();
        if (mc.getOverlay() == null && mc.screen != null) frames++;
    }

    private static StashPlayback inventory;
    private static boolean equipped;
    private static Phase phase = Phase.JOIN;
    private static int ticks;
    private static boolean paired;
    private static String keys;
    private static final StringBuilder trace = new StringBuilder();
    private static String lastScreen = "";

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        String screen = mc.screen == null ? "-" : mc.screen.getClass().getName();
        if (!screen.equals(lastScreen)) {
            lastScreen = screen;
            System.out.println("C11 " + phase + " " + screen);
        }
        if (phase == Phase.DONE || mc.getOverlay() != null) return;
        if (++ticks > (duo != null ? 1800 : 900)) {
            screenshot(mc, "timeout");
            mc.stop();
            return;
        }
        if (mc.player == null || mc.level == null || mc.getConnection() == null || ticks < 10) return;
        switch (phase) {
            case JOIN -> {
                if (mc.screen != null || mc.player.tickCount < 230) return;
                if (duo != null) duo.outside(mc);
                paired = PackCheck.recordMods();
                var target = mc.getMainRenderTarget();
                PackCheck.write("pixels", target.width + "x" + target.height);
                equipped = Files.exists(PackCheck.ROOT.resolve("equipped"));
                if (equipped || Files.exists(PackCheck.ROOT.resolve("inventory")))
                    inventory = new StashPlayback(mc, equipped);
                keys = mappings(mc);
                PackCheck.write("keys.tsv", keys);
                PackCheck.write("packs.txt", String.join("\n", mc.getResourcePackRepository().getSelectedIds()));
                press(mc, GLFW.GLFW_KEY_4);
                press(mc, GLFW.GLFW_KEY_T);
                next(Phase.CHAT);
            }
            case CHAT -> {
                if (!(mc.screen instanceof ChatScreen)) return;
                closeChat(mc, 3);
                next(Phase.BEFORE);
            }
            case BEFORE -> {
                record(mc, "settled");
                if (mc.screen != null) mc.screen.onClose();
                press(mc, GLFW.GLFW_KEY_E);
                next(Phase.OPEN);
            }
            case OPEN -> {
                if (!(mc.screen instanceof InventoryScreen)) return;
                screenshot(mc, "inventory");
                mc.player.closeContainer();
                next(Phase.CLOSE);
            }
            case CLOSE -> {
                if (mc.screen != null) return;
                if (!paired) next(Phase.BACK);
                else if (duo != null && !duo.first) next(Phase.WATCH);
                else openStash(mc);
            }
            case STASH -> {
                if (!screen.equals("io.github.nanamimanatsu.mceft.StashScreen")) return;
                screenshot(mc, "stash");
                if (equipped) {
                    next(Phase.ACTIONS);
                    return;
                }
                moveBag(mc);
                checkR(mc);
                next(Phase.ROTATED);
            }
            case ROTATED -> {
                if (duo != null && !duo.hold(mc)) return;
                record(mc, "settled");
                screenshot(mc, "drag");
                if (!mc.screen.mouseReleased(gridX(mc, 4), gridY(mc, 6), 0))
                    throw new IllegalStateException("No bag held");
                next(Phase.MOVED);
            }
            case MOVED -> {
                screenshot(mc, "moved");
                if (inventory != null) next(Phase.ACTIONS);
                else leave(mc);
            }
            case ACTIONS -> {
                try {
                    if (inventory.tick(frames)) leave(mc);
                } catch (IllegalStateException failure) {
                    failure.printStackTrace();
                    PackCheck.write("failed", failure.toString());
                    next(Phase.DONE);
                    mc.level.disconnect();
                    mc.disconnect(new TitleScreen());
                    mc.stop();
                }
            }
            case BACK -> {
                if (mc.screen != null) return;
                if (!mc.mouseHandler.isMouseGrabbed() || mc.player.getInventory().selected != 3)
                    throw new IllegalStateException("Hotbar or cursor changed in stash");
                press(mc, GLFW.GLFW_KEY_1);
                press(mc, GLFW.GLFW_KEY_T);
                next(Phase.CHAT_BACK);
            }
            case CHAT_BACK -> {
                if (!(mc.screen instanceof ChatScreen)) return;
                closeChat(mc, 0);
                next(Phase.AFTER);
            }
            case AFTER -> {
                record(mc, "settled");
                if (mc.screen != null) mc.screen.onClose();
                press(mc, GLFW.GLFW_KEY_E);
                next(Phase.RETURN);
            }
            case RETURN -> {
                if (!(mc.screen instanceof InventoryScreen)) return;
                if (!keys.equals(mappings(mc))) throw new IllegalStateException("Key assignment changed");
                mc.player.closeContainer();
                if (duo != null) {
                    duo.outside(mc);
                    PackCheck.write("returned", "host");
                    next(duo.first ? Phase.WATCH : Phase.FINISH);
                } else finish(mc);
            }
            case WATCH -> {
                if (!duo.watching(mc)) return;
                screenshot(mc, "host");
                press(mc, GLFW.GLFW_KEY_1);
                press(mc, GLFW.GLFW_KEY_T);
                next(Phase.WATCH_CHAT);
            }
            case WATCH_CHAT -> {
                if (!(mc.screen instanceof ChatScreen)) return;
                duo.outside(mc);
                closeChat(mc, 0);
                next(Phase.WATCH_R);
            }
            case WATCH_R -> {
                record(mc, "settled");
                if (mc.screen != null) mc.screen.onClose();
                press(mc, GLFW.GLFW_KEY_E);
                next(Phase.WATCH_OPEN);
            }
            case WATCH_OPEN -> {
                if (!(mc.screen instanceof InventoryScreen)) return;
                duo.outside(mc);
                screenshot(mc, "hostInventory");
                mc.player.closeContainer();
                press(mc, GLFW.GLFW_KEY_4);
                next(Phase.WATCH_CLOSE);
            }
            case WATCH_CLOSE -> {
                duo.observed(mc);
                next(duo.first ? Phase.FINISH : Phase.SWITCH);
            }
            case SWITCH -> {
                if (duo.signalled("returned")) openStash(mc);
            }
            case FINISH -> {
                if (!duo.signalled("returned")) return;
                duo.outside(mc);
                finish(mc);
            }
        }
    }

    private static void openStash(Minecraft mc) {
        mc.getConnection().sendCommand("mceft stash");
        next(Phase.STASH);
    }

    private static void finish(Minecraft mc) {
        if (!keys.equals(mappings(mc))) throw new IllegalStateException("Key assignment changed");
        next(Phase.DONE);
        PackCheck.write("r.tsv", trace.toString().strip());
        PackCheck.write("passed", paired ? "R E stash drag R Esc R E" : "R E R E");
        mc.level.disconnect();
        mc.disconnect(new TitleScreen());
        mc.stop();
    }

    private static void closeChat(Minecraft mc, int expectedSlot) {
        if (mc.mouseHandler.isMouseGrabbed() || mc.player.getInventory().selected != expectedSlot)
            throw new IllegalStateException("Chat and hotbar not restored");
        press(mc, GLFW.GLFW_KEY_ESCAPE);
        if (mc.screen != null) throw new IllegalStateException("Chat did not close");
        checkR(mc);
    }

    private static void leave(Minecraft mc) {
        press(mc, GLFW.GLFW_KEY_ESCAPE);
        next(Phase.BACK);
    }

    private static double scale(Minecraft mc) {
        return Math.min(mc.screen.width / 1920.0, mc.screen.height / 1080.0);
    }

    private static double gridX(Minecraft mc, int column) {
        return (mc.screen.width - 1920 * scale(mc)) / 2 + (1265 + 63 * (column + 0.5)) * scale(mc);
    }

    private static double gridY(Minecraft mc, int row) {
        return Math.max(0, (mc.screen.height - 1200 * scale(mc)) / 2) + (79 + 63 * (row + 0.5)) * scale(mc);
    }

    private static void moveBag(Minecraft mc) {
        // Grab the lower left of the 2x3 pack. After one clockwise turn this corner becomes the upper left.
        double x = gridX(mc, 0), y = gridY(mc, 2);
        double tx = gridX(mc, 4), ty = gridY(mc, 6);
        if (!mc.screen.mouseClicked(x, y, 0) || !mc.screen.mouseDragged(tx, ty, 0, tx - x, ty - y))
            throw new IllegalStateException("Bag did not enter drag");
    }

    private static String record(Minecraft mc, String moment) {
        String state = String.join("\t", Arrays.stream(mc.options.keyMappings)
                .filter(k -> k.getKey().getName().equals("key.keyboard.r"))
                .map(k -> {
                    var key = (KeyState) k;
                    return k.getName() + "=" + key.mceftCheck$held() + "/" + key.mceftCheck$pending();
                }).sorted().toList());
        trace.append(phase).append('\t').append(moment).append('\t')
                .append(mc.screen == null ? "-" : mc.screen.getClass().getName())
                .append('\t').append(state).append('\n');
        return state;
    }

    private static void checkR(Minecraft mc) {
        var initial = record(mc, "initial");
        long window = mc.getWindow().getWindow();
        mc.keyboardHandler.keyPress(window, GLFW.GLFW_KEY_R, 0, GLFW.GLFW_PRESS, 0);
        var down = record(mc, "press");
        mc.keyboardHandler.keyPress(window, GLFW.GLFW_KEY_R, 0, GLFW.GLFW_RELEASE, 0);
        var up = record(mc, "release");
        if (phase == Phase.STASH && (!initial.equals(down) || !initial.equals(up)))
            throw new IllegalStateException("Stash rotation changed another key queue");
        if (phase != Phase.STASH && down.equals(initial))
            throw new IllegalStateException("No normal R response outside the stash");
    }

    private static void next(Phase value) {
        System.out.println("C11 " + phase + " -> " + value);
        phase = value;
        ticks = 0;
    }

    private static String mappings(Minecraft mc) {
        return String.join("\n", Arrays.stream(mc.options.keyMappings)
                .map(k -> k.getName() + "\t" + k.getKey().getName()).sorted().toList());
    }

    static void press(Minecraft mc, int key) {
        long window = mc.getWindow().getWindow();
        mc.keyboardHandler.keyPress(window, key, 0, GLFW.GLFW_PRESS, 0);
        mc.keyboardHandler.keyPress(window, key, 0, GLFW.GLFW_RELEASE, 0);
    }

    static void screenshot(Minecraft mc, String name) {
        try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
            image.writeToFile(PackCheck.WORK.resolve(name + ".png"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private ClientCheck() {}
}
