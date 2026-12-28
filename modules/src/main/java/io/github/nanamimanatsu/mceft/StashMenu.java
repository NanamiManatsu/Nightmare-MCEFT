package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.storage.StashService;
import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

record StashMenu(Entry item, int x, int y, List<Action> rows) {
    static final int WIDTH = 137, ROW = 20, DIVIDER = 7;

    enum Action {
        INSPECT("查看"), USE("使用"), EQUIP("装备"), UNEQUIP("解除装备"), OPEN("打开"),
        MODIFY("改装"), INSURE("投保"), REPAIR("修理"), OFFER("新增报价"), FIND("搜索物品"),
        RELATED("搜索关联"), REQUIRED("搜索需求"), WISH("添加到愿望单"), FIXED(""), DISCARD("丢弃");
        final String label;
        Action(String label) { this.label = label; }
    }

    static StashMenu at(Entry item, int x, int y, int height) {
        return at(item, x, y, height, true);
    }

    static StashMenu at(Entry item, int x, int y, int height, boolean lobby) {
        var actions = actions(item, lobby, false);
        return new StashMenu(item, Math.clamp(x, 2, StashLayout.WIDTH - WIDTH - 2),
                Math.clamp(y, 2, height - actions.size() * ROW - DIVIDER - 2), actions);
    }

    static List<Action> actions(Entry item, boolean lobby, boolean detail) {
        var actions = new ArrayList<Action>();
        if (!detail) actions.add(Action.INSPECT);
        if (item.template().capacity() > 0) actions.add(Action.USE);
        if (StashService.equipmentSlot(item.template()) != null)
            actions.add(item.slot() == null ? Action.EQUIP : Action.UNEQUIP);
        if (!detail && item.template().key().equals("mceft:field_rig")) actions.add(Action.MODIFY);
        if (item.template().maxDurability() > 0) actions.add(Action.REPAIR);
        if (lobby) actions.add(Action.INSURE);
        if (!item.template().layout().grids().isEmpty()) actions.add(Action.OPEN);
        if (lobby) {
            if (detail) actions.add(Action.OFFER);
            actions.add(Action.FIND);
            actions.add(Action.RELATED);
            actions.add(Action.REQUIRED);
            actions.add(Action.WISH);
            if (detail) actions.add(Action.FIXED);
        }
        actions.add(Action.DISCARD);
        return List.copyOf(actions);
    }

    static boolean canToggle(Entry item,Set<String> occupied) {
        String slot = StashService.equipmentSlot(item.template());
        if (slot==null || item.container()!=null) return false;
        return item.slot()==null ? !occupied.contains(slot) : slot.equals(item.slot());
    }

    boolean enabled(Action action,Set<String> occupied) {
        return rows.contains(action) && supported(item, action, occupied);
    }

    static boolean supported(Entry item, Action action, Set<String> occupied) {
        return switch (action) {
            case USE -> item.remaining()>0;
            case OPEN, INSPECT -> true;
            case EQUIP, UNEQUIP -> canToggle(item,occupied);
            // The chrome reserves these positions. No market, insurance or local deletion commands.
            default -> false;
        };
    }

    int height() { return ROW * rows.size() + DIVIDER; }
    int top(int index) { return y + index * ROW + (rows.get(index) == Action.DISCARD ? DIVIDER : 0); }

    Action hit(int mx,int my) {
        if (mx < x || mx >= x + WIDTH || my < y || my >= y + height()) return null;
        for (int i = 0; i < rows.size(); i++) {
            if (my >= top(i) && my < top(i) + ROW - 2) return rows.get(i);
        }
        return null;
    }
}
