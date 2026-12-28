package io.github.nanamimanatsu.mceft;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.github.nanamimanatsu.mceft.audio.room.RoomScene;
import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.step.StepMixer;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Gate;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Phase;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.EnumMap;
import java.util.Locale;
import java.util.UUID;

/** A walking test on existing terrain. Only the server decides which gate and how much time remains. */
final class MapCommands {
    private static final MapInbox MAP = Mceft.MAP;
    private static final EnumMap<Surface, Integer> GAINS = new EnumMap<>(Surface.class);
    private static RoomScene.Session rooms;
    private static String location;
    private static double exposure;
    private static boolean indoors;
    private static Phase lastPhase;
    private static long cancelledUntil;
    private static MapHud hud;
    private static UUID fieldHud;

    static LiteralArgumentBuilder<CommandSourceStack> commands() {
        var root = Commands.literal("map").executes(ctx -> {
            ctx.getSource().sendSuccess(() -> Component.literal(
                    "/mceft map join [地图名] | status | listen | leave | step <地表> [步态] | gain <地表> <0-100>"), false);
            return 1;
        });
        root.then(Commands.literal("join").executes(ctx -> run(ctx.getSource(), "join", ""))
                .then(Commands.argument("name", StringArgumentType.word()).executes(ctx ->
                        run(ctx.getSource(), "join", StringArgumentType.getString(ctx, "name")))));
        for (String operation : new String[]{"status", "listen", "leave"}) {
            root.then(Commands.literal(operation).executes(ctx -> run(ctx.getSource(), operation, "")));
        }
        var test = Commands.literal("step");
        var gain = Commands.literal("gain");
        for (var surface : Surface.values()) {
            var sound = Commands.literal(surface.key()).executes(ctx -> preview(ctx.getSource(), surface, Gait.WALK));
            for (var gait : Gait.values()) {
                sound.then(Commands.literal(gait.name().toLowerCase(Locale.ROOT))
                        .executes(ctx -> preview(ctx.getSource(), surface, gait)));
            }
            test.then(sound);
            gain.then(Commands.literal(surface.key()).then(Commands.argument("percent", IntegerArgumentType.integer(0, 100))
                    .executes(ctx -> {
                        int percent = IntegerArgumentType.getInteger(ctx, "percent");
                        GAINS.put(surface, percent);
                        ctx.getSource().sendSuccess(() -> Component.literal("本地脚步 · " + surface.key() + " " + percent + "%"), false);
                        return 1;
                    })));
        }
        return root.then(test).then(gain);
    }

    private static double gain(Surface surface) { return GAINS.getOrDefault(surface, 100) / 100.0; }

    private static int preview(CommandSourceStack source, Surface surface, Gait gait) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || !MAP.ownsSteps(mc.player.getUUID())) {
            source.sendFailure(Component.literal("请先加入支持脚步的地图测试"));
            return 0;
        }
        if (!AudioPreviewCommands.hasStep(surface, gait)) {
            source.sendFailure(Component.literal("缺少本地采样 " + StepMixer.key(surface, gait) + " · /mceft audio status"));
            return 0;
        }
        if (!AudioPreviewCommands.step(surface, gait, Util.getMillis(), gain(surface), true)) {
            source.sendFailure(Component.literal("请先执行 /mceft map listen 恢复声音"));
            return 0;
        }
        source.sendSuccess(() -> Component.literal("试听 · " + surface.key() + " / " + gait.name().toLowerCase(Locale.ROOT)
                + " · " + GAINS.getOrDefault(surface, 100) + "%"), false);
        return 1;
    }

    private static int run(CommandSourceStack source, String operation, String name) {
        var mc = Minecraft.getInstance();
        var view = Mceft.INBOX.view();
        if (mc.player == null || view == null) {
            source.sendFailure(Component.literal("请先执行 /mceft enter"));
            return 0;
        }
        var connection = mc.getConnection();
        if (connection == null || !connection.hasChannel(MapChannel.Start.TYPE)
                || !connection.hasChannel(MapChannel.State.TYPE)
                || !connection.hasChannel(EnvironmentChannel.Request.TYPE)
                || !connection.hasChannel(EnvironmentChannel.Sync.TYPE)) {
            source.sendFailure(Component.literal("服务端未启用地图测试"));
            return 0;
        }
        if (operation.equals("join")) {
            if (!name.isEmpty()) {
                if (!connection.hasChannel(MapChannel.Join.TYPE) || !connection.hasChannel(MapChannel.Layout.TYPE)) {
                    source.sendFailure(Component.literal("服务端未启用命名地图"));
                    return 0;
                }
                try {
                    MapLayout.checkedName(name);
                } catch (IllegalArgumentException ex) {
                    source.sendFailure(Component.literal(ex.getMessage()));
                    return 0;
                }
            }
            clear();
            AudioPreviewCommands.stopSynced();
            var request = Mceft.ENVIRONMENT.join(view.session(), Util.getMillis());
            MAP.begin(request.subscription(), name);
            if (name.isEmpty()) PacketDistributor.sendToServer(new MapChannel.Start(request.session(), request.subscription()));
            else PacketDistributor.sendToServer(new MapChannel.Join(request.session(), request.subscription(), name));
            return 1;
        }
        if (MAP.subscription() == null) {
            source.sendFailure(Component.literal("请先执行 /mceft map join"));
            return 0;
        }
        if (operation.equals("leave")) {
            EnvironmentCommands.leave(mc, "已退出地图测试，保留整备会话");
            return 1;
        }
        var state = MAP.state();
        var sample = Mceft.ENVIRONMENT.read(view.session(), Util.getMillis());
        if (state == null || state.ended() || sample == null || rooms == null
                || !state.anchor().dimension().equals(mc.player.level().dimension().location())) {
            source.sendFailure(Component.literal("地图测试尚未就绪"));
            return 0;
        }
        if (operation.equals("listen")) {
            AudioPreviewCommands.follow(mc, view.session(), sample, state.anchor(), exposure);
        }
        String acoustic = "";
        if (!MAP.openness().isEmpty()) {
            long open = MAP.openness().values().stream().filter(v -> v > 0).count();
            acoustic = " · 全图通口开启 " + open + "/" + MAP.openness().size()
                    + (indoors ? " · 室外声传入 " + Math.round(exposure * 100) + "%" : " · 室外直听");
        }
        var last = MAP.latestSelf();
        String contact = last == null ? "" : " · 最近落脚 " + StepMixer.key(last.surface(), last.gait())
                + (AudioPreviewCommands.hasStep(last.surface(), last.gait()) ? "" : "（缺少采样）");
        mc.player.displayClientMessage(Component.literal(location + " · " + directions(state) + acoustic + contact), false);
        return 1;
    }

    static void clear() {
        AudioPreviewCommands.stopMap();
        MAP.clear();
        rooms = null;
        exposure = 0;
        indoors = false;
        lastPhase = null;
        cancelledUntil = 0;
        hud = null;
        fieldHud = null;
    }

    // The movement course draws its own extraction timer. Keep map debugging available on F3.
    static void fieldHud(UUID subscription) {
        fieldHud = subscription;
    }

    static void render(GuiGraphics graphics) {
        if (hud == null || MAP.state() == null || MAP.state().ended()) return;
        var mc = Minecraft.getInstance();
        if (mc.options.hideGui || mc.screen != null || Mceft.INBOX.view() == null) return;
        if (fieldHud != null && fieldHud.equals(MAP.subscription()) && !mc.getDebugOverlay().showDebugScreen()) return;
        hud.draw(graphics, mc.font);
    }

    static void tick(Minecraft mc) {
        if (MAP.subscription() == null) return;
        var view = Mceft.INBOX.view();
        if (mc.player == null || view == null || !Mceft.ENVIRONMENT.current(view.session())) {
            clear();
            return;
        }
        long now = Util.getMillis();
        var sample = Mceft.ENVIRONMENT.read(view.session(), now);
        if (sample == null) return;
        if (!MAP.subscription().equals(sample.subscription())) {
            clear();
            return;
        }
        var state = MAP.state();
        if (state == null) return;
        if (state.anchor() == null || !state.anchor().dimension().equals(mc.player.level().dimension().location())) {
            EnvironmentCommands.leave(mc, "地图测试已停止，请检查地图名、维度和角色状态");
            return;
        }
        if (state.ended()) {
            String message = state.progress().phase() != Phase.EXTRACTED ? "测试场次已结束"
                    : rooms == null ? "本场已完成测试撤离，请等待下一场" : "测试撤离成功 · 不结算物资";
            EnvironmentCommands.leave(mc, message);
            return;
        }

        var anchor = state.anchor();
        var player = mc.player;
        boolean first = rooms == null;
        if (first) rooms = MAP.layout().scene().open(0);
        double x = player.getX() - anchor.x(), y = player.getEyeY() - anchor.y(), z = player.getZ() - anchor.z();
        var room = rooms.update(x, y, z, 0);
        indoors = room.indoorMix() > 0;
        exposure = indoors ? MAP.exposure(room.roomId(), x, y, z) : 0;
        location = MAP.named() ? (room.roomId().isEmpty() ? "标注区外" : room.roomId()) : switch (room.roomId()) {
            case "yard" -> "庭院";
            case "cabin" -> "木屋";
            case "upstairs" -> "楼上";
            default -> "标注区外";
        };
        if (first) {
            AudioPreviewCommands.follow(mc, view.session(), sample, anchor, exposure);
            player.displayClientMessage(Component.literal("地图测试 · /mceft audio stop 停止声音，/mceft map listen 恢复"), false);
        } else {
            AudioPreviewCommands.position(mc, sample.elapsedMs(), anchor, exposure);
        }

        for (var step = MAP.pollStep(sample.elapsedMs()); step != null; step = MAP.pollStep(sample.elapsedMs())) {
            AudioPreviewCommands.step(step.surface(), step.gait(), step.sequence(), step.gain() * gain(step.surface()), step.own());
        }

        var progress = state.progress();
        if (lastPhase == Phase.COUNTDOWN && progress.phase() == Phase.TRAVELLING) cancelledUntil = now + 1500;
        hud = MapHud.describe(MAP.layout(), state, location, now < cancelledUntil, player.getX(), player.getY(), player.getZ());
        lastPhase = progress.phase();
    }

    private static String directions(MapChannel.State state) {
        var anchor = state.anchor();
        var progress = state.progress();
        if (progress.phase() == Phase.COUNTDOWN) {
            return String.format(Locale.ROOT, "正在撤离 · 保持在区内 %.1f 秒", Math.ceil(progress.remainingMs() / 100.0) / 10);
        }
        if (progress.phase() == Phase.SEEK_SPAWN) {
            return "先进入出生区 · 西门 " + anchor.center(MAP.layout().gate(Gate.WEST).spawn()).coordinates()
                    + " 或东门 " + anchor.center(MAP.layout().gate(Gate.EAST).spawn()).coordinates();
        }
        var target = MAP.layout().gate(progress.exit());
        return (progress.exit() == Gate.EAST ? "前往东门 " : "前往西门 ")
                + anchor.center(target.exit()).coordinates() + " · 连续停留 " + target.holdMs() / 1000 + " 秒";
    }

    private MapCommands() {}
}
