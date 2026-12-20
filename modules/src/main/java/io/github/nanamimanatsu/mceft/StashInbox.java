package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.storage.StashService.View;
import java.util.UUID;

/** Client main thread. Only the latest request may change the displayed session. */
final class StashInbox {
    private UUID pending;
    private View view;
    private boolean screen;
    private boolean opening;
    private boolean screenReply;
    private boolean placement;
    private boolean placed;

    private String status = "";
    boolean waiting() { return pending != null; }
    String status() { return status; }
    boolean showing() { return screen; }
    boolean screenReply() { return screenReply; }
    View view() { return view; }

    StashChannel.Request openScreen() {
        var request = begin("enter");
        opening = true;
        return request;
    }

    void hideScreen() {
        screen = opening = placed = false;
    }

    boolean takePlacement() {
        boolean result = placed;
        placed = false;
        return result;
    }

    StashChannel.Request begin(String command) {
        if (view == null && !"enter".equals(command)) throw new IllegalStateException("Enter first");
        opening = false;
        screenReply = screen;
        placement = screen && switch (command.split(" ", 2)[0]) {
            case "move", "split", "merge", "equip", "unequip" -> true;
            default -> false;
        };
        pending = UUID.randomUUID();
        var request = new StashChannel.Request(pending, view == null ? new UUID(0, 0) : view.session(),
                view == null ? -1 : view.version(), command);
        if ("leave".equals(command)) {
            hideScreen();
            view = null;
        }
        return request;
    }

    boolean accept(StashChannel.Response response) {
        if (!response.request().equals(pending)) return false;
        pending = null;
        status = response.reply().status();
        var previous = view;
        view = response.reply().view();
        if (opening) {
            screen = view != null && "opened".equals(status);
            screenReply = screen;
            opening = false;
        }
        if (view == null) hideScreen();
        // Closing the map overlay does not cancel a save. Consume its snapshot silently.
        if (screen && placement && "saved".equals(status) && previous != null
                && previous.session().equals(view.session()) && view.version() > previous.version()) placed = true;
        return true;
    }

    void clear() {
        hideScreen();
        screenReply = placement = false;
        pending = null;
        view = null;
    }
}
