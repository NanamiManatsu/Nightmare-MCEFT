package io.github.nanamimanatsu.fieldprobe;

import io.github.nanamimanatsu.mceft.FieldAudioTrace;
import io.github.nanamimanatsu.mceft.FieldFootsteps;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.world.item.Items;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

import static io.github.nanamimanatsu.fieldprobe.ControlExercise.key;
import static io.github.nanamimanatsu.fieldprobe.FieldProbe.check;
import static org.lwjgl.glfw.GLFW.*;

/** Opt-in check of the real manual dispatcher. Does not invoke server movement or change coordinates. */
final class ManualCheck {
    private enum Mode { IDLE, EXIT, DISCONNECT, MOTION, JUMP, DRAG, SOUND }
    final ManualMotionCheck motion;
    final ManualJumpCheck jump;
    final ManualSoundCheck sound;
    final FieldAudioTrace audio;
    private final long audioClockMs;
    private final StringBuilder contacts = new StringBuilder("ms\tseq\tsurface\tgait\town\tgain\tprimary\tsecondary\tgear\n");
    private final ManualDragCheck drag;
    private final Path dir;
    private final Mode mode;
    private int tick, stage, home;
    private long last;
    private boolean stopped, jumped, crouched;

    private ManualCheck(Path dir, Mode mode) {
        this.dir = dir;
        this.mode = mode;
        motion = mode == Mode.MOTION ? new ManualMotionCheck() : null;
        jump = mode == Mode.JUMP ? new ManualJumpCheck() : null;
        drag = mode == Mode.DRAG ? new ManualDragCheck() : null;
        sound = mode == Mode.SOUND ? new ManualSoundCheck() : null;
        audioClockMs = java.lang.management.ManagementFactory.getRuntimeMXBean().getUptime();
        audio = jump != null || sound != null
                ? new FieldAudioTrace(System.nanoTime(), System.getProperty("mceft.devAudio") != null) : null;
    }

    void heard(FieldFootsteps.Contact hit) {
        var mix = hit.mix();
        contacts.append(hit.elapsedMs()).append('\t').append(hit.sequence()).append('\t')
                .append(hit.surface()).append('\t').append(hit.gait()).append('\t')
                .append(hit.own()).append('\t').append(hit.gain()).append('\t')
                .append(mix.primary()).append('\t').append(mix.secondary()).append('\t').append(mix.gear()).append('\n');
    }

    static ManualCheck requested(Path dir) {
        String value = System.getProperty("mceft.manual.verify");
        return value == null ? null : new ManualCheck(dir, Mode.valueOf(value.toUpperCase(java.util.Locale.ROOT)));
    }

    static void tap(int code) {
        key(code, GLFW_PRESS);
        key(code, GLFW_RELEASE);
    }

    private void mark(Minecraft mc, String event, boolean capture) {
        try {
            Files.writeString(dir.resolve("manual-check.tsv"), event + "\t" + last + "\n",
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            if (capture) try (var image = Screenshot.takeScreenshot(mc.getMainRenderTarget())) {
                image.writeToFile(dir.resolve("manual-" + event + ".png"));
            }
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    private void decide(Minecraft mc, String label) {
        check(mc.screen instanceof ConfirmScreen, "missing manual confirmation");
        mc.screen.children().stream().filter(Button.class::isInstance).map(Button.class::cast)
                .filter(b -> b.getMessage().getString().equals(label) && b.active)
                .findFirst().orElseThrow().onPress();
        check(mc.screen == null, "manual dialog did not dismiss");
    }

    void step(Minecraft mc, PeerProtocol.Update view, FieldNotebook book) {
        last = view.ms();
        if (stopped || !mc.isWindowActive() || mc.getOverlay() != null) return;
        check(FieldInput.owns() && FieldNavigation.inField(), "manual control lease");
        tick++;
        if (tick == 10) {
            check(mc.screen == null && mc.player.getInventory().isEmpty(), "manual field leaked inventory");
            mark(mc, "start", true);
            tap(GLFW_KEY_TAB);
        } else if (tick == 14) {
            check(mc.screen instanceof PaperScreen, "manual bag did not open");
            mark(mc, "bag", true);
            var tab = ((PaperScreen) mc.screen).chartTab();
            check(mc.screen.mouseClicked(tab[0], tab[1], 0), "paper chart tab unreachable");
            mc.screen.mouseReleased(tab[0], tab[1], 0);
        } else if (tick == 22) {
            check(mc.screen instanceof PaperScreen && book.page().map(), "paper chart missing");
            mark(mc, "map", true);
            if (mode == Mode.DISCONNECT) {
                stopped = true;
                mark(mc, "disconnect", false);
                PeerClient.leave(mc);
            } else tap(GLFW_KEY_TAB);
        } else if (tick == 29) {
            check(mc.screen == null, "manual bag did not close");
            tap(GLFW_KEY_4);
        } else if (tick == 38) {
            check(book.page().compass(), "manual compass unavailable");
            mark(mc, "compass", true);
            tap(GLFW_KEY_4);
        } else if (tick > 44) {
            if (mode == Mode.IDLE) idle(mc, view);
            else if (mode == Mode.DRAG) {
                if (drag.advance(mc, book, event -> mark(mc, event, true))) walk(mc, view);
            } else if (mode == Mode.EXIT) walk(mc, view);
            else if (stage == 0 && last >= 12_000 && switch (mode) {
                case MOTION -> motion.advance(view);
                case JUMP -> jump.advance(mc, view);
                case SOUND -> sound.advance(mc, view);
                default -> false;
            }) {
                mark(mc, mode.name().toLowerCase(java.util.Locale.ROOT), false);
                tap(GLFW_KEY_F8);
                stage++;
            } else if (stage == 1) {
                decide(mc, "结束试走");
                mark(mc, "leave", false);
                stopped = true;
            }
        }
    }

    private void idle(Minecraft mc, PeerProtocol.Update view) {
        check(Math.abs(view.x() - 1.12) < .02 && Math.abs(view.z() - 7.5) < .02, "idle pilot moved");
        if (stage == 0) {
            key(GLFW_KEY_W, GLFW_PRESS);
            FieldInput.window(false);
            FieldInput.window(true);
            stage++;
        } else if (stage == 1 && last >= 5_000) {
            key(GLFW_KEY_W, GLFW_RELEASE);
            tap(GLFW_KEY_SPACE);
            stage++;
        } else if (stage == 2) {
            if (view.y() > 64.1) jumped = true;
            if (last >= 7_000) {
                check(jumped && Math.abs(view.y() - 64) < .01, "manual jump and landing");
                mark(mc, "jump", false);
                tap(GLFW_KEY_C);
                stage++;
            }
        } else if (stage == 3) {
            if (view.height() < .2) crouched = true;
            if (last >= 9_000) {
                check(crouched, "manual crouch");
                mark(mc, "crouch", true);
                tap(GLFW_KEY_C);
                stage++;
            }
        } else if (stage == 4 && last >= 31_000) {
            check(view.height() > .95, "manual stand");
            mark(mc, "idle", false);
            tap(GLFW_KEY_F8);
            stage++;
        } else if (stage == 5 && last >= 32_000) {
            mark(mc, "cancel", true);
            decide(mc, "继续");
            stage++;
        } else if (stage == 6 && last >= 33_000) {
            tap(GLFW_KEY_F8);
            stage++;
        } else if (stage == 7 && last >= 34_000) {
            decide(mc, "结束试走");
            mark(mc, "leave", false);
            stopped = true;
        }
    }

    private void walk(Minecraft mc, PeerProtocol.Update view) {
        if (stage == 0) {
            key(GLFW_KEY_W, GLFW_PRESS);
            stage++;
        } else if (stage == 1 && view.x() >= 4.4) {
            key(GLFW_KEY_W, GLFW_RELEASE);
            key(GLFW_KEY_A, GLFW_PRESS);
            stage++;
        } else if (stage == 2 && view.z() <= 6.55) {
            key(GLFW_KEY_A, GLFW_RELEASE);
            key(GLFW_KEY_W, GLFW_PRESS);
            mark(mc, "side", false);
            stage++;
        } else if (stage == 3 && view.x() >= 12.7) {
            key(GLFW_KEY_W, GLFW_RELEASE);
            stage++;
        } else if (stage == 4 && view.exitMs() >= 5_000) {
            check(view.z() > 5 && view.z() < 6.7, "off-axis walk lost");
            mark(mc, "exit", true);
            stopped = true;
        }
    }

    void home(Minecraft mc) {
        if (++home != 16) return;
        check(stopped && mode != Mode.DISCONNECT && !FieldInput.owns() && !FieldNavigation.inField()
                && mc.screen == null && mc.player.getMainHandItem().is(Items.DIAMOND)
                && mc.player.getMainHandItem().getCount() == 11, "manual home restoration");
        if (motion != null) motion.save(dir);
        if (jump != null) jump.save(dir);
        if (audio != null) try {
            Files.writeString(dir.resolve("manual-contacts.tsv"), contacts, StandardOpenOption.CREATE_NEW);
            if (sound != null) sound.save(dir);
            Files.writeString(dir.resolve("audio-uptime-ms.txt"), Long.toString(audioClockMs), StandardOpenOption.CREATE_NEW);
            audio.save(dir);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        mark(mc, "home", true);
        PeerClient.leave(mc);
    }
}
