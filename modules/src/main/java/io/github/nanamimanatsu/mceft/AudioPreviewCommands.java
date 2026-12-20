package io.github.nanamimanatsu.mceft;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.audio.InventoryAudio;
import io.github.nanamimanatsu.mceft.audio.InventoryAudio.Cue;
import io.github.nanamimanatsu.mceft.audio.ListeningRoute;
import io.github.nanamimanatsu.mceft.audio.ListeningRoute.Mode;
import io.github.nanamimanatsu.mceft.audio.SoundBank;
import io.github.nanamimanatsu.mceft.audio.MapAmbience;
import io.github.nanamimanatsu.mceft.audio.PreviewPlayer;
import io.github.nanamimanatsu.mceft.audio.WeatherRoute;
import io.github.nanamimanatsu.mceft.audio.output.OpenAlOutput;
import io.github.nanamimanatsu.mceft.audio.step.Gait;
import io.github.nanamimanatsu.mceft.audio.EffectMixer;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundSource;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.UUID;

/** Opt-in comparisons use the same local output for fixed and server-timed weather. */
final class AudioPreviewCommands {
    private static final PreviewPlayer PLAYER = new PreviewPlayer(OpenAlOutput::new);
    private static UUID session;
    private static boolean synced;
    private static MapAmbience ambience;
    private static InventoryAudio inventory;
    private static String device;
    private static SoundSource category;
    private static SoundBank bank = SoundBank.empty();
    private static final String HELP = " · config/mceft/audio · 补齐后按 F3+T 重载";

    static SoundBank loadBank() {
        try {
            var custom = FMLPaths.CONFIGDIR.get().resolve(Mceft.ID).resolve("audio");
            String development = System.getProperty("mceft.devAudio");
            if (development != null) return SoundBank.load(Path.of(development));
            if (Files.exists(custom)) return SoundBank.load(custom);
            var file = ModList.get().getModFileById(Mceft.ID).getFile();
            return SoundBank.load(file.findResource(Mceft.ID, "audio", "active"));
        } catch (IOException | RuntimeException ex) {
            LogUtils.getLogger().warn("MCEFT 本地音效载入失败", ex);
            return SoundBank.empty();
        }
    }

    static void installBank(SoundBank next) {
        stop();
        bank = next;
        LogUtils.getLogger().info("MCEFT 本地音效 {}", status());
        next.warnings().forEach(message -> LogUtils.getLogger().warn("MCEFT 音效 {}", message));
    }

    static boolean hasStep(Surface surface, Gait gait) {
        return bank.has(EffectMixer.stepKey(surface, gait));
    }

    static String status() {
        int steps = 0;
        for (Surface surface : Surface.values()) {
            if (surface == Surface.GENERIC) continue;
            for (Gait gait : Gait.values()) if (hasStep(surface, gait)) steps++;
        }
        return bank.count() + " 个文件 · 脚步 " + steps + "/" + (Surface.values().length - 1) * Gait.values().length
                + " 组 · 环境 " + WeatherRoute.layerCount(bank) + " 层 · 喘息 " + (bank.has("breath/low") ? "有" : "缺")
                + " · 整备 " + InventoryAudio.available(bank) + "/" + Cue.values().length
                + " · 开包装备声 " + (bank.has(InventoryAudio.GEAR) ? "有" : "缺")
                + (bank.warnings().isEmpty() ? "" : " · " + bank.warnings().size() + " 条警告，见日志");
    }

    private static boolean available(Minecraft mc, boolean weather) {
        if (weather ? WeatherRoute.layerCount(bank) > 0 : bank.has("steps/concrete/walk") || bank.has("breath/low")) return true;
        String missing = weather ? "weather 下的环境音" : "steps/concrete/walk 和 breath/low";
        mc.player.displayClientMessage(Component.literal("缺少 " + missing + HELP), false);
        return false;
    }

    static LiteralArgumentBuilder<CommandSourceStack> commands() {
        var audio = Commands.literal("audio").executes(ctx -> {
            ctx.getSource().sendSuccess(() -> Component.literal(
                    "声音试听  /mceft audio normal | clear | warm | switch | weather | outdoor | status | stop"), false);
            return 1;
        });
        audio.then(Commands.literal("status").executes(ctx -> {
            ctx.getSource().sendSuccess(() -> Component.literal(status() + HELP), false);
            return 1;
        }));
        for (Mode mode : Mode.values()) {
            String name = mode.name().toLowerCase(Locale.ROOT);
            audio.then(Commands.literal(name).executes(ctx -> {
                var view = Mceft.INBOX.view();
                var mc = Minecraft.getInstance();
                if (view == null || mc.player == null) {
                    ctx.getSource().sendFailure(Component.literal("请先执行 /mceft enter"));
                    return 0;
                }
                if (!available(mc, mode.ambient())) return 0;
                var current = bank;
                prepare(mc, view.session(), false, mode.ambient() ? SoundSource.WEATHER : SoundSource.PLAYERS);
                PLAYER.start(() -> ListeningRoute.render(mode, current), device, volume(mc), mc.isPaused());
                String scene = switch (mode) {
                    case WEATHER -> "风雨入夜 · 第 4 秒进屋，第 12 秒出屋";
                    case OUTDOOR -> "风雨入夜 · 全程室外对照";
                    default -> (bank.has("steps/concrete/walk") ? "石地脚步" : "缺石地脚步")
                            + (bank.has("breath/low") ? " · 第 4–7 秒喘息" : " · 缺喘息采样");
                };
                mc.player.displayClientMessage(Component.literal("MCEFT · " + name + " · " + scene
                        + " · " + mode.seconds() + " 秒 · /mceft audio stop 可停止"), false);
                return 1;
            }));
        }
        return audio.then(Commands.literal("stop").executes(ctx -> {
            stop();
            return 1;
        }));
    }

    static boolean playSynced(Minecraft mc, UUID token, EnvironmentInbox.Reading sample, boolean outside) {
        if (!available(mc, true)) return false;
        var current = bank;
        prepare(mc, token, true, SoundSource.WEATHER);
        PLAYER.start(() -> WeatherRoute.render(sample.timeline(), sample.elapsedMs(), sample.remainingMs(), outside, current),
                device, volume(mc), mc.isPaused());
        return true;
    }

    static void follow(Minecraft mc, UUID token, EnvironmentInbox.Reading reading,
                       MapChannel.Anchor anchor, double exposure) {
        boolean weather = WeatherRoute.layerCount(bank) > 0;
        boolean steps = bank.keys().stream().anyMatch(key -> key.startsWith("steps/"));
        boolean gear = bank.has(InventoryAudio.GEAR);
        boolean empty = !steps && !weather && !gear && InventoryAudio.available(bank) == 0;
        mc.player.displayClientMessage(Component.literal("地图音效 · " + status()
                + (empty ? HELP : " · 缺少的采样静音")), false);
        if (empty) {
            stop();
            return;
        }
        prepare(mc, token, true, SoundSource.MASTER);
        ambience = new MapAmbience(reading.timeline(), Mceft.MAP.layout().scene(), bank);
        inventory = ambience.inventory();
        if ((steps || gear) && mc.options.getSoundSourceVolume(SoundSource.PLAYERS) == 0)
            mc.player.displayClientMessage(Component.literal("MCEFT 脚步和装备声已静音，请检查玩家音量"), false);
        if (weather && mc.options.getSoundSourceVolume(SoundSource.WEATHER) == 0)
            mc.player.displayClientMessage(Component.literal("MCEFT 环境已静音，请检查天气音量"), false);
        position(mc, reading.elapsedMs(), anchor, exposure);
        PLAYER.start(ambience, device, volume(mc), mc.isPaused());
    }

    static void position(Minecraft mc, long elapsedMs, MapChannel.Anchor anchor, double exposure) {
        if (ambience == null) return;
        ambience.gains(mc.options.getSoundSourceVolume(SoundSource.WEATHER),
                mc.options.getSoundSourceVolume(SoundSource.PLAYERS));
        var player = mc.player;
        ambience.update(elapsedMs, player.getX() - anchor.x(), player.getEyeY() - anchor.y(),
                player.getZ() - anchor.z(), exposure);
    }

    static boolean step(Surface surface, Gait gait, long sequence, double gain, boolean own) {
        if (ambience == null || !PLAYER.active()) return false;
        ambience.step(surface, gait, sequence, gain, own);
        return true;
    }

    static void openBag(BagChannel.Sound sound) {
        if (ambience != null && PLAYER.active()) {
            ambience.openBag(sound.sequence(), sound.gain(), sound.own());
        }
    }

    static void openInventory(Minecraft mc, UUID token, boolean onMap) {
        if (!onMap && InventoryAudio.available(bank) > 0) {
            prepare(mc, token, false, SoundSource.MASTER);
            inventory = new InventoryAudio(bank);
            inventory.play(Cue.OPEN);
            PLAYER.start(inventory, device, volume(mc), mc.isPaused());
        } else if (onMap) {
            ui(Cue.OPEN);
        }
    }

    static void ui(Cue cue) {
        if (inventory != null && PLAYER.active()) inventory.play(cue);
    }

    static void closeInventory() {
        if (inventory != null && ambience == null) stop();
    }

    static void stopMap() {
        if (ambience != null) stop();
    }

    private static void prepare(Minecraft mc, UUID token, boolean fromRound, SoundSource source) {
        ambience = null;
        inventory = null;
        session = token;
        synced = fromRound;
        device = mc.options.soundDevice().get();
        category = source;
        String hint = muteHint(mc.options.getSoundSourceVolume(SoundSource.MASTER),
                source == SoundSource.MASTER ? 1 : mc.options.getSoundSourceVolume(source), source);
        if (!hint.isEmpty()) mc.player.displayClientMessage(Component.literal(hint), false);
    }

    static String muteHint(float master, float group, SoundSource source) {
        if (master > 0 && group > 0) return "";
        String label = source == SoundSource.WEATHER ? "天气音量" : "玩家音量";
        String muted = master > 0 ? label : group > 0 ? "主音量" : "主音量和" + label;
        return "MCEFT 试听已静音（" + muted + "为 0），请检查游戏「音乐和声音」设置";
    }

    static void stopSynced() {
        if (synced) stop();
    }

    static void tick(Minecraft mc) {
        if (session == null) return;
        var view = Mceft.INBOX.view();
        if (mc.player == null || view == null || !session.equals(view.session())
                || !device.equals(mc.options.soundDevice().get())) {
            stop();
            return;
        }
        PLAYER.update(volume(mc), mc.isPaused());
        if (!PLAYER.active()) {
            var failure = PLAYER.takeFailure();
            ambience = null;
            inventory = null;
            session = null;
            synced = false;
            if (failure != null) {
                LogUtils.getLogger().warn("MCEFT audio preview unavailable", failure);
                mc.player.displayClientMessage(Component.literal("MCEFT 独立声音输出不可用，请检查音频设备后重试"), false);
            }
        }
    }

    static void stop() {
        PLAYER.stop();
        ambience = null;
        inventory = null;
        session = null;
        synced = false;
        device = null;
    }

    private static float volume(Minecraft mc) {
        float master = mc.options.getSoundSourceVolume(SoundSource.MASTER);
        return category == SoundSource.MASTER ? master : master * mc.options.getSoundSourceVolume(category);
    }

    private AudioPreviewCommands() {}
}
