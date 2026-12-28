package io.github.nanamimanatsu.mceft;

record StashLayout(float scale, int left, int top, int height) {
    static final int WIDTH = 1920, X = 1265, Y = 79, CELL = 63, COLUMNS = 10;

    record ContainerPanel(int rig, int pockets, int bag, int secure, int bottom) {
        // Grid heights include internal gutters, excluding the header. Zero means unequipped.
        static ContainerPanel measure(int rigHeight, int bagHeight, int secureHeight) {
            int rig = 147;
            int pockets = rig + 20 + (rigHeight <= SLOT ? 150 : rigHeight + 29);
            int bag = pockets + 173;
            int secure = bag + 20 + (bagHeight <= SLOT ? 150 : bagHeight + 27);
            return new ContainerPanel(rig, pockets, bag, secure, secure + 20 + Math.max(128, secureHeight) + 14);
        }
    }

    static final int SLOT_X = 656, SLOT = 128, GRID_X = 791, TOP = 48;
    static int gridLeft(String slot) { return slot.equals("rig") ? GRID_X : GRID_X-3; }
    static final int GEAR_TAB = 1, MAP_TAB = 5;
    static int tabX(int index) { return 12 + 122 * index; }

    private static final int[] FIELD_TABS = {GEAR_TAB, 2, 4, MAP_TAB, 6};
    static int tabCount(boolean lobby) { return lobby ? 9 : FIELD_TABS.length; }
    static int tab(int index, boolean lobby) { return lobby ? index : FIELD_TABS[index]; }
    static int tabIndex(int page,boolean lobby) {
        for (int i=0;i<tabCount(lobby);i++) if (tab(i,lobby)==page) return i;
        return -1;
    }

    static int tabAt(int x, int y, boolean lobby) {
        int count=tabCount(lobby);
        if (x < 12 || y < 12 || y >= 42) return -1;
        for (int j = 0; j < count; j++) {
            if (x >= tabX(j) && x < tabX(j) + 116 + y - 12) return tab(j,lobby);
        }
        return -1;
    }

    enum Action { SELECT, INSPECT, OPEN }

    record Click(java.util.UUID id, long millis) {
        Action action(Click first, boolean container) {
            if (!follows(first)) return Action.SELECT;
            return container ? Action.OPEN : Action.INSPECT;
        }

        boolean follows(Click first) {
            return first != null && id.equals(first.id) && millis >= first.millis && millis - first.millis <= 300;
        }
    }

    static StashLayout fit(int width, int height) {
        float scale = Math.min(width / (float) WIDTH, height / 1080f);
        int logicalHeight = Math.min(1200, Math.round(height / scale));
        return new StashLayout(scale, Math.round((width - WIDTH * scale) / 2),
                Math.round((height - logicalHeight * scale) / 2), logicalHeight);
    }

    int x(double screenX) { return (int) Math.floor((screenX - left) / scale); }
    int y(double screenY) { return (int) Math.floor((screenY - top) / scale); }
    int screenX(int x) { return Math.round(left + scale * x); }
    int screenY(int y) { return Math.round(top + scale * y); }
    int bottom() { return height - 131; }
    int gridHeight() { return bottom() - Y; }

    boolean inside(int x, int y) {
        return x >= X && x < X + CELL * COLUMNS && y >= Y && y < bottom();
    }
}
