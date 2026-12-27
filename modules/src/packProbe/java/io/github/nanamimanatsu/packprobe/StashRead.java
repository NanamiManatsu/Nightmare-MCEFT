package io.github.nanamimanatsu.packprobe;

import net.minecraft.client.Minecraft;
import java.util.List;
import java.util.UUID;

import static io.github.nanamimanatsu.packprobe.StashMouse.Point;

/** Inspect our own screen and the server's acknowledged view. The baseline has no compile dependency on MCEFT. */
final class StashRead {
    private final Minecraft mc;

    StashRead(Minecraft mc) { this.mc = mc; }

    static Object field(Object value, String name) {
        if (value == null || !value.getClass().getName().startsWith("io.github.nanamimanatsu.mceft."))
            throw new IllegalStateException("Expected MCEFT state for " + name);
        try {
            var member = value.getClass().getDeclaredField(name);
            if (!member.trySetAccessible()) throw new IllegalStateException("Cannot observe " + name);
            return member.get(value);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(name, ex);
        }
    }

    Object state(String name) { return field(mc.screen, name); }
    long version() { return (long) field(state("last"), "version"); }
    List<?> entries() { return (List<?>) field(state("last"), "items"); }
    List<?> layers() { return (List<?>) field(state("windows"), "layers"); }

    Object named(String name) {
        return entries().stream().filter(e -> field(field(e, "template"), "key").equals("mceft:" + name))
                .findFirst().orElseThrow();
    }

    UUID id(String name) { return (UUID) field(named(name), "id"); }
    int number(String name, String property) { return (int) field(named(name), property); }

    boolean hasParent(String name, String container) {
        return id(container).equals(field(named(name), "container"));
    }

    static Point root(int col, int row) {
        return new Point(1265 + 63 * col + 31, 79 + 63 * row + 31);
    }

    Point item(String name) {
        var item = named(name);
        var grid = field(item, "grid");
        if (grid == null || field(item, "container") != null) throw new IllegalStateException("Expected stash " + name);
        return root((int) field(grid, "x"), (int) field(grid, "y"));
    }

    static Point bagCell(int x) { return new Point(791 + 63 * x + 31, 481); }

    Point floating(int col) {
        Object front = layers().getLast();
        UUID id = (UUID) field(field(field(front, "grid"), "item"), "id");
        int gridWidth = id.equals(id("canvas_pack")) ? 322 : 189;
        return new Point((int) field(front, "x") + ((int) field(front, "w") - gridWidth) / 2 + 31 + 63 * col,
                (int) field(front, "y") + 26 + 31);
    }

    void location(String name, int x, int y) {
        if (!item(name).equals(root(x, y))) throw new IllegalStateException("Wrong grid location of " + name);
    }
}
