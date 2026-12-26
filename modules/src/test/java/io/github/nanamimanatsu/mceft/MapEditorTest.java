package io.github.nanamimanatsu.mceft;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.suggestion.Suggestion;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MapEditorTest {
    private final CommandDispatcher<CommandSourceStack> dispatcher = new CommandDispatcher<>();

    MapEditorTest() {
        new MapEditor(() -> null).register(new RegisterCommandsEvent(dispatcher, Commands.CommandSelection.ALL, null));
    }

    // Parsing only needs a permission level. No server, player or world is started.
    private static CommandSourceStack source(int permission) {
        return new CommandSourceStack(CommandSource.NULL, Vec3.ZERO, Vec2.ZERO, null,
                permission, "editor", Component.literal("editor"), null, null);
    }

    private boolean parses(String command, int permission) {
        var result = dispatcher.parse("mceftmap " + command, source(permission));
        return !result.getReader().canRead() && result.getContext().getCommand() != null;
    }

    @Test void operatorCanSelectByPositionLookOrCoordinatesAndUseEveryAnnotationKind() {
        for (String command : List.of("new farm", "open farm", "list", "a", "b look", "a ~ ~-1 ~", "b -6 60 7",
                "spawn west", "spawn east", "exit west 1", "exit east 300", "room yard outdoor", "room cabin indoor",
                "link front door yard cabin closed", "link side window cabin yard open", "link path opening yard cabin open",
                "mark loot shelf supplies", "mark ai yard patrol", "mark event yard signal",
                "remove 1", "undo", "check", "show", "show 2", "save", "saveas copy", "close", "close discard")) {
            assertTrue(parses(command, 2), command);
            assertFalse(parses(command, 1), command);
        }
    }

    @Test void markerTypeSuggestionsLeaveRoomForOtherConsumers() {
        var result = dispatcher.parse("mceftmap mark ", source(2));
        var suggestions = dispatcher.getCompletionSuggestions(result).join().getList();
        assertEquals(List.of("ai", "loot", "surface"), suggestions.stream().map(Suggestion::getText).sorted().toList());
        var surfaces = dispatcher.parse("mceftmap mark surface courtyard ", source(2));
        assertEquals(21, dispatcher.getCompletionSuggestions(surfaces).join().getList().size());
    }

    @Test void badArgumentsNeverReachDraftOperations() {
        for (String command : List.of("a 1 2", "b look extra", "spawn north", "exit east 0", "exit west 301",
                "mark", "mark loot", "mark loot shelf", "mark ai yard patrol extra",
                "room yard outside", "link path opening yard cabin closed", "remove 0", "remove 129", "show 0")) {
            assertFalse(parses(command, 2), command);
        }
    }
}
