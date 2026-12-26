package io.github.nanamimanatsu.mceft.environment;

import com.google.gson.Gson;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import io.github.nanamimanatsu.mceft.audio.room.RoomScene.Box;
import io.github.nanamimanatsu.mceft.audio.step.Surface;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** A draft can be incomplete. Saving and playing a map require validate(). */
public record MapLayout(int version, String dimension, List<Zone> zones) {
    public static final int MAX_ZONES = 128;
    public static final int MAX_JSON_BYTES = 65_536;
    private static final Gson GSON = new Gson();
    private static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final Pattern DEVICE = Pattern.compile("con|prn|aux|nul|com[1-9]|lpt[1-9]");
    private static final Pattern DIMENSION = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_.-]+(/[a-z0-9_.-]+)*");
    private static final Set<String> COORDINATES = Set.of("x0", "x1", "y0", "y1", "z0", "z1");

    public enum Kind { SPAWN, EXIT, INDOOR, OUTDOOR, DOOR, WINDOW, OPENING, MARKER }

    public record Marker(String id, Box box, String profile) {}

    public record Zone(Kind kind, String id, Box box, String from, String to, boolean open, long holdMs,
                       String markerType, String profile) {
        public Zone(Kind kind, String id, Box box, String from, String to, boolean open, long holdMs) {
            this(kind, id, box, from, to, open, holdMs, null, null);
        }

        public Zone {
            if (kind == null || box == null) throw new IllegalArgumentException("缺少选区类型或范围");
            checkId(id);
            if (box.x0() < -30_000_000 || box.x1() > 30_000_000 || box.z0() < -30_000_000
                    || box.z1() > 30_000_000 || box.y0() < -2048 || box.y1() > 2048) {
                throw new IllegalArgumentException("选区超出坐标范围");
            }
            if ((kind == Kind.SPAWN || kind == Kind.EXIT) && !id.equals("west") && !id.equals("east")) {
                throw new IllegalArgumentException("出生与撤离分组仅支持 west 或 east");
            }
            if (kind == Kind.EXIT) {
                if (holdMs < 1_000 || holdMs > 300_000 || holdMs % 1_000 != 0) {
                    throw new IllegalArgumentException("撤离停留时间应为 1 到 300 整秒");
                }
            } else if (holdMs != 0) {
                throw new IllegalArgumentException("只有撤离区可设置停留时间");
            }
            if (kind == Kind.DOOR || kind == Kind.WINDOW || kind == Kind.OPENING) {
                checkId(from);
                checkId(to);
                if (from.equals(to)) throw new IllegalArgumentException("连接两端必须不同");
                if (kind == Kind.OPENING && !open) throw new IllegalArgumentException("开放通道必须常开");
            } else if (from != null || to != null || open) {
                throw new IllegalArgumentException("非连接选区不能设置端点或开启状态");
            }
            if (kind == Kind.MARKER) {
                checkId(markerType);
                checkId(profile);
                if (markerType.equals("surface")) Surface.parse(profile);
            } else if (markerType != null || profile != null) {
                throw new IllegalArgumentException("仅刷新点可设置刷新类型和配置标识");
            }
        }
    }

    public MapLayout {
        if (version != 1) throw new IllegalArgumentException("不支持的地图版本");
        if (dimension == null || dimension.length() > 128 || !DIMENSION.matcher(dimension).matches()
                || dimension.contains("..")) throw new IllegalArgumentException("无效维度标识");
        if (zones == null || zones.size() > MAX_ZONES || zones.stream().anyMatch(z -> z == null)) {
            throw new IllegalArgumentException("选区列表无效或超过 " + MAX_ZONES + " 个");
        }
        zones = List.copyOf(zones);
    }

    private static void checkId(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            throw new IllegalArgumentException("标识限 1 到 32 位小写字母、数字、下划线或连字符");
        }
    }

    public static String checkedName(String name) {
        checkId(name);
        if (DEVICE.matcher(name).matches()) throw new IllegalArgumentException("地图名不能使用系统保留名");
        return name;
    }

    /** Server consumers choose their own types and resolve profiles independently. */
    public List<Marker> markers(String type) {
        checkId(type);
        return zones.stream().filter(z -> type.equals(z.markerType))
                .map(z -> new Marker(z.id, z.box, z.profile)).toList();
    }

    /** Ordinary players receive geometry without server-side spawn annotations. */
    public MapLayout forPlayers() {
        if (zones.stream().noneMatch(z -> z.kind == Kind.MARKER)) return this;
        return new MapLayout(version, dimension, zones.stream().filter(z -> z.kind != Kind.MARKER).toList());
    }

    public void validate() {
        record MarkerKey(String type, String id) {}
        var markers = new HashSet<MarkerKey>();
        var spawns = new HashMap<String, Box>();
        var exits = new HashMap<String, Box>();
        var rooms = new ArrayList<Zone>();
        var bounds = new HashMap<String, Box>();
        var links = new HashSet<String>();
        for (Zone z : zones) {
            switch (z.kind) {
                case SPAWN, EXIT -> {
                    var gates = z.kind == Kind.SPAWN ? spawns : exits;
                    if (gates.put(z.id, z.box) != null) {
                        throw new IllegalArgumentException("同组出生区或撤离区重复 " + z.id);
                    }
                }
                case INDOOR, OUTDOOR -> {
                    rooms.add(z);
                    bounds.merge(z.id, z.box, Box::unionBounds);
                }
                case DOOR, WINDOW, OPENING -> {
                    if (!links.add(z.id)) throw new IllegalArgumentException("连接标识重复 " + z.id);
                }
                case MARKER -> {
                    if (!markers.add(new MarkerKey(z.markerType, z.id))) {
                        throw new IllegalArgumentException("同类型刷新点标识重复 " + z.markerType + " / " + z.id);
                    }
                }
            }
        }
        if (spawns.size() != 2 || exits.size() != 2) {
            throw new IllegalArgumentException("west 和 east 各需一个出生区和一个撤离区");
        }
        if (overlaps(spawns.get("west"), spawns.get("east"))) throw new IllegalArgumentException("出生区重叠");
        if (overlaps(exits.get("west"), exits.get("east"))) throw new IllegalArgumentException("撤离区重叠");
        if (overlaps(spawns.get("west"), exits.get("east")) || overlaps(spawns.get("east"), exits.get("west"))) {
            throw new IllegalArgumentException("出生区与对侧撤离区重叠");
        }
        // Match RoomScene's priority: indoor first, then the smallest enclosing bounds per room.
        for (int i = 0; i < rooms.size(); i++) {
            var a = rooms.get(i);
            for (int j = 0; j < i; j++) {
                var b = rooms.get(j);
                if (a.id.equals(b.id)) {
                    if (a.kind != b.kind) throw new IllegalArgumentException("室内外标识冲突 " + a.id);
                    if (a.box.equals(b.box)) throw new IllegalArgumentException("区域选区重复 " + a.id);
                } else if (a.kind == b.kind && overlaps(a.box, b.box)
                        && bounds.get(a.id).volume() == bounds.get(b.id).volume()) {
                    throw new IllegalArgumentException("同级区域重叠 " + a.id + " / " + b.id);
                }
            }
        }
        for (Zone z : zones) {
            if (z.from == null) continue;
            for (String end : List.of(z.from, z.to)) {
                if (!bounds.containsKey(end)) throw new IllegalArgumentException("连接引用未知区域 " + end);
                if (rooms.stream().noneMatch(r -> r.id.equals(end) && touches(z.box, r.box))) {
                    throw new IllegalArgumentException("连接 " + z.id + " 未接触区域 " + end);
                }
            }
        }
    }

    private static boolean overlaps(Box a, Box b) {
        return a.x0() < b.x1() && b.x0() < a.x1() && a.y0() < b.y1() && b.y0() < a.y1()
                && a.z0() < b.z1() && b.z0() < a.z1();
    }

    // A face shared with a room is enough. Edge or corner contact alone is not.
    private static boolean touches(Box a, Box b) {
        int x = Math.min(a.x1(), b.x1()) - Math.max(a.x0(), b.x0());
        int y = Math.min(a.y1(), b.y1()) - Math.max(a.y0(), b.y0());
        int z = Math.min(a.z1(), b.z1()) - Math.max(a.z0(), b.z0());
        return x >= 0 && y >= 0 && z >= 0 && x + y > 0 && y + z > 0 && z + x > 0;
    }

    public String json() {
        return GSON.toJson(this);
    }

    /** Read a bounded draft from disk or the wire without Gson's implicit primitive conversions. */
    public static MapLayout parse(String source) {
        if (source == null || source.length() > MAX_JSON_BYTES
                || source.getBytes(StandardCharsets.UTF_8).length > MAX_JSON_BYTES) {
            throw new IllegalArgumentException("地图数据为空或过大");
        }
        try (var in = new JsonReader(new StringReader(source))) {
            int version = 0;
            String dimension = null;
            List<Zone> zones = null;
            var fields = new HashSet<String>();
            in.beginObject();
            while (in.hasNext()) {
                switch (field(in, fields)) {
                    case "version" -> version = integer(in);
                    case "dimension" -> dimension = string(in);
                    case "zones" -> {
                        zones = new ArrayList<>();
                        in.beginArray();
                        while (in.hasNext()) {
                            if (zones.size() >= MAX_ZONES) throw new IllegalArgumentException("选区数量过多");
                            zones.add(zone(in));
                        }
                        in.endArray();
                    }
                    default -> throw new IllegalArgumentException("未知地图字段");
                }
            }
            in.endObject();
            if (in.peek() != JsonToken.END_DOCUMENT) throw new IllegalArgumentException("地图末尾有多余数据");
            return new MapLayout(version, dimension, zones);
        } catch (IOException | IllegalStateException | NumberFormatException ex) {
            throw new IllegalArgumentException("地图 JSON 格式错误", ex);
        }
    }

    private static Zone zone(JsonReader in) throws IOException {
        Kind kind = null;
        String id = null, from = null, to = null, markerType = null, profile = null;
        Box box = null;
        boolean open = false;
        int holdMs = 0;
        var fields = new HashSet<String>();
        in.beginObject();
        while (in.hasNext()) {
            switch (field(in, fields)) {
                case "kind" -> {
                    try {
                        kind = Kind.valueOf(string(in));
                    } catch (IllegalArgumentException ex) {
                        throw new IllegalArgumentException("未知选区类型", ex);
                    }
                }
                case "id" -> id = string(in);
                case "box" -> box = box(in);
                case "from" -> from = string(in);
                case "to" -> to = string(in);
                case "open" -> open = in.nextBoolean();
                case "holdMs" -> holdMs = integer(in);
                case "markerType" -> markerType = string(in);
                case "profile" -> profile = string(in);
                default -> throw new IllegalArgumentException("未知选区字段");
            }
        }
        in.endObject();
        if (!fields.contains("open") || !fields.contains("holdMs")) throw new IllegalArgumentException("缺少选区参数");
        return new Zone(kind, id, box, from, to, open, holdMs, markerType, profile);
    }

    private static Box box(JsonReader in) throws IOException {
        var values = new HashMap<String, Integer>();
        in.beginObject();
        while (in.hasNext()) {
            String name = in.nextName();
            if (!COORDINATES.contains(name) || values.putIfAbsent(name, integer(in)) != null) {
                throw new IllegalArgumentException("选区坐标字段错误");
            }
        }
        in.endObject();
        if (values.size() != 6) throw new IllegalArgumentException("选区坐标不完整");
        try {
            return new Box(values.get("x0"), values.get("y0"), values.get("z0"),
                    values.get("x1"), values.get("y1"), values.get("z1"));
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("选区必须有正体积", ex);
        }
    }

    private static String field(JsonReader in, Set<String> fields) throws IOException {
        String name = in.nextName();
        if (!fields.add(name)) throw new IllegalArgumentException("地图字段重复");
        return name;
    }

    private static int integer(JsonReader in) throws IOException {
        if (in.peek() != JsonToken.NUMBER) throw new IllegalArgumentException("应为整数");
        return Integer.parseInt(in.nextString());
    }

    private static String string(JsonReader in) throws IOException {
        if (in.peek() != JsonToken.STRING) throw new IllegalArgumentException("应为字符串");
        return in.nextString();
    }
}
