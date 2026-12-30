package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.world.item.Items;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.ScreenEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** The host selects the screen. A client cannot request the inbox while the mandatory tray is active. */
final class ReturnClient {
    private final long until = Util.getMillis() + 215_000;
    private final ReturnExercise exercise;
    private final Path dir;
    private final String phase;
    private Screen active, next;
    private boolean done;
    private int frames;
    private long after;

    ReturnClient(IEventBus bus, Path dir, String phase, boolean personal) {
        var home = Minecraft.getInstance().gameDirectory.toPath().toAbsolutePath().normalize();
        if (!personal || !dir.equals(home.resolve(phase)) || !Files.isRegularFile(home.resolveSibling("field")))
            throw new IllegalStateException("Required personal bindings on local pack copy");
        this.dir = dir;
        this.phase = phase;
        exercise = new ReturnExercise(dir, phase);
        bus.addListener((RegisterPayloadHandlersEvent event) -> {
            ReturnWire.register(event, (p, m) -> {}, this::letter);
            TransferWire.register(event, (p, m) -> {}, this::tray);
        });
        NeoForge.EVENT_BUS.addListener(this::tick);
        NeoForge.EVENT_BUS.addListener((RenderFrameEvent.Post event) -> {
            var mc = Minecraft.getInstance();
            if (active != null && active == mc.screen && mc.getOverlay() == null) frames++;
        });
        NeoForge.EVENT_BUS.addListener((ScreenEvent.Opening event) -> {
            if (done || !(active instanceof TransferScreen) || Minecraft.getInstance().level == null) return;
            var target = event.getNewScreen();
            if ((next == null || target != next) && target != active && !(target instanceof DisconnectedScreen)
                    && !(target instanceof TitleScreen)) event.setCanceled(true);
        });
    }

    private void letter(ReturnWire.Page page) {
        if (done || next != null) return;
        if (active instanceof ReturnScreen screen) {
            if (!page.follows(screen.page())) return;
            screen.accept(page);
        } else {
            if (!page.follows(null) || active instanceof TransferScreen s && (!s.page().done() || !s.waiting())) return;
            next = new ReturnScreen(page, PacketDistributor::sendToServer);
        }
        frames = 0;
    }

    private void tray(TransferWire.Page page) {
        if (done || next != null || !page.remaining().isEmpty() || page.payment()!=0) return;
        if (active instanceof TransferScreen screen) {
            if (!page.follows(screen.page())) return;
            screen.accept(page);
        } else {
            if (!page.follows(null) || !page.sorting() || active instanceof ReturnScreen s && !s.waiting()) return;
            next = new TransferScreen(page, PacketDistributor::sendToServer, true);
        }
        frames = 0;
    }

    private void tick(ClientTickEvent.Post event) {
        if (done) return;
        var mc = Minecraft.getInstance();
        try {
            if (mc.screen instanceof DisconnectedScreen || Util.getMillis() > until)
                throw new IllegalStateException("Mail interrupted");
            if (mc.level == null || mc.player == null || mc.getOverlay() != null) return;
            if (next != null) {
                if (active == null) {
                    if (mc.screen != null || !mc.player.getMainHandItem().is(Items.DIAMOND)) return;
                    after = Util.getMillis() + 12_000;
                }
                mc.setScreen(next);
                active = next;
                next = null;
                frames = 0;
                return;
            }
            if (active == null) return;
            if (mc.screen != active) throw new IllegalStateException("Bypassed return screen");
            if (frames < 3 || Util.getMillis() < after || (active instanceof TransferScreen t ? t.waiting()
                    : ((ReturnScreen) active).waiting())) return;
            frames = 0;
            if (!exercise.step(mc, active)) return;
            if (!mc.player.getMainHandItem().is(Items.DIAMOND) || mc.player.getMainHandItem().getCount()!=11
                    || !mc.player.getOffhandItem().is(Items.BOOK) || !mc.player.getInventory().getItem(38).is(Items.LEATHER_CHESTPLATE))
                throw new IllegalStateException("Changed host inventory");
            Files.writeString(dir.resolve("peer.ok"), phase, StandardOpenOption.CREATE_NEW);
            done = true;
            LogUtils.getLogger().info("Mail client PASS {} personal=true", phase);
            PeerClient.leave(mc);
        } catch (Exception | AssertionError failure) {
            done = true;
            LogUtils.getLogger().error("Mail client failed {}", phase, failure);
            mc.stop();
        }
    }
}
