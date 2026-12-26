package io.github.nanamimanatsu.depot;

/** Invoke the actual mouse callback on the client thread during unattended checks. */
public interface DepotWheel {
    void depot$wheel(long window, double horizontal, double vertical);
}
