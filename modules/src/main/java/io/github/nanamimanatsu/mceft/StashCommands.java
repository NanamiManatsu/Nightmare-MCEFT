package io.github.nanamimanatsu.mceft;

import com.mojang.brigadier.arguments.StringArgumentType;
import io.github.nanamimanatsu.mceft.audio.InventoryAudio.Cue;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.concurrent.CompletableFuture;

@EventBusSubscriber(modid = Mceft.ID, value = Dist.CLIENT)
public final class StashCommands {
    @SubscribeEvent
    public static void mapHud(RenderGuiEvent.Post event) {
        MapCommands.render(event.getGuiGraphics());
    }

    @SubscribeEvent
    public static void show(ClientTickEvent.Post event) {
        var mc = Minecraft.getInstance();
        MapCommands.tick(mc);
        EnvironmentCommands.tick(mc);
        AudioPreviewCommands.tick(mc);
        if (mc.player != null && mc.screen == null && Mceft.INBOX.showing() && Mceft.INBOX.view() != null) {
            var screen = new StashScreen();
            mc.setScreen(screen);
            if (mc.screen == screen) screen.opened();
            else Mceft.INBOX.hideScreen();
        }
        if (mc.screen instanceof StashScreen && Mceft.INBOX.takePlacement()) {
            AudioPreviewCommands.ui(Cue.PLACE);
        }
    }

    @SubscribeEvent
    public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        AudioPreviewCommands.stop();
        MapCommands.clear();
        Mceft.PREVIEW = null;
        Mceft.ENVIRONMENT.clear();
        Mceft.INBOX.clear();
    }

    @SubscribeEvent
    public static void reload(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((barrier, manager, prepareProfiler, applyProfiler, prepare, apply) ->
                CompletableFuture.supplyAsync(AudioPreviewCommands::loadBank, prepare)
                        .thenCompose(barrier::wait)
                        .thenAcceptAsync(AudioPreviewCommands::installBank, apply));
    }

    @SubscribeEvent
    public static void register(RegisterClientCommandsEvent event) {
        var connection = Minecraft.getInstance().getConnection();
        if (connection == null || !connection.hasChannel(StashChannel.Request.TYPE)
                || !connection.hasChannel(StashChannel.Response.TYPE)) return;
        event.getDispatcher().register(Commands.literal("mceft")
                .then(AudioPreviewCommands.commands())
                .then(EnvironmentCommands.commands())
                .then(MapCommands.commands())
                .then(Commands.argument("operation", StringArgumentType.greedyString()).executes(ctx -> {
                    String command = StringArgumentType.getString(ctx, "operation").trim();
                    if (command.length() > StashChannel.COMMAND_LIMIT) return 0;
                    if ("leave".equals(command)) AudioPreviewCommands.stop();
                    try {
                        PacketDistributor.sendToServer(command.equals("stash")
                                ? Mceft.INBOX.openScreen() : Mceft.INBOX.begin(command));
                        return 1;
                    } catch (IllegalStateException ex) {
                        ctx.getSource().sendFailure(Component.literal("请先执行 /mceft enter"));
                        return 0;
                    }
                })));
    }

    private StashCommands() {}
}
