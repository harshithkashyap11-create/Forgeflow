import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Offline logical data recovery for a disposable ForgeFlow Oracle fixture. */
public final class FixtureRecovery {
    private static final String MAGIC = "FORGEFLOW-ORACLE-FIXTURE-2";
    private static final int MAX_CELL_BYTES = 32 * 1024 * 1024;
    private record Column(String name, String type) {}
    private record KeyConstraint(String table, String name) {}

    public static void main(String[] args) throws Exception {
        if (args.length != 2 || !List.of("export", "restore").contains(args[0])) {
            throw new IllegalArgumentException("Usage: FixtureRecovery export|restore filename");
        }
        try (var db = DriverManager.getConnection(required("FORGEFLOW_DB_URL"), required("FORGEFLOW_DB_USER"),
                required("FORGEFLOW_DB_PASSWORD"))) {
            checkOwner(db);
            Path file = Path.of(args[1]);
            if (args[0].equals("export")) exportFixture(db, file);
            else restoreFixture(db, file);
        }
    }

    private static void checkOwner(Connection db) throws SQLException {
        try (var statement = db.createStatement();
             var rows = statement.executeQuery("""
                 SELECT SYS_CONTEXT('USERENV','SESSION_USER'),SYS_CONTEXT('USERENV','CURRENT_SCHEMA') FROM dual
                 """)) {
            rows.next();
            String owner = rows.getString(1);
            if (owner == null || !owner.matches("FF_TEST_[A-Z0-9_]+") || !owner.equals(rows.getString(2)))
                throw new IllegalArgumentException("Use an isolated FF_TEST_ schema connected as its owner.");
        }
    }

    private static void exportFixture(Connection db, Path file) throws Exception {
        db.setTransactionIsolation(Connection.TRANSACTION_SERIALIZABLE);
        db.setAutoCommit(false);
        var schema = columns(db);
        if (Files.exists(file)) throw new IllegalArgumentException("Choose a new backup filename.");
        Path partial = file.resolveSibling(file.getFileName() + ".partial");
        long total = 0;
        try {
            try (var out = new DataOutputStream(new BufferedOutputStream(
                    Files.newOutputStream(partial, java.nio.file.StandardOpenOption.CREATE_NEW)))) {
                out.writeUTF(MAGIC);
                out.writeLong(scalar(db, "SELECT MAX(version_no) FROM forgeflow_schema_history"));
                out.writeInt(schema.size());
                for (var table : schema.entrySet()) {
                    out.writeUTF(table.getKey());
                    long count = scalar(db, "SELECT COUNT(*) FROM " + identifier(table.getKey()));
                    out.writeLong(count);
                    total += count;
                    var names = table.getValue().stream().map(column -> identifier(column.name())).toList();
                    try (var statement = db.createStatement();
                         var rows = statement.executeQuery("SELECT " + String.join(",", names) + " FROM " + identifier(table.getKey()))) {
                        long rowsWritten = 0;
                        while (rows.next()) {
                            for (int index = 0; index < table.getValue().size(); index++) {
                                var column = table.getValue().get(index);
                                writeCell(out, readCell(rows, index + 1, column.type()));
                            }
                            rowsWritten++;
                        }
                        if (rowsWritten != count) throw new IllegalStateException("Source row count changed during export.");
                    }
                }
            }
            Files.move(partial, file, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            db.rollback();
        }
        System.out.printf("Exported %d tables and %d rows%n", schema.size(), total);
    }

    private static void restoreFixture(Connection db, Path file) throws Exception {
        var schema = columns(db);
        var installedRows = Map.of("FACTORY_PLANNING_STATE", 1L, "FORGEFLOW_SCHEMA_HISTORY",
            scalar(db, "SELECT MAX(version_no) FROM forgeflow_schema_history"),
            "FACTORY_DEPARTMENTS", 4L, "FACTORY_SKILLS", 1L, "FACTORY_SHIFTS", 1L);
        for (String table : schema.keySet()) {
            if (scalar(db, "SELECT COUNT(*) FROM " + identifier(table)) != installedRows.getOrDefault(table, 0L))
                throw new IllegalArgumentException("The restore target must be freshly installed and unseeded: " + table);
        }
        long total = 0;
        try (var in = new DataInputStream(new BufferedInputStream(Files.newInputStream(file)))) {
            if (!MAGIC.equals(in.readUTF()) || scalar(db, "SELECT MAX(version_no) FROM forgeflow_schema_history") != in.readLong()
                    || schema.size() != in.readInt())
                throw new IllegalArgumentException("Install the same ForgeFlow schema version before restoring.");
            var constraints = foreignKeys(db);
            for (var constraint : constraints) alterConstraint(db, constraint, "DISABLE");
            db.setAutoCommit(false);
            try {
                for (String name : schema.keySet()) execute(db, "DELETE FROM " + identifier(name));
                var seen = new java.util.HashSet<String>();
                for (int tableNumber = 0; tableNumber < schema.size(); tableNumber++) {
                    String name = in.readUTF();
                    long rows = in.readLong();
                    if (rows < 0 || !schema.containsKey(name) || !seen.add(name)) throw new IOException("Invalid backup table.");
                    restoreTable(db, in, name, schema.get(name), rows);
                    total += rows;
                }
                if (in.read() != -1) throw new IOException("Unexpected trailing backup data.");
                db.commit();
            } catch (Exception failure) {
                db.rollback();
                throw failure;
            }
            for (var constraint : constraints) alterConstraint(db, constraint, "ENABLE VALIDATE");
            resetIdentities(db);
            execute(db, "BEGIN ff_assert_factory_integrity(); END;");
        }
        System.out.printf("Restored and checked %d tables and %d rows%n", schema.size(), total);
    }

    private static void restoreTable(Connection db, DataInputStream in, String name, List<Column> columns, long rows)
            throws SQLException, IOException {
        String keys = String.join(",", columns.stream().map(column -> identifier(column.name())).toList());
        String binds = String.join(",", java.util.Collections.nCopies(columns.size(), "?"));
        try (var statement = db.prepareStatement("INSERT INTO " + identifier(name) + " (" + keys + ") VALUES (" + binds + ")")) {
            for (long row = 0; row < rows; row++) {
                for (int index = 0; index < columns.size(); index++) {
                    String value = readString(in);
                    String type = columns.get(index).type();
                    int parameter = index + 1;
                    if (value == null) statement.setNull(parameter, sqlType(type));
                    else if (type.equals("NUMBER")) statement.setBigDecimal(parameter, new java.math.BigDecimal(value));
                    else if (type.equals("DATE") || type.startsWith("TIMESTAMP"))
                        statement.setObject(parameter, LocalDateTime.parse(value));
                    else if (type.equals("CLOB")) statement.setCharacterStream(parameter, new java.io.StringReader(value), value.length());
                    else statement.setString(parameter, value);
                }
                statement.addBatch();
                if ((row + 1) % 100 == 0) statement.executeBatch();
            }
            statement.executeBatch();
        }
        if (scalar(db, "SELECT COUNT(*) FROM " + identifier(name)) != rows) throw new SQLException("Restore count mismatch in " + name);
    }

    private static Map<String, List<Column>> columns(Connection db) throws SQLException {
        var tables = new LinkedHashMap<String, List<Column>>();
        try (var statement = db.createStatement();
             var rows = statement.executeQuery("""
                 SELECT t.table_name,c.column_name,c.data_type FROM user_tables t
                 JOIN user_tab_columns c ON c.table_name=t.table_name
                 WHERE t.nested='NO' AND t.temporary='N' ORDER BY t.table_name,c.column_id
                 """)) {
            while (rows.next()) {
                var column = new Column(rows.getString(2), rows.getString(3));
                sqlType(column.type());
                tables.computeIfAbsent(rows.getString(1), ignored -> new ArrayList<>()).add(column);
            }
        }
        return tables;
    }

    private static List<KeyConstraint> foreignKeys(Connection db) throws SQLException {
        var keys = new ArrayList<KeyConstraint>();
        try (var statement = db.createStatement();
             var rows = statement.executeQuery("SELECT table_name,constraint_name FROM user_constraints WHERE constraint_type='R' ORDER BY constraint_name")) {
            while (rows.next()) keys.add(new KeyConstraint(rows.getString(1), rows.getString(2)));
        }
        return keys;
    }

    private static void alterConstraint(Connection db, KeyConstraint constraint, String action) throws SQLException {
        execute(db, "ALTER TABLE " + identifier(constraint.table()) + " " + action + " CONSTRAINT " + identifier(constraint.name()));
    }

    private static void resetIdentities(Connection db) throws SQLException {
        var identities = new ArrayList<String>();
        try (var statement = db.createStatement();
             var rows = statement.executeQuery("SELECT table_name,column_name FROM user_tab_identity_cols")) {
            while (rows.next()) identities.add("ALTER TABLE " + identifier(rows.getString(1)) + " MODIFY " +
                identifier(rows.getString(2)) + " GENERATED BY DEFAULT AS IDENTITY (START WITH LIMIT VALUE)");
        }
        for (String reset : identities) execute(db, reset);
    }

    private static int sqlType(String type) {
        if (type.startsWith("TIMESTAMP")) return java.sql.Types.TIMESTAMP;
        return switch (type) {
            case "NUMBER" -> java.sql.Types.NUMERIC;
            case "DATE" -> java.sql.Types.DATE;
            case "VARCHAR2", "CHAR" -> java.sql.Types.VARCHAR;
            case "CLOB" -> java.sql.Types.CLOB;
            default -> throw new IllegalArgumentException("Unsupported fixture column type " + type);
        };
    }

    private static String readCell(ResultSet row, int index, String type) throws SQLException {
        Object value = type.equals("DATE") || type.startsWith("TIMESTAMP")
            ? row.getObject(index, LocalDateTime.class) : row.getString(index);
        return value == null ? null : value.toString();
    }

    private static void writeCell(DataOutputStream out, String value) throws IOException {
        if (value == null) {
            out.writeInt(-1);
            return;
        }
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_CELL_BYTES) throw new IOException("Fixture cell exceeds supported size.");
        out.writeInt(bytes.length);
        out.write(bytes);
    }

    private static String readString(DataInputStream in) throws IOException {
        int size = in.readInt();
        if (size == -1) return null;
        if (size < 0 || size > MAX_CELL_BYTES) throw new IOException("Invalid backup cell length.");
        byte[] bytes = new byte[size];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static long scalar(Connection db, String sql) throws SQLException {
        try (var statement = db.createStatement(); var rows = statement.executeQuery(sql)) {
            rows.next();
            return rows.getLong(1);
        }
    }

    private static void execute(Connection db, String sql) throws SQLException {
        try (var statement = db.createStatement()) { statement.execute(sql); }
    }

    private static String identifier(String name) {
        if (!name.matches("[A-Z][A-Z0-9_$#]*")) throw new IllegalArgumentException("Unsupported fixture identifier.");
        return "\"" + name + "\"";
    }

    private static String required(String variable) {
        String value = System.getenv(variable);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Set " + variable);
        return value;
    }
}
