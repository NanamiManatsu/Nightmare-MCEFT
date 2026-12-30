package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import io.github.nanamimanatsu.mceft.storage.FieldRun;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.Marker;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.UUID;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.check;

/** Only in the isolated runFieldServer child. The witness is for assertions, never recovery data. */
final class BoundaryCut {
    private static final String KEY = "mceft.field.cut";

    private BoundaryCut() {}

    private static String witness(FieldRun run) {
        return run.stamp() + "\n" + run.scene();
    }

    static FieldRun.Outcome target() {
        return switch (System.getProperty(KEY, "")) {
            case "active" -> FieldRun.Outcome.ALIVE;
            case "settled" -> FieldRun.Outcome.EXTRACTED;
            case "death" -> FieldRun.Outcome.DEAD;
            default -> throw new IllegalStateException("explicit cut required");
        };
    }

    static void stop(MinecraftServer server, BoundaryPlayers host, FieldRun run) throws IOException {
        var dir = Path.of(System.getProperty("mceft.field.server")).toRealPath();
        check("cut".equals(System.getProperty("mceft.field.step")) && server.isDedicatedServer()
                && server.isSameThread() && dir.equals(Path.of("").toRealPath())
                && dir.getParent().getFileName().toString().equals("field-trials")
                && dir.getFileName().toString().startsWith("case-")
                && server.getWorldPath(LevelResource.ROOT).toRealPath().equals(dir.resolve("trial"))
                && Files.isRegularFile(dir.resolve("cut.started")), "not the isolated child JVM");
        var list = server.getPlayerList();
        var outside = list.getPlayer(TrialTeams.id(3));
        check(list.getPlayerCount() == 2 && outside != null && !PlayerBoundary.inside(outside)
                && PlayerBoundary.inside(list.getPlayer(TrialTeams.id(1)))
                && list.getPlayers().stream().allMatch(p -> p.connection.getConnection() instanceof ProbePlayer),
                "unexpected connected player");
        if (Boolean.getBoolean("mceft.field.blocked")) BlockedRestart.obstruct(server, dir);
        check(server.saveEverything(true, true, true), "synchronous save failed");
        host.saved(1);
        host.saved(3);
        Files.writeString(dir.resolve("cut.witness"), witness(run), StandardOpenOption.CREATE_NEW);
        PlayerWriteCut.arm(server, dir);
        halt(dir);
    }

    static void halt(Path dir) throws IOException {
        Files.writeString(dir.resolve("cut.ready"), System.getProperty(KEY), StandardOpenOption.CREATE_NEW);
        // No player removal, close(), finally blocks or graceful shutdown hooks. Gradle checks the exact exit code.
        Runtime.getRuntime().halt(73);
        throw new AssertionError("missed intentional interruption");
    }

    /** Corrupt only this synthetic fixture and reverse every change before attempting a real resume. */
    static void challenge(TrialGround ground, FieldRun run) {
        var scene = run.scene();
        var first = scene.bodies().getFirst();
        var data = ground.actor(scene.sentry()).getPersistentData();
        var saved = data.getCompound(TrialGround.CONTROL).copy();
        check(saved.getBoolean(first.participation().toString()), "saved live marker missing");
        if (first.outcome() == FieldRun.Outcome.ALIVE) {
            data.remove(TrialGround.CONTROL);
            refused(ground, run);
        }
        var wrong = saved.copy();
        wrong.putString("Site", "mceft_fields:east");
        data.put(TrialGround.CONTROL, wrong);
        refused(ground, run);
        wrong = saved.copy();
        wrong.putLong("Batch", run.key().batch() + 1);
        data.put(TrialGround.CONTROL, wrong);
        refused(ground, run);
        wrong = saved.copy();
        wrong.putUUID("Raid", UUID.randomUUID());
        data.put(TrialGround.CONTROL, wrong);
        refused(ground, run);
        wrong = saved.copy();
        wrong.putBoolean(scene.bodies().getLast().participation().toString(), true);
        data.put(TrialGround.CONTROL, wrong);
        refused(ground, run);
        data.put(TrialGround.CONTROL, saved);

        var partner = ground.actor(scene.bodies().getLast().participation());
        partner.setHealth(17);
        refused(ground, run);
        check(partner.getHealth() == 17, "startup overwrote partner");
        partner.setHealth(20);
        var p = ground.guard.above();
        var before = ground.level.getBlockState(p);
        ground.level.setBlockAndUpdate(p, Blocks.GOLD_BLOCK.defaultBlockState());
        refused(ground, run);
        check(ground.level.getBlockState(p).is(Blocks.GOLD_BLOCK), "startup rewrote terrain");
        ground.level.setBlockAndUpdate(p, before);
        var stray = new Marker(EntityType.MARKER, ground.level);
        stray.setPos(ground.actor(scene.sentry()).position());
        check(ground.level.addFreshEntity(stray), "test entity did not enter field");
        refused(ground, run);
        check(stray.isAlive(), "startup deleted a foreign entity");
        stray.discard();
        LogUtils.getLogger().info("C26 conflicting ownership, entities, terrain and partner refused before repair");
    }

    private static void refused(TrialGround ground, FieldRun run) {
        check(!ground.resume(run) && ground.level.getEntity(run.scene().bodies().getFirst().participation()) == null
                && ground.read().equals(run), "unverified state acquired a body");
    }

    static void compare(MinecraftServer server, BoundaryPlayers host, TrialGround ground, FieldRun run) throws IOException {
        var dir = server.getWorldPath(LevelResource.ROOT).toRealPath().getParent();
        var first = run.scene().bodies().getFirst();
        if (!PlayerWriteCut.verify(server, dir)) host.saved(1);
        host.saved(3);
        check(Files.readString(dir.resolve("cut.witness")).equals(witness(run)), "state changed across interruption");
        LogUtils.getLogger().info("C26 before recovery: elapsed={} entered={} result={} recorded={} proxy={} host saves intact",
                run.scene().elapsedMs(), first.enteredMs(), first.outcome(), first.recorded(),
                ground.level.getEntity(first.participation()) != null);
    }
}
