package io.github.nanamimanatsu.mceft.storage;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletionStage;

/** Bound to the development server, with no client path to set either prices or identity. */
public final class TrialAccounts {
    private TrialAccounts() {}

    public static CompletionStage<Void> fixedPrice(AdmissionStore store) {
        // 23 at Prapor tier 1 costs ceil(23 * 21 / 100) = 5 for the 20/15 boundary example.
        return store.insurance().priceList(Map.of("mceft:cell", 23L));
    }

    public static CompletionStage<Boolean> owns(AdmissionStore store, AdmissionStore.Session session, UUID player) {
        return store.submit(() -> store.player(session).equals(player));
    }
}
