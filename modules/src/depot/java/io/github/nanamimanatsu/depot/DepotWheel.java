package io.github.nanamimanatsu.depot;

/** Invoke the actual mouse callback on the client thread during unattended checks. */
public interface DepotWheel {
    void depot$move(long window, double x, double y);
    void depot$button(long window, int button, int action, int mods);
    void depot$wheel(long window, double horizontal, double vertical);
}
