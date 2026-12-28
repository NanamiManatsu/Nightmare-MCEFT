package io.github.nanamimanatsu.depot;

import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.DepotBridge;
import io.github.nanamimanatsu.mceft.environment.MapCourse.Phase;
import io.github.nanamimanatsu.mceft.motion.Loadout;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.lwjgl.glfw.GLFW.*;

/** This mod is a development run source set. It is never installed into an existing game profile. */
@Mod("mceft_depot")
public final class Depot {
    static final Logger LOG = LogUtils.getLogger();
    static final Path WORK = Path.of(System.getProperty("mceft.depot")).toAbsolutePath().normalize();
    static final Path SAVE = WORK.resolve("saves/depot");
    static final boolean CHECK = Boolean.getBoolean("mceft.depot.check");
    static final int POSE_RATE = CHECK ? Integer.getInteger("mceft.depot.poseRate", 0) : 0;
    static volatile DepotSession session;
    static DepotRoute route = CHECK ? DepotRoute.FLAT : DepotRoute.EMPTY;
    static String message = "准备路线";
    private static boolean launched, done, idle, joined;
    private static int ticks, attempt;
    private static UUID bagId, cellId, subscription;
    private static DepotCheck check;

    public Depot() {
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(DepotServer::tick);
        bus.addListener(Depot::resize);
        bus.addListener((ServerStoppedEvent e) -> DepotServer.stop());
        bus.addListener(EventPriority.HIGHEST, Depot::tick);
        bus.addListener(DepotHud::hideHost);
        bus.addListener(DepotHud::draw);
        bus.addListener(DepotCheck::capture);
        bus.addListener((ClientPlayerNetworkEvent.LoggingOut e) -> {
            // Vanilla also fires LoggingOut with no player while creating the first world.
            if (launched && e.getPlayer() != null) {
                release();
                done = true;
            }
        });
    }

    private static void resize(EntityEvent.Size event) {
        if (event.getEntity().level().isClientSide()) DepotControls.resize(event);
        else DepotServer.resize(event);
    }

    private static void create(Minecraft mc) throws IOException {
        if (!mc.gameDirectory.toPath().toRealPath().equals(WORK.toRealPath()) || Files.exists(SAVE)
                || !WORK.getFileName().toString().startsWith("case-")) {
            throw new IOException("A fresh motion trial directory is required");
        }
        launched = true;
        var rules = new GameRules();
        rules.getRule(GameRules.RULE_DAYLIGHT).set(false, null);
        rules.getRule(GameRules.RULE_WEATHER_CYCLE).set(false, null);
        rules.getRule(GameRules.RULE_DOMOBSPAWNING).set(false, null);
        rules.getRule(GameRules.RULE_SPAWN_RADIUS).set(0, null);
        var settings = new LevelSettings("MCEFT · Depot", GameType.SURVIVAL, false, Difficulty.PEACEFUL, true,
                rules, WorldDataConfiguration.DEFAULT);
        mc.createWorldOpenFlows().createFreshLevel("depot", settings, new WorldOptions(109, false, false),
                access -> access.registryOrThrow(Registries.WORLD_PRESET).getHolderOrThrow(WorldPresets.FLAT)
                        .value().createWorldDimensions(), mc.screen);
    }

    public static void playback(long sequence, boolean accepted) {
        if (check != null) check.playback(sequence, accepted);
    }

    static boolean shortcut(int key, int action) {
        if (done || !launched || key != GLFW_KEY_F6 && key != GLFW_KEY_F7 && key != GLFW_KEY_F8) return false;
        if (action == GLFW_PRESS) {
            if (key == GLFW_KEY_F8) {
                if (session != null && session.active) leave("已退出动作测试，原版操作已恢复");
            } else if (idle) {
                if (key == GLFW_KEY_F7) {
                    var list = DepotRoute.values();
                    route = list[(route.ordinal() + 1) % list.length];
                } else {
                    idle = false;
                    ticks = 0;
                }
            }
        }
        return true;
    }

    private static void release() {
        if (session != null) session.cancelled = true;
        DepotBridge.fieldHud(null);
        DepotHud.clear();
        DepotControls.stop();
        session = null;
        subscription = null;
        joined = false;
        ticks = 0;
    }

    private static void leave(String reason) {
        release();
        if (DepotBridge.subscription() != null) DepotBridge.command("map leave");
        if (DepotBridge.view() != null) DepotBridge.command("leave");
        idle = true;
        message = reason;
    }

    private static void tick(ClientTickEvent.Post event) {
        if (done) return;
        var mc = Minecraft.getInstance();
        try {
            if (!launched) {
                if (mc.screen instanceof TitleScreen && mc.getOverlay() == null) create(mc);
                return;
            }
            if (CHECK && ++ticks > 2400) throw new IllegalStateException("Trial timeout " + route + " " + message);
            if (mc.player == null || !mc.isLocalServer()) return;
            if (idle) {
                if (CHECK && check.restored(mc)) {
                    check = null;
                    if (route == DepotRoute.WEST || POSE_RATE > 0 && route == DepotRoute.HEAVY_15) {
                        done = true;
                        Files.writeString(WORK.resolve("route.ok"), "passed\n");
                        LOG.info("Depot passed, controls restored");
                        mc.stop();
                    } else {
                        if (POSE_RATE > 0) route = DepotRoute.HEAVY_15;
                        else if (attempt > 1) DepotCheck.tap(GLFW_KEY_F7);
                        DepotCheck.tap(GLFW_KEY_F6);
                    }
                }
                return;
            }
            if (session == null) {
                if (mc.screen == null && mc.getOverlay() == null) prepare(mc);
                return;
            }
            if (session.error != null) throw new IllegalStateException(session.error);
            if (!session.ready) return;
            if (!joined) {
                var pos = mc.player.position();
                if (Math.abs(pos.y - DepotRoute.Y) > .05 || Math.abs(pos.x - route.start()) > .05) return;
                DepotBridge.command("map join " + session.name);
                subscription = DepotBridge.subscription();
                if (subscription == null) throw new IllegalStateException("Map subscription unavailable");
                joined = true;
                return;
            }
            var visit = DepotBridge.visit();
            if (visit == null || !subscription.equals(visit.subscription())) {
                if (subscription.equals(DepotBridge.subscription()) && !session.active) return;
                if (CHECK) throw new IllegalStateException("Lost the depot subscription");
                leave("路线已中断");
                return;
            }
            if (!session.active) {
                DepotControls.start(session);
                DepotBridge.fieldHud(subscription);
                if (CHECK) check = new DepotCheck(session);
                LOG.info("Depot begin {} · {} g", route, session.expected.grams());
            }
            if (visit.phase() == Phase.EXTRACTED || visit.phase() == Phase.EXPIRED) {
                if (CHECK) check.finish(visit);
                LOG.info("Depot end {} · {} · {} blocks", route, visit.phase(), session.frame.distance());
                leave(visit.phase() == Phase.EXTRACTED ? "已撤离，原版操作已恢复" : "路线已结束");
                return;
            }
            if (CHECK && session.frame != null) {
                if (POSE_RATE > 0) check.pose(mc);
                else if (attempt == 1) check.interruptWalk();
                else check.step(mc, visit);
            }
            DepotControls.send();
        } catch (Exception | AssertionError failure) {
            LOG.error("Depot failure at {} tick {}", route, ticks, failure);
            if (check != null) {
                try { check.saveTrace(); }
                catch (IOException ex) { LOG.warn("Cannot save unfinished trace", ex); }
            }
            if (!CHECK && mc.player != null && mc.getConnection() != null) {
                leave("路线中断，请检查样本与开发日志");
                return;
            }
            done = true;
            release();
            if (CHECK) mc.stop();
            else throw new IllegalStateException(failure);
        }
    }

    private static void prepare(Minecraft mc) {
        if (DepotBridge.waiting()) return;
        var view = DepotBridge.view();
        if (view == null) {
            if (CHECK && attempt == 0) DepotCheck.beforeEntry(mc);
            DepotBridge.command("enter");
            return;
        }
        if (DepotBridge.status().equals("rejected")) throw new IllegalStateException("Rejected fixture");
        if (view.items().isEmpty()) {
            DepotBridge.command("sample");
            return;
        }
        var bag = Loadout.item(view, "mceft:canvas_pack");
        var cell = Loadout.item(view, "mceft:cell");
        if (bagId == null) {
            bagId = bag.id();
            cellId = cell.id();
        }
        if (!bagId.equals(bag.id()) || !cellId.equals(cell.id()) || cell.charge() != 72) {
            throw new IllegalStateException("The original pack and cell must survive every trial");
        }
        if (cell.container() == null) {
            DepotBridge.command("move " + cell.id() + " " + bag.id() + " main 0 0 0");
            return;
        }
        if (route.pack() != "bag".equals(bag.slot())) {
            DepotBridge.command((route.pack() ? "equip " : "unequip ") + bag.id());
            return;
        }
        session = new DepotSession(mc.player.getUUID(), route, ++attempt, Loadout.from(view));
        message = "加入 " + session.name;
    }
}
