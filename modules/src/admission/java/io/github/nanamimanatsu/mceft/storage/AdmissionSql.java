package io.github.nanamimanatsu.mceft.storage;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** One local database per server. Only the admission worker uses the connection after startup. */
final class AdmissionSql implements AutoCloseable {
    interface Row<T> { T read(ResultSet rs) throws SQLException; }
    interface Work<T> { T run() throws SQLException; }

    private static final int APPLICATION_ID = 0x4D434531; // MCE1
    private final Connection db;
    volatile AdmissionMetrics metrics;
    private final int schemaVersion;

    boolean sharedLoot() { return schemaVersion >= 3; }
    boolean settles() { return schemaVersion >= 4; }
    boolean scav() { return schemaVersion >= 5; }
    boolean insured() { return schemaVersion >= 6; }
    boolean scheduled() { return schemaVersion >= 7; }
    boolean rearranges() { return schemaVersion >= 8; }

    AdmissionSql(Path file) throws SQLException, IOException {
        this(file, false);
    }

    AdmissionSql(Path file, boolean create) throws SQLException, IOException {
        this(file, create, false);
    }

    AdmissionSql(Path file, boolean create, boolean fields) throws SQLException, IOException {
        this(file, create, fields ? 2 : 1);
    }

    AdmissionSql(Path file, boolean create, int schemaVersion) throws SQLException, IOException {
        if (schemaVersion < 1 || schemaVersion > 8) throw new IllegalArgumentException("Unknown schema");
        this.schemaVersion = schemaVersion;
        // Reserve a new name exactly once. Opening an absent or empty save must fail closed.
        if (create) Files.createFile(file);
        if (!Files.isRegularFile(file)) throw new IOException("Admission file is missing");
        db = DriverManager.getConnection("jdbc:sqlite:" + file.toUri().toASCIIString() + "?mode=rw");
        try {
            execute("PRAGMA busy_timeout=0");
            expect("PRAGMA foreign_keys=ON", "PRAGMA foreign_keys", "1");
            // A second adapter must not be able to authorize a stale connection to the same file.
            expect("PRAGMA locking_mode=EXCLUSIVE", "PRAGMA locking_mode", "exclusive");
            int version = integer("PRAGMA user_version");
            int application = integer("PRAGMA application_id");
            if (create ? version != 0 || application != 0 || integer("SELECT count(*) FROM sqlite_schema") != 0
                    : version != schemaVersion || application != APPLICATION_ID) {
                throw new SQLException("Wrong trial database or unsupported schema version");
            }
            expect("PRAGMA journal_mode=WAL", "PRAGMA journal_mode", "wal");
            expect("PRAGMA synchronous=FULL", "PRAGMA synchronous", "2");
            if (create) createSchema();
            if (!one("PRAGMA integrity_check", rs -> rs.getString(1)).equals("ok")
                    || !list("PRAGMA foreign_key_check", rs -> rs.getString(1)).isEmpty()) {
                throw new SQLException("Failed admission database integrity check");
            }
        } catch (SQLException | IOException | RuntimeException failure) {
            close();
            throw failure;
        }
    }

    private void expect(String setting, String query, String expected) throws SQLException {
        execute(setting);
        if (!expected.equalsIgnoreCase(one(query, rs -> rs.getString(1)))) {
            throw new SQLException("Unavailable database setting: " + setting);
        }
    }

    private static String schema(String name) throws IOException {
        try (var in = AdmissionSql.class.getResourceAsStream("/mceft/" + name + ".sql")) {
            if (in == null) throw new IOException("Missing trial schema: " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private void createSchema() throws SQLException, IOException {
        boolean fields = schemaVersion >= 2;
        String sql = schema("admission-v1") + (fields ? schema("field-v2") : "")
                + (sharedLoot() ? schema("loot-v3") : "") + (settles() ? schema("pmc-v4") : "")
                + (scav() ? schema("scav-v5") + schema(insured() ? "insurance-v6" : "handoff-v5")
                + schema("handoff-log-v5") : "") + (scheduled() ? schema("maintenance-v7") : "")
                + (rearranges() ? schema("loot-v8") : "");
        transaction(() -> {
            execute("PRAGMA application_id=" + APPLICATION_ID);
            for (var command : sql.split(";")) if (!command.isBlank()) execute(command);
            if (fields) FieldLedger.pin(this);
            return null;
        });
    }

    private void execute(String sql) throws SQLException {
        try (var command = db.createStatement()) {
            command.execute(sql);
        }
    }

    <T> T transaction(Work<T> work) throws SQLException {
        execute("BEGIN IMMEDIATE");
        try {
            T result = work.run();
            var sample = metrics;
            long start = sample == null ? 0 : System.nanoTime();
            execute("COMMIT");
            if (sample != null) sample.committed(System.nanoTime() - start);
            return result;
        } catch (SQLException | RuntimeException | Error failure) {
            try {
                execute("ROLLBACK");
            } catch (SQLException rollback) {
                failure.addSuppressed(rollback);
                close();
            }
            throw failure;
        }
    }

    private static void bind(PreparedStatement statement, Object[] values) throws SQLException {
        for (int i = 0; i < values.length; i++) {
            Object value = values[i];
            statement.setObject(i + 1, value instanceof UUID ? value.toString() : value);
        }
    }

    int update(String sql, Object... values) throws SQLException {
        try (var statement = db.prepareStatement(sql)) {
            bind(statement, values);
            return statement.executeUpdate();
        }
    }

    <T> List<T> list(String sql, Row<T> row, Object... values) throws SQLException {
        try (var statement = db.prepareStatement(sql)) {
            bind(statement, values);
            try (var rs = statement.executeQuery()) {
                var rows = new ArrayList<T>();
                while (rs.next()) rows.add(row.read(rs));
                return rows;
            }
        }
    }

    <T> Optional<T> find(String sql, Row<T> row, Object... values) throws SQLException {
        var rows = list(sql, row, values);
        if (rows.size() > 1) throw new SQLException("Non-unique admission record");
        return rows.stream().findFirst();
    }

    <T> T one(String sql, Row<T> row, Object... values) throws SQLException {
        return find(sql, row, values).orElseThrow(() -> new SQLException("Missing admission record"));
    }

    int integer(String sql, Object... values) throws SQLException {
        return one(sql, rs -> Math.toIntExact(rs.getLong(1)), values);
    }

    @Override public void close() throws SQLException { db.close(); }
}
