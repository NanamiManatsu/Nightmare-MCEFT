package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.storage.StashService.Entry;
import java.util.*;
import static io.github.nanamimanatsu.mceft.StashLayout.*;

/** Back to front. Only the uppermost rectangle receives input, including its gutters. */
final class StashWindows {
    record GridPreview(Entry item) {
        List<String> keys() {
            return item.template().layout().grids().keySet().stream().sorted(Comparator
                    .comparing((String k) -> !k.equals("main")).thenComparing(k -> k)).toList();
        }
        int width() {
            return item.template().layout().grids().values().stream().mapToInt(s -> s.width()*CELL+7).sum()-7;
        }
        int height() {
            return item.template().layout().grids().values().stream().mapToInt(s -> s.height()*CELL).max().orElseThrow();
        }
        float scale() { return Math.min(1f,414f/width()); }

        GridDrag.Surface surface(int mx,int my,float left,float top,float scale) {
            int offset=0;
            for (String key : keys()) {
                var area=item.template().layout().grids().get(key);
                var s=new GridDrag.Surface(item.id(),key,area,left+offset*scale,top,CELL*scale);
                if (s.contains(mx,my)) return s;
                offset+=area.width()*CELL+7;
            }
            return null;
        }
    }

    record Window(GridPreview grid,int x,int y,int w,int h,float scale) {
        UUID id() { return grid.item().id(); }
        float left() { return x+(w-grid.width()*scale)/2; }
        int top() { return y+26; }
        boolean contains(int mx,int my) { return mx>=x && mx<x+w && my>=y && my<y+h; }
        boolean closeAt(int mx,int my) { return contains(mx,my) && mx>=x+w-31 && my<y+23; }
        GridDrag.Surface surface(int mx,int my) { return grid.surface(mx,my,left(),top(),scale); }
        Window move(int nx,int ny,int height) {
            return new Window(grid,Math.clamp(nx,2,WIDTH-w-2),Math.clamp(ny,2,height-h-2),w,h,scale);
        }
        static Window create(Entry item,int height) {
            var grid=new GridPreview(item);
            float scale=Math.min(1f,Math.min((WIDTH-64f)/grid.width(),(height-96f)/grid.height()));
            int w=Math.max(220,Math.round(grid.width()*scale)+12), h=Math.round(grid.height()*scale)+32;
            return new Window(grid,(WIDTH-w)/2,(height-h)/2,w,h,scale);
        }
    }

    private final List<Window> layers=new ArrayList<>();
    private int dx,dy;
    private boolean moving;

    List<Window> layers() { return Collections.unmodifiableList(layers); }
    Window front() { return layers.isEmpty() ? null : layers.getLast(); }
    Window at(int x,int y) {
        for (var w : layers.reversed()) if (w.contains(x,y)) return w;
        return null;
    }

    void sync(List<Entry> entries,int height) {
        moving=false;
        Map<UUID,Entry> current=new HashMap<>();
        for (var i:entries) if (!i.template().layout().grids().isEmpty()) current.put(i.id(),i);
        layers.removeIf(w -> !current.containsKey(w.id()));
        layers.replaceAll(w -> Window.create(current.get(w.id()),height).move(w.x(),w.y(),height));
    }

    boolean open(Entry item,int height) {
        if (item.template().layout().grids().isEmpty()) return false;
        moving=false;
        for (int i=0;i<layers.size();i++) {
            if (layers.get(i).id().equals(item.id())) {
                layers.add(layers.remove(i));
                return false;
            }
        }
        var next=Window.create(item,height);
        if (!layers.isEmpty()) {
            var last=front();
            var choices=List.of(next.move(last.x()-next.w()-12,last.y(),height),
                    next.move(last.x()+last.w()+12,last.y(),height),
                    next.move(last.x(),last.y()+last.h()+12,height),
                    next.move(last.x(),last.y()-next.h()-12,height));
            next=choices.stream().filter(c -> layers.stream().noneMatch(w ->
                    c.x()<w.x()+w.w() && w.x()<c.x()+c.w() && c.y()<w.y()+w.h() && w.y()<c.y()+c.h()))
                    .findFirst().orElse(next.move(last.x()+36,last.y()+30,height));
        }
        layers.add(next);
        return true;
    }

    boolean press(int x,int y,int button) {
        var w=at(x,y);
        if (w==null) return false;
        layers.remove(w);
        layers.add(w);
        if (button==0 && w.closeAt(x,y)) return close();
        if (button==0 && y<w.y()+24) {
            dx=x-w.x();
            dy=y-w.y();
            moving=true;
        }
        return w.surface(x,y)==null;
    }

    boolean moving() { return moving; }
    void drag(int x,int y,int height) {
        if (moving) layers.set(layers.size()-1,front().move(x-dx,y-dy,height));
    }
    void release() { moving=false; }
    boolean close() {
        moving=false;
        if (layers.isEmpty()) return false;
        layers.removeLast();
        return true;
    }
}
