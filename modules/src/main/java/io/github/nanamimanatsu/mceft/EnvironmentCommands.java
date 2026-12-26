package io.github.nanamimanatsu.mceft;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Locale;
import java.util.UUID;

/** Explicit test subscription. No world clock changes, weather changes or automatic playback. */
final class EnvironmentCommands {
    private static final EnvironmentInbox INBOX = Mceft.ENVIRONMENT;
    private static UUID announced;

    static LiteralArgumentBuilder<CommandSourceStack> commands() {
        var root = Commands.literal("environment").executes(ctx -> {
            ctx.getSource().sendSuccess(() -> Component.literal(
                    "/mceft environment join | status | weather | outdoor | leave"), false);
            return 1;
        });
        for (String operation : new String[]{"join", "status", "weather", "outdoor", "leave"}) {
            root.then(Commands.literal(operation).executes(ctx -> run(ctx.getSource(), operation)));
        }
        return root;
    }

    private static int run(CommandSourceStack source, String operation) {
        var mc = Minecraft.getInstance();
        var view = Mceft.INBOX.view();
        if (mc.player == null || view == null) {
            source.sendFailure(Component.literal("请先执行 /mceft enter"));
            return 0;
        }
        var connection = mc.getConnection();
        if (connection == null || !connection.hasChannel(EnvironmentChannel.Request.TYPE)
                || !connection.hasChannel(EnvironmentChannel.Sync.TYPE)) {
            source.sendFailure(Component.literal("服务端未启用场次环境同步"));
            return 0;
        }
        if (operation.equals("leave")) {
            leave(mc, "已退出环境测试，保留整备会话");
            return 1;
        }
        long now = Util.getMillis();
        if (operation.equals("join")) {
            MapCommands.clear();
            AudioPreviewCommands.stopSynced();
            PacketDistributor.sendToServer(INBOX.join(view.session(), now));
            return 1;
        }
        var sample = INBOX.read(view.session(), now);
        if (sample == null || sample.remainingMs() == 0) {
            source.sendFailure(Component.literal(INBOX.current(view.session()) && !INBOX.expired(now)
                    ? "正在等待场次校时" : "请先执行 /mceft environment join"));
            return 0;
        }
        String text = describe(sample);
        if (!operation.equals("status")) {
            boolean outside = operation.equals("outdoor");
            if (!AudioPreviewCommands.playSynced(mc, view.session(), sample, outside)) return 0;
            text += outside ? " · 试听全程室外" : " · 试听进出木屋";
        }
        mc.player.displayClientMessage(Component.literal(text), false);
        return 1;
    }

    static void tick(Minecraft mc) {
        if (!INBOX.active()) return;
        var view = Mceft.INBOX.view();
        if (mc.player == null || view == null || !INBOX.current(view.session())) {
            leave(mc, null);
            return;
        }
        long now = Util.getMillis();
        if (INBOX.expired(now)) {
            leave(mc, "场次校时超时，可重新执行 /mceft environment join");
            return;
        }
        var sample = INBOX.read(view.session(), now);
        if (sample == null) return;
        if (sample.remainingMs() == 0 && (INBOX.ended() || Mceft.MAP.subscription() == null)) {
            leave(mc, "环境测试场次已结束");
        } else if (!sample.subscription().equals(announced)) {
            announced = sample.subscription();
            mc.player.displayClientMessage(Component.literal(describe(sample)), false);
        }
    }

    static void leave(Minecraft mc, String message) {
        MapCommands.clear();
        AudioPreviewCommands.stopSynced();
        announced = null;
        var request = INBOX.leave();
        var connection = mc.getConnection();
        if (request != null && connection != null && connection.getConnection().isConnected()
                && connection.hasChannel(EnvironmentChannel.Request.TYPE)) {
            PacketDistributor.sendToServer(request);
        }
        if (message != null && mc.player != null) mc.player.displayClientMessage(Component.literal(message), false);
    }

    private static String describe(EnvironmentInbox.Reading sample) {
        var state = sample.weather();
        int second = (int) state.secondOfDay();
        long left = (sample.remainingMs() + 999) / 1000;
        return String.format(Locale.ROOT,
                "环境测试 %.8s · 已过 %.1f 秒 · 剩余 %02d:%02d · 时刻 %02d:%02d:%02d · 雨 %.0f%% 雪 %.0f%% 风 %.0f%%",
                state.raidId(), state.elapsedSeconds(), left / 60, left % 60,
                second / 3600, second / 60 % 60, second % 60,
                state.rain() * 100, state.snow() * 100, state.wind() * 100);
    }

    private EnvironmentCommands() {}
}
