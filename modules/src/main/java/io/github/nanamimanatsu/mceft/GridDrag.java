package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.domain.Placement.Grid;
import io.github.nanamimanatsu.mceft.domain.Placement.Rotation;
import io.github.nanamimanatsu.mceft.domain.Size;
import io.github.nanamimanatsu.mceft.domain.Layout;
import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import io.github.nanamimanatsu.mceft.storage.StashService;
import java.util.Set;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** Only projects an intent. Ownership and mutation stay on the server. */
record GridDrag(Entry item, int dx, int dy, Rotation rotation) {
    record Surface(UUID parent, String name, Size area, float left, float top, float pitch) {
        int col(int x) { return (int)Math.floor((x-left)/pitch); }
        int row(int y) { return (int)Math.floor((y-top)/pitch); }
        boolean contains(int x, int y) {
            return col(x)>=0 && row(y)>=0 && col(x)<area.width() && row(y)<area.height();
        }
        boolean includes(Entry i) {
            return i.grid()!=null && Objects.equals(parent,i.container()) && name.equals(i.grid().name());
        }
        boolean overlaps(Entry i, int x, int y, int w, int h) {
            if (!includes(i)) return false;
            var size = i.template().footprint(i.grid().rotation());
            return x < i.grid().x()+size.width() && x+w > i.grid().x()
                    && y < i.grid().y()+size.height() && y+h > i.grid().y();
        }
    }

    // Equipment shows every container on the same square tile. Project the grip back onto its real footprint.
    static GridDrag fromSlot(Entry item, int x, int y) {
        if (item.slot()==null || x<0 || y<0 || x>=128 || y>=128)
            throw new IllegalArgumentException("Expected a grip inside an equipment slot");
        var size = item.template().size();
        return new GridDrag(item, x*size.width()/128, y*size.height()/128, Rotation.NORMAL);
    }

    GridDrag rotate() {
        if (!item.template().rotatable()) return this;
        var size = item.template().size();
        return rotation == Rotation.NORMAL
                ? new GridDrag(item,size.height()-1-dy,dx,Rotation.QUARTER_TURN)
                : new GridDrag(item,dy,size.height()-1-dx,Rotation.NORMAL);
    }

    Grid target(Surface s, int x, int y, List<Entry> items) {
        if (s == null || !s.contains(x,y) || wouldCycle(s.parent(),items)) return null;
        int col = s.col(x)-dx, row = s.row(y)-dy;
        var size = item.template().footprint(rotation);
        if (col<0 || row<0 || col+size.width()>s.area.width() || row+size.height()>s.area.height()) return null;
        for (var other : items) {
            if (!other.id().equals(item.id()) && s.overlaps(other,col,row,size.width(),size.height())) return null;
        }
        return new Grid(s.name,col,row,rotation);
    }

    // A floating window can target any descendant. Reject broken paths as well as cycles.
    private boolean wouldCycle(UUID parent,List<Entry> items) {
        if (parent==null || item.template().layout().grids().isEmpty()) return false;
        for (int n=0;n<items.size();n++) {
            if (item.id().equals(parent)) return true;
            Entry ancestor=null;
            for (var entry:items) if (entry.id().equals(parent)) { ancestor=entry; break; }
            if (ancestor==null) return true;
            parent=ancestor.container();
            if (parent==null) return false;
        }
        return true;
    }

    record Destination(UUID parent, Grid grid) {}

    // A field drag has no lobby root, equipped-slot or stack-merge destination.
    Destination carried(Surface s, int x, int y, List<Entry> items) {
        if (s == null || s.parent() == null || item.container() == null || item.grid() == null) return null;
        var cell = target(s, x, y, items);
        if (cell == null || s.includes(item) && item.grid().equals(cell)) return null;
        return new Destination(s.parent(), cell);
    }

    Destination insertion(Entry bag, List<Entry> items) {
        if (bag.id().equals(item.container()) || wouldCycle(bag.id(),items)) return null;
        return firstPosition(bag.id(),bag.template().layout(),items);
    }

    String insertInto(Entry bag, List<Entry> items) {
        return command(insertion(bag,items));
    }

    // Follow ownership through open nested windows, independent of their screen coordinates.
    static String quickMove(Entry source, StashService.View view) {
        var entries=view.items();
        if (source.slot()!=null) {
            // Match the server's firstFit on the main grid, including rotation, without moving optimistically.
            var main = view.layout().grids().get("main");
            if (main==null) return null;
            var drag = new GridDrag(source,0,0,Rotation.NORMAL);
            var root = new Layout(java.util.Map.of("main",main),Set.of());
            return drag.transferTo(null,root,entries)==null ? null : "unequip "+source.id();
        }
        var root=source;
        for (int depth=0;root.container()!=null;depth++) {
            if (depth>=entries.size()) return null;
            UUID parent=root.container();
            root=entries.stream().filter(e -> e.id().equals(parent)).findFirst().orElse(null);
            if (root==null) return null;
        }
        var drag=new GridDrag(source,0,0,source.grid().rotation());
        if (root.slot()!=null) return drag.transferTo(null,view.layout(),entries);
        for (String slot : List.of("bag","rig","secure")) {
            for (var dest:entries) {
                if (!slot.equals(dest.slot())) continue;
                var command=drag.transferTo(dest.id(),dest.template().layout(),entries);
                if (command!=null) return command;
            }
        }
        return null;
    }

    private String transferTo(UUID parent,Layout layout,List<Entry> entries) {
        for (var other:entries) {
            if (other.grid()!=null && Objects.equals(parent,other.container()) && canMerge(other))
                return "merge "+item.id()+" "+other.id();
        }
        String command=firstSpace(parent,layout,entries);
        if (command!=null || !item.template().rotatable()) return command;
        return rotate().firstSpace(parent,layout,entries);
    }

    private String firstSpace(UUID parent,Layout layout,List<Entry> items) {
        return command(firstPosition(parent,layout,items));
    }

    private Destination firstPosition(UUID parent, Layout layout, List<Entry> items) {
        var grids = layout.grids();
        var size = item.template().footprint(rotation);
        for (var key : grids.keySet().stream().sorted(java.util.Comparator
                .comparing((String k) -> !k.equals("main")).thenComparing(k -> k)).toList()) {
            var area = grids.get(key);
            var s = new Surface(parent,key,area,0,0,1);
            for (int row=0;row<=area.height()-size.height();row++) {
                for (int col=0;col<=area.width()-size.width();col++) {
                    var grid = target(s,col+dx,row+dy,items);
                    if (grid!=null) return new Destination(parent,grid);
                }
            }
        }
        return null;
    }

    boolean canEquip(String slot, Set<String> occupied) {
        return slot != null && item.container() == null && item.grid() != null
                && slot.equals(StashService.equipmentSlot(item.template())) && !occupied.contains(slot);
    }

    boolean canMerge(Entry other) {
        return other!=null && !item.id().equals(other.id()) && item.template().equals(other.template())
                && item.charge()==other.charge() && item.quantity()<=other.template().maxStack()-other.quantity();
    }

    String command(Surface s, Grid destination) {
        return command(s,destination,false);
    }

    String command(Surface s, Grid destination, boolean split) {
        if (destination == null || (s.includes(item) && item.grid().equals(destination))) return null;
        if (split && (item.quantity()<2 || (s.includes(item) && s.overlaps(item,destination.x(),destination.y(),
                item.template().footprint(rotation).width(),item.template().footprint(rotation).height())))) return null;
        return command(new Destination(s.parent(),destination),split);
    }

    String command(Destination target) { return command(target,false); }

    private String command(Destination target, boolean split) {
        if (target==null) return null;
        var cell=target.grid();
        return (split ? "split " : "move ") + item.id() + " " + (target.parent()==null ? "root" : target.parent()) + " "
                + cell.name() + " " + cell.x() + " " + cell.y()
                + (cell.rotation() == Rotation.NORMAL ? " 0" : " 90");
    }
}
