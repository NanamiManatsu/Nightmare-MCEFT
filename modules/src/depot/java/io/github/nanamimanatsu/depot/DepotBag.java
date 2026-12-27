package io.github.nanamimanatsu.depot;

import io.github.nanamimanatsu.mceft.storage.StashService;

/** A hit test only. Moving an item onto raid ground requires the shared session. */
public interface DepotBag {
    StashService.Entry depot$target(int x, int y);
}
