package io.github.nanamimanatsu.mceft;

import io.github.nanamimanatsu.mceft.storage.StashService.Entry;

/** Local draft only. Never send a request before explicit acceptance. */
final class StashAmount {
    static final int WIDTH=420, HEIGHT=202, TRACK=300;
    final String title;
    final int x, y, max;
    private final String prefix;
    private String digits;
    boolean selected = true;
    boolean sliding;

    private StashAmount(String title,String prefix,int value,int max,int x,int y,int height) {
        if (value<1 || value>max) throw new IllegalArgumentException("Invalid default amount");
        this.title=title;
        this.prefix=prefix;
        this.max=max;
        this.x=Math.clamp(x,2,StashLayout.WIDTH-WIDTH-2);
        this.y=Math.clamp(y,2,height-HEIGHT-2);
        digits=Integer.toString(value);
    }

    static StashAmount use(Entry item,int x,int y,int height) {
        if (item.template().capacity()<=0 || item.remaining()<=0) return null;
        return new StashAmount("使用","use "+item.id()+" ",item.remaining(),item.remaining(),x,y,height);
    }

    static StashAmount quick(int key, Entry item, int height) {
        if (item == null || item.remaining() <= 0) return null;
        return new StashAmount("使用","quick "+key+" "+item.id()+" ",item.remaining(),item.remaining(),
                (StashLayout.WIDTH-WIDTH)/2,(height-HEIGHT)/2,height);
    }

    static StashAmount split(String destination,int count,int x,int y,int height) {
        if (destination==null || count<2) return null;
        return new StashAmount("拆分",destination+" ",count/2,count-1,x,y,height);
    }

    String digits() { return digits; }

    int value() { return digits.isEmpty() ? 0 : Integer.parseInt(digits); }

    String command() {
        int n=value();
        return n>=1 && n<=max ? prefix+digits : null;
    }

    void type(char c) {
        if (c<'0' || c>'9') return;
        long n=(selected ? 0L : value())*10+c-'0';
        digits=Long.toString(Math.min(n,Integer.MAX_VALUE));
        selected=false;
    }

    void erase() {
        digits=selected || digits.isEmpty() ? "" : digits.substring(0,digits.length()-1);
        selected=false;
    }

    void step(int direction) {
        digits=Integer.toString(Math.clamp((long)value()+direction,1,max));
        selected=false;
    }

    void slide(int mouseX) {
        double fraction=Math.clamp(mouseX-x-30,0,TRACK)/(double)TRACK;
        digits=Long.toString(1+Math.round(fraction*(max-1)));
        selected=false;
    }

    int knob() {
        return max==1 ? TRACK : (int)Math.round((Math.clamp(value(),1,max)-1)*(double)TRACK/(max-1));
    }
}
