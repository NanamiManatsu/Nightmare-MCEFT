package io.github.nanamimanatsu.fieldprobe;

import com.mojang.logging.LogUtils;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.ReportedNbtException;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.LevelResource;

import java.io.EOFException;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Set;

import static io.github.nanamimanatsu.fieldprobe.FieldProbe.check;

/** A second, distinguishable save of the first synthetic account in an already guarded C26 child. */
public final class PlayerWriteCut {
    static final String MARKER = "mceft_fields_uncommitted";
    private static final String ACCOUNT = TrialTeams.id(1).toString();
    private static final int PREFIX = 128;
    private static final Set<String> MODES = Set.of("partial", "ready", "backup");
    private static final ThreadLocal<PlayerWriteCut> active = new ThreadLocal<>();
    private final ServerPlayer player;
    private final String mode;
    private final Path dir, folder, primary, backup;

    private PlayerWriteCut(MinecraftServer server, Path dir, String mode) throws IOException {
        this.dir = dir;
        this.mode = mode;
        player = server.getPlayerList().getPlayer(TrialTeams.id(1));
        folder = server.getWorldPath(LevelResource.PLAYER_DATA_DIR).toRealPath();
        check(MODES.contains(mode) && folder.equals(dir.resolve("trial/playerdata")), "wrong write fixture");
        primary = folder.resolve(ACCOUNT + ".dat");
        backup = folder.resolve(ACCOUNT + ".dat_old");
        check(regular(primary) && regular(backup), "missing baseline player files");
    }

    private static boolean regular(Path file) throws IOException {
        return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && file.toRealPath().equals(file);
    }

    static void arm(MinecraftServer server, Path dir) throws IOException {
        var mode = System.getProperty("mceft.field.write");
        if (mode == null) return;
        var cut = new PlayerWriteCut(server, dir, mode);
        check(active.get() == null && !cut.player.getPersistentData().contains(MARKER), "write already armed");
        // Only these fresh fixture files are used as byte witnesses. Recovery must never read them as player data.
        Files.copy(cut.primary, dir.resolve("cut.main"));
        Files.copy(cut.backup, dir.resolve("cut.old"));
        cut.player.getPersistentData().putString(MARKER, mode);
        active.set(cut);
        try {
            server.getPlayerList().saveAll();
        } finally {
            active.remove();
        }
        throw new AssertionError("missed requested player file interruption");
    }

    public static void beforeWrite(Player player, CompoundTag tag, Path pending) throws IOException {
        var cut = active.get();
        if (cut == null || cut.player != player) return;
        check(player.getServer() != null && player.getServer().isSameThread() && PlayerBoundary.inside(player)
                && tag.getUUID("UUID").equals(TrialTeams.id(1)) && tag.getString("Dimension").equals("minecraft:overworld")
                && tag.getInt("Score") == 100 && tag.getCompound("NeoForgeData").getString(MARKER).equals(cut.mode),
                "unexpected pending player");
        var path = pending.toRealPath();
        check(!Files.isSymbolicLink(pending) && cut.temporary(path) && Files.size(path) == 0, "not a fresh player temp");
        if (cut.mode.equals("partial")) {
            try (var raw = Files.newOutputStream(path, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                NbtIo.writeCompressed(tag, new FilterOutputStream(raw) {
                    private int remaining = PREFIX;

                    @Override public void write(int b) throws IOException {
                        write(new byte[] { (byte) b }, 0, 1);
                    }

                    @Override public void write(byte[] data, int off, int len) throws IOException {
                        int count = Math.min(remaining, len);
                        out.write(data, off, count);
                        remaining -= count;
                        if (remaining == 0) {
                            out.flush();
                            check(Files.size(path) == PREFIX, "wrong partial length");
                            cut.end(path);
                        }
                    }
                });
            }
            throw new AssertionError("did not reach required compressed file length");
        }
        NbtIo.writeCompressed(tag, path);
        if (cut.mode.equals("backup")) {
            // Model the rename gap without changing Util or intercepting any other file replacement.
            Files.move(cut.backup, cut.dir.resolve("cut.previous"));
            Files.move(cut.primary, cut.backup);
        }
        cut.end(path);
    }

    private boolean temporary(Path path) throws IOException {
        return folder.equals(path.getParent()) && path.getFileName().toString().matches(ACCOUNT + "-[0-9]+[.]dat")
                && regular(path);
    }

    private void end(Path path) throws IOException {
        Files.writeString(dir.resolve("cut.write"), mode + "\n" + path.getFileName(), StandardOpenOption.CREATE_NEW);
        BoundaryCut.halt(dir);
    }

    /** Runs before either synthetic account logs in. Do not move or promote any file here. */
    static boolean verify(MinecraftServer server, Path dir) throws IOException {
        var evidence = dir.resolve("cut.write");
        if (!Files.exists(evidence)) {
            check(!Files.exists(dir.resolve("cut.main")) && !Files.exists(dir.resolve("cut.old")), "missing write evidence");
            return false;
        }
        List<String> proof = Files.readAllLines(evidence);
        check(proof.size() == 2 && MODES.contains(proof.getFirst()), "wrong write evidence");
        var folder = server.getWorldPath(LevelResource.PLAYER_DATA_DIR).toRealPath();
        var pending = folder.resolve(proof.getLast());
        check(folder.equals(dir.resolve("trial/playerdata")) && folder.equals(pending.getParent())
                && proof.getLast().matches(ACCOUNT + "-[0-9]+[.]dat") && regular(pending), "wrong pending file");
        var primary = folder.resolve(ACCOUNT + ".dat");
        var backup = folder.resolve(ACCOUNT + ".dat_old");
        var mode = proof.getFirst();
        boolean gap = mode.equals("backup");
        check((gap ? Files.notExists(primary) : regular(primary)) && regular(backup)
                && Files.mismatch(dir.resolve("cut.main"), gap ? backup : primary) == -1
                && Files.mismatch(dir.resolve("cut.old"), gap ? dir.resolve("cut.previous") : backup) == -1,
                "primary or backup changed during save");
        if (mode.equals("partial")) {
            check(Files.size(pending) == PREFIX, "incomplete prefix");
            try {
                NbtIo.readCompressed(pending, NbtAccounter.unlimitedHeap());
                throw new AssertionError("partial player data was readable");
            } catch (EOFException expected) {
                // Truncated gzip header or payload.
            } catch (ReportedNbtException wrapped) {
                if (!(wrapped.getCause() instanceof EOFException)) throw wrapped;
            }
        } else {
            var uncommitted = NbtIo.readCompressed(pending, NbtAccounter.unlimitedHeap());
            check(uncommitted.getCompound("NeoForgeData").getString(MARKER).equals(mode), "wrong pending marker");
        }
        LogUtils.getLogger().info("C29 {}: {} temporary bytes, unchanged committed files, load from {}",
                mode, Files.size(pending), gap ? "backup" : "primary");
        return gap;
    }
}
