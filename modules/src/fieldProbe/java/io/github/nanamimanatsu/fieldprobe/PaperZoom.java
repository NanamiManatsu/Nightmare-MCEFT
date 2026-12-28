package io.github.nanamimanatsu.fieldprobe;

/** Zoom the same 576 × 276 paper around the pointer. All coordinates are in the inventory canvas. */
final class PaperZoom {
    static final int LEFT = 74;
    private static final float MIN = 2.75f, MAX = 6f;
    private float scale = MIN, x, y;
    private boolean sliding, panning;
    private int prevX, prevY;

    static int top(int height) { return height - 60 - 236; }
    static int center(int height) { return (height + 34) / 2; }
    float scale() { return scale; }
    float x() { return x; }
    float y() { return y; }
    int knob() { return 206 - Math.round((scale - MIN) * 176 / (MAX - MIN)); }

    void reset() {
        release();
        x = y = 0;
        scale = MIN;
    }

    private void bound(int height) {
        float dx = Math.max(0, 288 * scale - 800), dy = Math.max(0, 138 * scale - (height - 200) / 2f);
        x = Math.clamp(x, -dx, dx);
        y = Math.clamp(y, -dy, dy);
    }

    private void resize(float next, int mx, int my, int height) {
        next = Math.clamp(next, MIN, MAX);
        x += (mx - 960 - x) * (1 - next / scale);
        y += (my - center(height) - y) * (1 - next / scale);
        scale = next;
        bound(height);
    }

    boolean wheel(int mx, int my, double delta, int height) {
        if (my < 49 || my >= height - 14 || !Double.isFinite(delta)) return false;
        resize((float) (scale + delta * .5), mx, my, height);
        return true;
    }

    boolean press(int mx, int my, int height) {
        release();
        if (my < 49 || my >= height - 14) return false;
        int at = my - top(height);
        if (mx >= LEFT && mx < LEFT + 20 && at >= 0 && at < 236) {
            if (at < 20 || at >= 216) resize(scale + (at < 20 ? .5f : -.5f), 960, center(height), height);
            else {
                sliding = true;
                drag(mx, my, height);
            }
        } else {
            panning = true;
            prevX = mx;
            prevY = my;
        }
        return true;
    }

    void drag(int mx, int my, int height) {
        if (sliding) resize(MIN + (206 - my + top(height)) * (MAX - MIN) / 176, 960, center(height), height);
        if (panning) {
            x += mx - prevX;
            y += my - prevY;
            prevX = mx;
            prevY = my;
            bound(height);
        }
    }

    void release() { sliding = panning = false; }
}
