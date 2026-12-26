package io.github.nanamimanatsu.mceft;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.github.nanamimanatsu.mceft.audio.step.Surface;
import io.github.nanamimanatsu.mceft.environment.MapLayout;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Kind;
import io.github.nanamimanatsu.mceft.environment.MapLayout.Zone;
import io.github.nanamimanatsu.mceft.environment.MapLibrary;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.coordinates.BlockPosArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static com.mojang.brigadier.arguments.IntegerArgumentType.getInteger;
import static com.mojang.brigadier.arguments.IntegerArgumentType.integer;
import static com.mojang.brigadier.arguments.StringArgumentType.getString;
import static io.github.nanamimanatsu.mceft.environment.MapLayout.Kind.*;
import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/** Server-thread editor. Each player's draft and preview are private until a successful save. */
final class MapEditor {
    private static final int PAGE_SIZE = 8;
    private final Supplier<MapLibrary> library;
    private final Map<UUID, MapDraft> drafts = new HashMap<>();

    MapEditor(Supplier<MapLibrary> library) { this.library = library; }

    void disconnect(UUID player) { drafts.remove(player); }
    void clear() { drafts.clear(); }

    void register(RegisterCommandsEvent event) {
        var root = literal("mceftmap").requires(source -> source.hasPermission(2))
                .executes(ctx -> run(ctx, player -> """
                        /mceftmap new <名称> | open <名称> | list
                        a 或 b 选择脚下位置，可加 look 瞄准方块或指定 x y z
                        spawn <组> | exit <组> <秒> · 组为 west 或 east
                        room <标识> indoor|outdoor
                        link <标识> door|window|opening <区域1> <区域2> open|closed
                        mark <类型> <标识> <预设> · 如 mark loot shelf supplies
                        show [页码] | remove <编号> | undo | check | save | saveas <新名> | close"""))
                .then(literal("new").then(word("name").executes(ctx -> begin(ctx, true))))
                .then(literal("open").then(word("name").suggests((ctx, builder) -> {
                    try {
                        return SharedSuggestionProvider.suggest(maps().names(), builder);
                    } catch (IOException ex) {
                        return builder.buildFuture();
                    }
                }).executes(ctx -> begin(ctx, false))))
                .then(literal("list").executes(ctx -> run(ctx, player -> {
                    var names = maps().names();
                    return names.isEmpty() ? "暂无已保存的地图" : String.join(" · ", names);
                })))
                .then(corner(true)).then(corner(false))
                .then(literal("remove").then(argument("number", integer(1, MapLayout.MAX_ZONES))
                        .executes(ctx -> edit(ctx, draft -> {
                            int number = getInteger(ctx, "number");
                            draft.remove(number);
                            return "已删除 #" + number + "，后续编号已更新";
                        }))))
                .then(literal("undo").executes(ctx -> edit(ctx, draft -> {
                    draft.undo();
                    return "已撤销上一次标注修改";
                })))
                .then(literal("check").executes(ctx -> edit(ctx, draft -> {
                    draft.map().validate();
                    return "地图校验通过";
                })))
                .then(literal("show").executes(ctx -> edit(ctx, draft -> show(draft, 1)))
                        .then(argument("page", integer(1)).executes(ctx -> edit(ctx,
                                draft -> show(draft, getInteger(ctx, "page"))))))
                .then(literal("save").executes(ctx -> edit(ctx, draft -> {
                    draft.save(maps());
                    return "已保存 " + draft.name() + " · 本场已加载的地图沿用旧配置。要立即测试，请用 /mceftmap saveas <新名>";
                })))
                .then(literal("saveas").then(word("name").executes(ctx -> edit(ctx, draft -> {
                    draft.saveAs(maps(), getString(ctx, "name"));
                    return "已另存为 " + draft.name();
                }))))
                .then(literal("close").executes(ctx -> close(ctx, false))
                        .then(literal("discard").executes(ctx -> close(ctx, true))));

        var spawn = literal("spawn");
        var exit = literal("exit");
        for (String gate : List.of("west", "east")) {
            spawn.then(literal(gate).executes(ctx -> edit(ctx, draft ->
                    describe(draft, draft.mark(SPAWN, gate, 0)))));
            exit.then(literal(gate).then(argument("seconds", integer(1, 300)).executes(ctx -> edit(ctx, draft ->
                    describe(draft, draft.mark(EXIT, gate, 1000L * getInteger(ctx, "seconds")))))));
        }
        var room = word("id");
        for (Kind kind : List.of(INDOOR, OUTDOOR)) {
            room.then(literal(label(kind)).executes(ctx -> edit(ctx, draft ->
                    describe(draft, draft.mark(kind, getString(ctx, "id"), 0)))));
        }
        var link = word("id");
        for (Kind kind : List.of(DOOR, WINDOW, OPENING)) {
            var to = endpoint("to").then(literal("open").executes(ctx -> link(ctx, kind, true)));
            if (kind != OPENING) to.then(literal("closed").executes(ctx -> link(ctx, kind, false)));
            link.then(literal(label(kind)).then(endpoint("from").then(to)));
        }
        var type = word("type").suggests((ctx, builder) ->
                SharedSuggestionProvider.suggest(List.of("loot", "ai", "surface"), builder));
        var profile = word("profile").suggests((ctx, builder) -> getString(ctx, "type").equals("surface")
                ? SharedSuggestionProvider.suggest(java.util.Arrays.stream(Surface.values()).map(Surface::key), builder)
                : builder.buildFuture()).executes(ctx -> edit(ctx, draft -> describe(draft,
                draft.marker(getString(ctx, "type"), getString(ctx, "id"), getString(ctx, "profile")))));
        root.then(literal("mark").then(type.then(word("id").then(profile))));
        event.getDispatcher().register(root.then(spawn).then(exit)
                .then(literal("room").then(room)).then(literal("link").then(link)));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> word(String key) {
        return argument(key, StringArgumentType.word());
    }

    private RequiredArgumentBuilder<CommandSourceStack, String> endpoint(String key) {
        return word(key).suggests((ctx, builder) -> {
            var player = ctx.getSource().getPlayer();
            var draft = player == null ? null : drafts.get(player.getUUID());
            if (draft == null) return builder.buildFuture();
            var rooms = draft.map().zones().stream().filter(z -> z.kind() == INDOOR || z.kind() == OUTDOOR);
            return SharedSuggestionProvider.suggest(rooms.map(Zone::id).distinct(), builder);
        });
    }

    private int link(CommandContext<CommandSourceStack> ctx, Kind kind, boolean open) throws CommandSyntaxException {
        return edit(ctx, draft -> describe(draft, draft.link(kind, getString(ctx, "id"),
                getString(ctx, "from"), getString(ctx, "to"), open)));
    }

    private LiteralArgumentBuilder<CommandSourceStack> corner(boolean first) {
        return literal(first ? "a" : "b")
                .executes(ctx -> select(ctx, first, ctx.getSource().getPlayerOrException().blockPosition()))
                .then(argument("pos", BlockPosArgument.blockPos()).executes(ctx ->
                        select(ctx, first, BlockPosArgument.getBlockPos(ctx, "pos"))))
                .then(literal("look").executes(ctx -> {
                    var hit = ctx.getSource().getPlayerOrException().pick(64, 1, false);
                    if (hit instanceof BlockHitResult block && hit.getType() == HitResult.Type.BLOCK) {
                        return select(ctx, first, block.getBlockPos());
                    }
                    ctx.getSource().sendFailure(Component.literal("请瞄准 64 格内的方块"));
                    return 0;
                }));
    }

    private int select(CommandContext<CommandSourceStack> ctx, boolean first, BlockPos pos) throws CommandSyntaxException {
        return edit(ctx, draft -> {
            if (!ctx.getSource().getLevel().isInWorldBounds(pos)) throw new IllegalArgumentException("选点在世界范围外");
            draft.select(first, pos);
            return (first ? "A · " : "B · ") + pos.toShortString();
        });
    }

    private int begin(CommandContext<CommandSourceStack> ctx, boolean create) throws CommandSyntaxException {
        return run(ctx, player -> {
            var previous = drafts.get(player.getUUID());
            if (previous != null) previous.requireClean();
            String name = MapLayout.checkedName(getString(ctx, "name"));
            var maps = maps();
            if (create && maps.names().contains(name)) throw new IllegalArgumentException("地图已存在，请用 /mceftmap open " + name);
            var draft = new MapDraft(name, dimension(player), create ? null : maps.load(name));
            drafts.put(player.getUUID(), draft);
            preview(player, draft);
            return "正在编辑 " + name + " · 用 /mceftmap a 和 b 选点 · 断线前请保存";
        });
    }

    private int close(CommandContext<CommandSourceStack> ctx, boolean discard) throws CommandSyntaxException {
        return run(ctx, player -> {
            var draft = current(player);
            if (!discard) draft.requireClean();
            disconnect(player.getUUID());
            EditorChannel.hide(player);
            return "已关闭 " + draft.name();
        });
    }

    private MapLibrary maps() throws IOException {
        var maps = library.get();
        if (maps == null) throw new IOException("地图目录尚未就绪");
        return maps;
    }

    private MapDraft current(ServerPlayer player) {
        var draft = drafts.get(player.getUUID());
        if (draft == null) throw new IllegalArgumentException("请先用 /mceftmap new 或 open 打开地图");
        return draft;
    }

    private static String dimension(ServerPlayer player) {
        return player.level().dimension().location().toString();
    }

    private static void preview(ServerPlayer player, MapDraft draft) {
        EditorChannel.send(player, draft.name(), draft.map(), draft.a(), draft.b(), draft.dirty());
    }

    @FunctionalInterface private interface Edit { String apply(MapDraft draft) throws IOException; }
    @FunctionalInterface private interface Action { String apply(ServerPlayer player) throws IOException; }

    private int edit(CommandContext<CommandSourceStack> ctx, Edit action) throws CommandSyntaxException {
        return run(ctx, player -> {
            var draft = current(player);
            draft.requireDimension(dimension(player));
            String message = action.apply(draft);
            preview(player, draft);
            return message;
        });
    }

    private static int run(CommandContext<CommandSourceStack> ctx, Action action) throws CommandSyntaxException {
        var source = ctx.getSource();
        var player = source.getPlayerOrException();
        try {
            if (source.getLevel() != player.level()) throw new IllegalArgumentException("请在玩家当前维度执行");
            String message = action.apply(player);
            source.sendSuccess(() -> Component.literal(message), false);
            return 1;
        } catch (IOException | IllegalArgumentException ex) {
            source.sendFailure(Component.literal(ex.getMessage()));
            return 0;
        }
    }

    private static String show(MapDraft draft, int page) {
        int size = draft.map().zones().size();
        int count = Math.max(1, Math.ceilDiv(size, PAGE_SIZE));
        if (page > count) throw new IllegalArgumentException("共 " + count + " 页");
        var result = new StringBuilder(draft.name()).append(draft.dirty() ? " *" : "")
                .append(" · ").append(draft.map().dimension()).append(" · ").append(size)
                .append(" 个选区 · 第 ").append(page).append('/').append(count).append(" 页");
        for (int i = (page - 1) * PAGE_SIZE + 1; i <= Math.min(page * PAGE_SIZE, size); i++) {
            result.append('\n').append(describe(draft, i));
        }
        return result.toString();
    }

    private static String label(Kind kind) { return kind.name().toLowerCase(Locale.ROOT); }

    private static String describe(MapDraft draft, int number) {
        var zone = draft.map().zones().get(number - 1);
        var box = zone.box();
        String type = zone.kind() == MARKER ? "mark " + zone.markerType() : label(zone.kind());
        String extra = switch (zone.kind()) {
            case EXIT -> " " + zone.holdMs() / 1000 + " 秒";
            case DOOR, WINDOW, OPENING -> " " + zone.from() + " ↔ " + zone.to() + (zone.open() ? " 开" : " 关");
            case MARKER -> " · 预设 " + zone.profile();
            default -> "";
        };
        return "#" + number + " " + type + " " + zone.id() + extra + " · "
                + box.x0() + "," + box.y0() + "," + box.z0() + " → "
                + (box.x1() - 1) + "," + (box.y1() - 1) + "," + (box.z1() - 1);
    }
}
