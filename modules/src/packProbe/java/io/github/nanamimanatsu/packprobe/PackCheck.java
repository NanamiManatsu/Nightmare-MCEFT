package io.github.nanamimanatsu.packprobe;

import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

@Mod(PackCheck.ID)
public final class PackCheck {
    static final String ID = "mceft_check";
    static final Path WORK = Path.of(System.getProperty("mceft.check.work")).toAbsolutePath();
    static final Path ROOT = WORK.getParent();

    public PackCheck() {
        if (!WORK.equals(Path.of("").toAbsolutePath()) || !Files.isRegularFile(ROOT.resolve("prepared")))
            throw new IllegalStateException("Pack observer requires an isolated local trial");
    }

    static final boolean DUO = Files.isRegularFile(ROOT.resolve("partner"));

    static void write(String name, String value) {
        try {
            Files.writeString(WORK.resolve(name), value + "\n", StandardOpenOption.CREATE_NEW);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static boolean recordMods() {
        var mods = ModList.get();
        write("mods.tsv", String.join("\n", mods.getMods().stream()
                .map(mod -> mod.getModId() + "\t" + mod.getVersion()).sorted().toList()));
        boolean enabled = mods.isLoaded("mceft");
        if (enabled != Files.isRegularFile(ROOT.resolve("paired")))
            throw new IllegalStateException("Unexpected MCEFT installation");
        return enabled;
    }
}
