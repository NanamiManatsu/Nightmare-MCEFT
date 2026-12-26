package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Box;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Kind;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Zone;
import io.github.nanamimanatsu.mceft.environment.MapLibrary;
import net.minecraft.core.BlockPos;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/** One editor's working copy. Selection is temporary, undo tracks annotation changes only. */
final class MapDraft {
    private String name;
    private final ArrayDeque<MapLayout> history = new ArrayDeque<>();
    private MapLayout map;
    private MapLayout saved;
    private BlockPos a, b;

    MapDraft(String name, String dimension, MapLayout saved) {
        this.name = MapLayout.checkedName(name);
        this.saved = saved;
        map = saved == null ? new MapLayout(1, dimension, List.of()) : saved;
        requireDimension(dimension);
    }

    String name() { return name; }
    MapLayout map() { return map; }
    BlockPos a() { return a; }
    BlockPos b() { return b; }
    boolean dirty() { return !map.equals(saved); }

    void requireDimension(String dimension) {
        if (!map.dimension().equals(dimension)) {
            throw new IllegalArgumentException("请在地图所属维度 " + map.dimension() + " 编辑");
        }
    }

    void requireClean() {
        if (dirty()) throw new IllegalArgumentException(name + " 尚未保存，请先执行 /mceftmap save 或 /mceftmap close discard");
    }

    void select(boolean first, BlockPos pos) {
        if (first) a = pos.immutable();
        else b = pos.immutable();
    }

    private Box selection() {
        if (a == null || b == null) throw new IllegalArgumentException("请先用 /mceftmap a 和 /mceftmap b 标记两个角");
        // Both selected blocks are included. RoomScene uses an exclusive upper bound.
        return new Box(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()),
                Math.max(a.getX(), b.getX()) + 1, Math.max(a.getY(), b.getY()) + 1, Math.max(a.getZ(), b.getZ()) + 1);
    }

    int mark(Kind kind, String id, long holdMs) {
        return put(new Zone(kind, id, selection(), null, null, false, holdMs));
    }

    int link(Kind kind, String id, String from, String to, boolean open) {
        return put(new Zone(kind, id, selection(), from, to, open, 0));
    }

    int marker(String type, String id, String profile) {
        return put(new Zone(Kind.MARKER, id, selection(), null, null, false, 0, type, profile));
    }

    private int put(Zone next) {
        var zones = new ArrayList<>(map.zones());
        for (int i = 0; i < zones.size(); i++) {
            Zone old = zones.get(i);
            if (!old.id().equals(next.id())) continue;
            if (old.equals(next)) return i + 1;
            // Multiple boxes may describe a single room. Gates and links have one box per ID.
            boolean replace = switch (next.kind()) {
                case INDOOR, OUTDOOR -> false;
                case SPAWN, EXIT -> old.kind() == next.kind();
                case DOOR, WINDOW, OPENING -> old.from() != null;
                case MARKER -> old.kind() == Kind.MARKER && old.markerType().equals(next.markerType());
            };
            if (replace) {
                zones.set(i, next);
                change(zones);
                return i + 1;
            }
        }
        zones.add(next);
        change(zones);
        return zones.size();
    }

    void remove(int number) {
        var zones = new ArrayList<>(map.zones());
        if (number < 1 || number > zones.size()) throw new IllegalArgumentException("编号不存在，请用 /mceftmap show 查看");
        zones.remove(number - 1);
        change(zones);
    }

    private void change(List<Zone> zones) {
        var updated = new MapLayout(map.version(), map.dimension(), zones);
        history.addLast(map);
        if (history.size() > 64) history.removeFirst();
        map = updated;
    }

    void undo() {
        if (history.isEmpty()) throw new IllegalArgumentException("没有可撤销的标注修改");
        map = history.removeLast();
    }

    void save(MapLibrary library) throws IOException {
        library.save(name, map, saved);
        saved = map;
    }

    void saveAs(MapLibrary library, String target) throws IOException {
        library.save(MapLayout.checkedName(target), map, null);
        name = target;
        saved = map;
    }
}
