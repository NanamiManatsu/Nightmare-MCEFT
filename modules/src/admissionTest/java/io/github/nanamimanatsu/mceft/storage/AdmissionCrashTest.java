package io.github.nanamimanatsu.mceft.storage;

import io.github.nanamimanatsu.mceft.catalog.ItemCatalog;
import io.github.nanamimanatsu.mceft.storage.Admission.Receipt;
import io.github.nanamimanatsu.mceft.storage.AdmissionLedger.Cut;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static io.github.nanamimanatsu.mceft.storage.Admission.Reason.NOT_READY;
import static org.junit.jupiter.api.Assertions.*;

class AdmissionCrashTest extends AdmissionFixture {
    static final int CRASH = 73;

    /** Runs only in a child JVM. No finally blocks, close(), or shutdown hooks at the chosen cut. */
    public static void main(String[] args) throws Exception {
        var database = Path.of(args[0]);
        var stop = Cut.valueOf(args[1]);
        var catalog = ItemCatalog.load(database.getParent().resolve("templates"));
        try (var store = new AdmissionStore(database, catalog, 4, false, point -> {
            if (point == stop) Runtime.getRuntime().halt(CRASH);
        })) {
            var a = await(store.connect(A));
            var b = await(store.connect(B));
            // Leave a real, committed record in WAL even if the next transaction fits in the page cache.
            var prior = plan(200, A, B);
            ready(store, a, b, prior);
            await(store.cancel(b, prior));
            ready(store, a, b, PLAN);
            await(store.commit(a, PLAN));
        }
        throw new AssertionError("Missed crash probe " + stop);
    }

    static void crashChild(Class<?> main, Path file, Enum<?> cut) throws Exception {
        var java = ProcessHandle.current().info().command().orElseThrow();
        var log = file.resolveSibling("child.log");
        var child = new ProcessBuilder(java, "-cp", System.getProperty("mceft.admission.classpath"),
                main.getName(), file.toString(), cut.name())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(child.waitFor(25, TimeUnit.SECONDS), "Crash probe timed out");
            // A halted JVM can leave a truncated character or native launcher output.
            // Never let decoding the optional diagnostics hide the actual exit status.
            int exit = child.exitValue();
            assertEquals(CRASH, exit, exit == CRASH ? "" : new String(Files.readAllBytes(log), StandardCharsets.UTF_8));
        } finally {
            if (child.isAlive()) child.destroyForcibly().waitFor();
        }
        assertTrue(Files.size(Path.of(file + "-wal")) > 0, "Expected an unclosed WAL");
    }

    private void interruptAt(Cut cut) throws Exception {
        try (var store = open()) {
            seed(store);
        }
        crashChild(getClass(), file, cut);
        boolean committed = cut == Cut.AFTER_COMMIT;
        census(committed);
        Receipt original;
        try (var store = open()) {
            var a = await(store.connect(A));
            var b = await(store.connect(B));
            rejects(Admission.Reason.CANCELLED, store.result(b, plan(200, A, B)));
            if (committed) {
                original = assertAdmitted(store, a, b);
            } else {
                assertPrepared(store, a, b);
                assertTrue(await(store.result(a, PLAN)).isEmpty());
                assertTrue(await(store.result(b, PLAN)).isEmpty());
                rejects(NOT_READY, store.commit(a, PLAN));
                ready(store, a, b, PLAN);
                original = await(store.commit(a, PLAN));
            }
            assertEquals(original, await(store.commit(a, PLAN)));
            assertEquals(original, assertAdmitted(store, a, b));
            assertEquals(0, await(store.importCopies(List.of(alice, bob))));
        }
        census(true);
    }

    // Inspect durable rows independently of the service's projections and import path.
    private void census(boolean admitted) throws Exception {
        try (var sql = new AdmissionSql(file)) {
            assertEquals(2, sql.integer("SELECT count(*) FROM profiles"));
            assertEquals(1, sql.integer("SELECT count(*) FROM admissions WHERE raid IS NULL AND request=?", id(200)));
            assertEquals(admitted ? 2 : 1, sql.integer("SELECT count(*) FROM admissions"));
            assertEquals(admitted ? 1 : 0, sql.integer("SELECT count(DISTINCT ground) FROM admissions"));
            assertEquals(admitted ? 2 : 0, sql.integer("SELECT count(*) FROM participants"));
            assertEquals(admitted ? 7 : 4, sql.integer("SELECT count(*) FROM roots"));
            assertEquals(9, sql.integer("SELECT count(*) FROM items"));
            assertEquals(1, sql.integer("SELECT count(*) FROM items WHERE id=?", BAG.value()));
            assertEquals(1, sql.integer("SELECT count(*) FROM items WHERE id=? AND parent=? AND charge=72",
                    CELL.value(), BAG.value()));
            assertEquals(admitted ? 2 : 6, sql.integer("SELECT sum(found) FROM items"));
            assertEquals(2, sql.integer("""
                    SELECT count(*) FROM profiles p JOIN roots r ON r.id=p.stash JOIN items i ON i.root=r.id
                    WHERE i.found=1 AND i.quantity=10 AND i.version=0 AND r.version=7
                    """));
            assertEquals(2, sql.integer("""
                    SELECT count(*) FROM profiles p JOIN roots r ON r.id=p.equipment WHERE r.version=?
                    """, admitted ? 8 : 7));
            assertEquals(admitted ? 1 : 0, sql.integer("SELECT version FROM items WHERE id=?", BAG.value()));
            assertEquals(admitted ? 1 : 0, sql.integer("SELECT version FROM items WHERE id=?", CELL.value()));
            assertEquals(1, sql.integer("PRAGMA foreign_keys"));
            assertEquals(2, sql.integer("PRAGMA synchronous"));
            assertEquals("wal", sql.one("PRAGMA journal_mode", rs -> rs.getString(1)));
            System.out.println("SQLite " + sql.one("SELECT sqlite_version()", rs -> rs.getString(1))
                    + ", active participants=" + sql.integer("SELECT count(*) FROM participants"));
        }
    }

    @Test void haltAfterFirstMemberRollsBackBoth() throws Exception { interruptAt(Cut.FIRST_MEMBER); }
    @Test void haltBeforeCommitRollsBackBoth() throws Exception { interruptAt(Cut.BEFORE_COMMIT); }
    @Test void haltAfterCommitBeforeReplyRetainsBoth() throws Exception { interruptAt(Cut.AFTER_COMMIT); }
}
