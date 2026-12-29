package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.DisconnectedScreen;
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

/** Only installed on the one-client, local distribution exercise. */
final class TransferClient {
    private final long until = Util.getMillis() + 215_000;
    private final TransferExercise exercise;
    private final String phase;
    private final Path dir;
    private TransferScreen screen;
    private boolean shown, done;
    private int frames;
    private long captureAfter;

    TransferClient(IEventBus bus, Path dir, String phase, boolean personal) {
        var home = Minecraft.getInstance().gameDirectory.toPath().toAbsolutePath().normalize();
        if (!personal || !dir.equals(home.resolve(phase)) || !Files.isRegularFile(home.resolveSibling("field")))
            throw new IllegalStateException("Expected a local client copy and personal bindings");
        this.dir = dir;
        this.phase = phase;
        exercise = new TransferExercise(dir, phase);
        bus.addListener((RegisterPayloadHandlersEvent event) ->
                TransferWire.register(event, (p, m) -> {}, this::receive));
        NeoForge.EVENT_BUS.addListener(this::tick);
        NeoForge.EVENT_BUS.addListener((RenderFrameEvent.Post event) -> {
            var mc = Minecraft.getInstance();
            if (shown && mc.screen == screen && mc.getOverlay() == null) frames++;
        });
        NeoForge.EVENT_BUS.addListener((ScreenEvent.Opening event) -> {
            if (!shown || done || screen.page().done() || Minecraft.getInstance().level == null) return;
            var next = event.getNewScreen();
            if (next != screen && !(next instanceof DisconnectedScreen) && !(next instanceof TitleScreen))
                event.setCanceled(true);
        });
    }

    private void receive(TransferWire.Page next) {
        if (done || !next.follows(screen == null ? null : screen.page())) return;
        if (screen == null) screen = new TransferScreen(next, m -> {
            exercise.sent(m);
            PacketDistributor.sendToServer(m);
        });
        else screen.accept(next);
        frames = 0;
    }

    private void tick(ClientTickEvent.Post event) {
        if (done) return;
        var mc = Minecraft.getInstance();
        try {
            if (mc.screen instanceof DisconnectedScreen || Util.getMillis() > until)
                throw new IllegalStateException("Transfer interrupted");
            if (screen == null || mc.level == null || mc.player == null || mc.getOverlay() != null) return;
            if (!shown) {
                if (mc.screen != null || !mc.player.getMainHandItem().is(Items.DIAMOND)) return;
                mc.setScreen(screen);
                shown = true;
                // Let the host's login, advancement and recipe notices finish without hiding them.
                captureAfter = Util.getMillis() + 12_000;
                return;
            }
            if (mc.screen != screen) throw new IllegalStateException("Transfer page was bypassed");
            if (screen.waiting() || frames < 3 || Util.getMillis() < captureAfter) return;
            frames = 0;
            if (!exercise.step(mc, screen)) return;
            if (!mc.player.getMainHandItem().is(Items.DIAMOND) || mc.player.getMainHandItem().getCount() != 11
                    || !mc.player.getOffhandItem().is(Items.BOOK) || !mc.player.getInventory().getItem(38).is(Items.LEATHER_CHESTPLATE))
                throw new IllegalStateException("Changed the host inventory");
            Files.writeString(dir.resolve("peer.ok"), phase, StandardOpenOption.CREATE_NEW);
            done = true;
            LogUtils.getLogger().info("SCAV client PASS {} personal=true", phase);
            PeerClient.leave(mc);
        } catch (Exception | AssertionError failure) {
            done = true;
            LogUtils.getLogger().error("SCAV client failed {}", phase, failure);
            mc.stop();
        }
    }
}
