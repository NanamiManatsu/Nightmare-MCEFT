package io.github.nanamimanatsu.mceft.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

/** Dev-only fixture. Delay exactly one settlement inside the transaction, before SQLite COMMIT.
 * Never issue file locks, reduce durability, change a game clock or sleep the server thread here. */
public final class SettlementHold {
    public static final int MILLIS = 600;
    private volatile long start, end, confirmed;
    private SettlementHold() {}

    public static CompletionStage<SettlementHold> arm(AdmissionStore store, Path ledger) {
        return store.submit(() -> {
            var delay = new SettlementHold();
            store.results().instrument(cut -> {
                if (cut == SettlementStore.Cut.BEFORE_COMMIT && delay.start == 0) {
                    verifyVisible(ledger, 0);
                    delay.hold();
                }
                if (cut == SettlementStore.Cut.AFTER_COMMIT && delay.confirmed == 0) {
                    verifyVisible(ledger, 1);
                    delay.confirmed = System.nanoTime();
                }
            });
            return delay;
        });
    }

    // The real database stays EXCLUSIVE. Only this one trial writer can change it, and it is
    // stopped inside this synchronous callback. Check what a fresh opener recovers at each cut.
    private static void verifyVisible(Path ledger, int settled) {
        Path copy;
        try {
            var dir = Files.createDirectory(ledger.resolveSibling("witness-" + settled));
            copy = Files.copy(ledger, dir.resolve(ledger.getFileName()));
            var wal = ledger.resolveSibling(ledger.getFileName() + "-wal");
            Files.copy(wal, dir.resolve(wal.getFileName()));
        } catch (IOException e) {
            throw new IllegalStateException("Could not capture isolated trial snapshot", e);
        }
        String url = "jdbc:sqlite:" + copy.toUri().toASCIIString() + "?mode=ro";
        try (var db = DriverManager.getConnection(url);
             var statement = db.createStatement();
             var rows = statement.executeQuery("SELECT (SELECT count(*) FROM pmc_results), "
                     + "count(*), sum(active) FROM participants")) {
            if (!rows.next() || rows.getInt(1) != settled || rows.getInt(2) != 4 || rows.getInt(3) != 4 - settled)
                throw new IllegalStateException("Incomplete or premature settlement visible to other readers");
        } catch (SQLException e) {
            throw new IllegalStateException("Read-only verification failed", e);
        }
    }

    private void hold() {
        start = System.nanoTime();
        try {
            TimeUnit.MILLISECONDS.sleep(MILLIS);
            end = System.nanoTime();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted controlled delay", e);
        }
    }

    public long start() { return start; }
    public long end() { return end; }
    public long confirmed() { return confirmed; }
}
