package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundPlayerAbilitiesPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.Locale;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.check;

/** Opt-in server-pack fixture. Use only the installed mods' public interfaces on disposable players. */
final class HostEffects {
    static final boolean ENABLED = Boolean.getBoolean("mceft.field.effects");
    static final boolean LINKED = Boolean.getBoolean("mceft.trial.hostEffects");
    private static final String MAGIC = "com.majomagic.MajoState";
    private static final String ABILITY = "com.majomagic.ability.AbilityHandler";
    private static final String TRIAL = "com.majotrial.TrialConfig";
    private static final String PAST = "com.exm.pastdimension.PastPortalManager";

    private static Object call(String type, String method, Class<?>[] signature, Object... args) {
        try {
            return Class.forName(type).getMethod(method, signature).invoke(null, args);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("C33 incompatible " + type + "." + method, error);
        }
    }

    private static void portal(ServerPlayer p, String method) {
        call(PAST, method, new Class<?>[]{ServerPlayer.class}, p);
    }

    private static String role(int n) { return n == 1 ? "hanna" : "emma"; }

    static void seed(ServerPlayer p, int n) {
        try {
            var type = Class.forName("com.majomagic.WitchType");
            var value = type.getField(role(n).toUpperCase(Locale.ROOT)).get(null);
            call(MAGIC, "setIdentity", new Class<?>[]{ServerPlayer.class, type}, p, value);
            call(MAGIC, "setWitchForm", new Class<?>[]{ServerPlayer.class, boolean.class}, p, true);
        } catch (ReflectiveOperationException error) {
            throw new IllegalStateException("C33 missing role", error);
        }
        portal(p, "rememberReturn");
        checkState(p, n);
        portal(p, "clearReturn");
        check(!p.getPersistentData().contains("PastReturnDimension"), "outside portal clear denied");
        portal(p, "rememberReturn");
        checkState(p, n);
    }

    private static boolean point(CompoundTag data, int n) {
        return data.getString("PastReturnDimension").equals("minecraft:overworld")
                && data.getDouble("PastReturnX") == n - 1.5 && data.getDouble("PastReturnY") == 80
                && data.getDouble("PastReturnZ") == 0.5 && data.getFloat("PastReturnYaw") == 30 * n
                && data.contains("PastReturnPitch") && data.getFloat("PastReturnPitch") == 0;
    }

    private static void checkState(ServerPlayer p, int n) {
        var type = (Enum<?>) call(MAGIC, "identity", new Class<?>[]{Entity.class}, p);
        check(type != null && type.name().equalsIgnoreCase(role(n))
                && role(n).equals(call(TRIAL, "witchOf", new Class<?>[]{Entity.class}, p))
                && Boolean.TRUE.equals(call(MAGIC, "isWitchForm", new Class<?>[]{Entity.class}, p))
                && point(p.getPersistentData(), n), "C33 identity or saved portal changed for " + n);
    }

    static void arm(ServerPlayer p) {
        p.setShiftKeyDown(false);
        call(MAGIC, "crouch", new Class<?>[]{Entity.class, long.class}, p, 40L);
        check(Boolean.TRUE.equals(call(MAGIC, "isForcedCrouch", new Class<?>[]{Entity.class}, p))
                && !p.isShiftKeyDown() && !p.mayFly() && visits(p) == 0, "C33 invalid control");
    }

    private static int visits(ServerPlayer p) { return visits(p, 1, 40L); }

    private static int visits(ServerPlayer p, int radius, long ticks) {
        var matches = (List<?>) call(MAGIC, "queryVisits",
                new Class<?>[]{Level.class, BlockPos.class, int.class, int.class, long.class, long.class},
                p.level(), p.blockPosition(), radius, radius, ticks, p.level().getGameTime());
        return matches.size();
    }

    // A single real connection. The west course fits within 32 blocks of the exit.
    static void linked(ServerPlayer p, String phase) {
        boolean field = PlayerBoundary.inside(p);
        checkState(p, 1);
        int records = field ? visits(p, 32, 6000L) : visits(p);
        check(p.mayFly() != field && !p.getAbilities().flying && (field ? records == 0 : records > 0),
                "C34 mismatched movement or visits at " + phase + " " + p.mayFly() + "/" + records);
        LogUtils.getLogger().info("C34 {} mayfly={} visits={} identity=true portal=true", phase, p.mayFly(), records);
    }

    static void compare(ServerPlayer actor, ServerPlayer peer) {
        check(PlayerBoundary.inside(actor) && !PlayerBoundary.inside(peer), "C33 no concurrent control");
        int field = visits(actor), home = visits(peer);
        call(ABILITY, "refreshFlight", new Class<?>[]{ServerPlayer.class}, actor);
        call(ABILITY, "swap", new Class<?>[]{ServerPlayer.class, ServerPlayer.class}, actor, peer);
        call(ABILITY, "swap", new Class<?>[]{ServerPlayer.class, ServerPlayer.class}, peer, actor);
        int cooldown = actor.getPortalCooldown();
        portal(actor, "returnToOverworld");
        check(Boolean.FALSE.equals(call(PAST, "teleportCommand", new Class<?>[]{ServerPlayer.class}, actor))
                && actor.getPortalCooldown() == cooldown && point(actor.getPersistentData(), 1),
                "C33 rejected portal changed return data");
        portal(actor, "clearReturn");
        boolean cleared = !point(actor.getPersistentData(), 1);
        portal(actor, "rememberReturn");
        boolean replaced = !point(actor.getPersistentData(), 1);
        LogUtils.getLogger().info("C33 actor crouch={} flight={} visits={} clear={} replace={}, host crouch={} flight={} visits={}",
                actor.isShiftKeyDown(), actor.mayFly(), field, cleared, replaced,
                peer.isShiftKeyDown(), peer.mayFly(), home);
        check(peer.isShiftKeyDown() && peer.mayFly() && home > 0, "C33 host effect missing");
        check(!actor.isShiftKeyDown() && !actor.mayFly() && field == 0 && !cleared && !replaced,
                "C33 external effects entered the field");
        checkState(actor, 1);
        checkState(peer, 3);
        check(auraApplied(peer, 3) && peer.getFoodData().getSaturationLevel() == 2.52f, "C33 missing host aura");
        peer.setShiftKeyDown(false);
    }

    static boolean auraApplied(ServerPlayer p, int n) {
        var vision = p.getEffect(MobEffects.NIGHT_VISION);
        return n == 3 && vision != null && vision.getDuration() == 6003 - 20;
    }

    static void grantAtHome(ProbePlayer connection) {
        var p = connection.player;
        call(ABILITY, "refreshFlight", new Class<?>[]{ServerPlayer.class}, p);
        check(p.mayFly(), "C33 outside grant denied");
        p.getAbilities().flying = true;
        p.onUpdateAbilities();
        flightPacket(connection, true);
    }

    static void flightPacket(ProbePlayer connection, boolean flying) {
        var packet = connection.last(ClientboundPlayerAbilitiesPacket.class);
        check(packet.canFly() == flying && packet.isFlying() == flying && connection.player.mayFly() == flying
                && connection.player.getAbilities().flying == flying, "C33 host ability update missing");
        connection.clearPackets();
        LogUtils.getLogger().info("C33 flight packet mayfly={} flying={}", packet.canFly(), packet.isFlying());
    }

    static void inField(ProbePlayer connection) {
        var p = connection.player;
        check(!p.mayFly() && !p.getAbilities().flying, "C33 flight inherited");
        call(ABILITY, "refreshFlight", new Class<?>[]{ServerPlayer.class}, p);
        flightPacket(connection, false);
    }

    static void restored(ServerPlayer a, ServerPlayer b, String phase) {
        checkState(a, 1);
        checkState(b, 3);
        var vision = a.getEffect(MobEffects.NIGHT_VISION);
        check(auraApplied(b, 3) && b.getFoodData().getSaturationLevel() == 2.52f
                && vision != null && vision.getDuration() == 6001,
                "C33 outside aura or host time changed");
        LogUtils.getLogger().info("C33 {} both identities and return points preserved", phase);
    }
}
