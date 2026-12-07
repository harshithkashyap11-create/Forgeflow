package com.forgeflow.factorytime;

import java.sql.DriverManager;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Read-only preflight for the legacy factory-local assignment endpoints. */
public final class LegacyTimestampCheck {
    private static final DateTimeFormatter SQL_TIME = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSSSSSSSS");
    private LegacyTimestampCheck() {}

    static String classify(LocalDateTime time, ZoneId zone) {
        int offsets = zone.getRules().getValidOffsets(time).size();
        return offsets == 0 ? "GAP" : offsets == 1 ? "UNIQUE" : "OVERLAP";
    }

    public static void main(String[] args) {
        if (args.length != 1) {
            System.err.println("Supply the historical factory IANA time zone as the only argument.");
            System.exit(2);
        }
        String url = System.getenv("FORGEFLOW_DB_URL");
        String user = System.getenv("FORGEFLOW_DB_USER");
        String password = System.getenv("FORGEFLOW_DB_PASSWORD");
        if (url == null || user == null || password == null || !url.startsWith("jdbc:oracle:")) {
            System.err.println("Set the Oracle URL, user and password environment variables.");
            System.exit(2);
        }
        try {
            ZoneId zone = ZoneId.of(args[0]);
            int checked = 0, problems = 0;
            try (var connection = DriverManager.getConnection(url, user, password);
                 var statement = connection.prepareStatement("SELECT id, TO_CHAR(scheduled_start, 'YYYY-MM-DD HH24:MI:SS.FF9'), TO_CHAR(scheduled_end, 'YYYY-MM-DD HH24:MI:SS.FF9') FROM assignments ORDER BY id");
                 var rows = statement.executeQuery()) {
                while (rows.next()) {
                    checked++;
                    for (int column = 2; column <= 3; column++) {
                        String local = rows.getString(column);
                        String result = classify(LocalDateTime.parse(local, SQL_TIME), zone);
                        if (!"UNIQUE".equals(result)) {
                            problems++;
                            System.out.printf("Assignment %d %s %s: %s%n", rows.getLong(1),
                                column == 2 ? "start" : "end", local, result);
                        }
                    }
                }
            }
            System.out.printf("Checked %d assignments in %s; %d endpoint(s) need review.%n", checked, zone, problems);
            if (problems != 0) System.exit(1);
        } catch (Exception e) {
            // Driver exception messages may contain connection details; do not print them.
            System.err.println("Preflight failed. Check the zone, connection and schema configuration.");
            System.exit(2);
        }
    }
}
