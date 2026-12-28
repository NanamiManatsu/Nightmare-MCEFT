package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import io.github.nanamimanatsu.mceft.StashMenu.Action;
import java.util.List;

/** The caption, 3D preview, action grid and values share a single hit-tested rectangle. */
final class StashInspect {
    static final int BUTTON_HEIGHT = 18, ROW = 23;
    private static final int MIN_WIDTH = 749;
    private final int baseHeight;
    private final int buttonRows;
    private int fromX, fromY, left, top, right, bottom, edges;
    private boolean moving;
    private int x, y, w = 800, h;
    final List<Action> actions;

    StashInspect(Entry item, boolean lobby, int height) {
        actions = StashMenu.actions(item, lobby, true);
        buttonRows = Math.ceilDiv(actions.size(), 4);
        int extra = item.charge() >= 0 || item.template().capacity() > 0 ? 24 : 0;
        baseHeight = 472 + buttonRows * ROW + extra + (item.template().maxDurability() > 0 ? 24 : 0);
        h = baseHeight;
        x = (StashLayout.WIDTH - w) / 2;
        y = (height - h) / 2;
    }

    int x() { return x; }
    int y() { return y; }
    int w() { return w; }
    int h() { return h; }
    int panelTop() { return y + 326 + (h - baseHeight); }
    int statsTop() { return panelTop() + 34 + buttonRows * ROW; }
    int buttonWidth() { return (w - 80) / 4 - 4; }
    int buttonX(int i) { return x + 42 + i % 4 * (buttonWidth() + 4); }
    int buttonY(int i) { return panelTop() + 10 + i / 4 * ROW; }

    boolean close(int mx, int my) {
        return mx >= x + w - 30 && mx < x + w && my >= y + 2 && my < y + 22;
    }

    Action hit(int mx, int my) {
        for (int i = 0; i < actions.size(); i++) {
            int left = buttonX(i), top = buttonY(i);
            if (mx >= left && mx < left + buttonWidth() && my >= top && my < top + BUTTON_HEIGHT)
                return actions.get(i);
        }
        return null;
    }

    void fit(int height) {
        release();
        h = Math.min(height - 4, h);
        y = Math.clamp(y, 2, height - h - 2);
    }

    void press(int mx, int my) {
        release();
        if (mx < x - 10 || my < y - 10 || mx >= x + w + 10 || my >= y + h + 10) return;
        fromX = mx;
        fromY = my;
        left = x;
        top = y;
        right = x + w;
        bottom = y + h;
        if (mx < left + 2) edges |= 1;
        if (mx >= right - 2) edges |= 2;
        if (my < top + 2) edges |= 4;
        if (my >= bottom - 2) edges |= 8;
        moving = edges == 0 && my < y + 23;
    }

    void drag(int mx, int my, int height) {
        int dx = mx - fromX, dy = my - fromY;
        if (moving) {
            x = Math.clamp(left + dx, 2, StashLayout.WIDTH - w - 2);
            y = Math.clamp(top + dy, 2, height - h - 2);
        } else if (edges != 0) {
            int minH = baseHeight - 72;
            if ((edges & 1) != 0) x = Math.clamp(left + dx, 2, right - MIN_WIDTH);
            if ((edges & 4) != 0) y = Math.clamp(top + dy, 2, bottom - minH);
            w = ((edges & 2) != 0 ? Math.clamp(right + dx, x + MIN_WIDTH, StashLayout.WIDTH - 2) : right) - x;
            h = ((edges & 8) != 0 ? Math.clamp(bottom + dy, y + minH, height - 2) : bottom) - y;
        }
    }

    void release() {
        moving = false;
        edges = 0;
    }
}
