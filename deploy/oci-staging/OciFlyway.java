import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.flywaydb.core.Flyway;

public final class OciFlyway {
    private static final String USER = "unispace_migrator";
    private static final String SSL = "?sslMode=VERIFY_IDENTITY&connectionTimeZone=%2B00:00"
            + "&forceConnectionTimeZoneToSession=true&trustCertificateKeyStoreUrl=file:/run/db-trust/mysql-ca.p12"
            + "&trustCertificateKeyStoreType=PKCS12&trustCertificateKeyStorePassword=changeit&fallbackToSystemTrustStore=false";
    private static final String URL = "jdbc:mysql://mysql:3306/unispace_staging" + SSL;

    public static void main(String[] args) {
        String operation = args.length == 1 ? args[0] : "";
        if (!operation.equals("apply-fresh") && !operation.equals("validate")) {
            System.err.println("Specify validate or apply-fresh.");
            System.exit(64);
        }
        try {
            String password = Files.readString(Path.of("/run/secrets/mysql-migrator")).strip();
            if (!password.matches("[a-f0-9]{64}")) throw new IllegalStateException("Invalid migration secret format");
            var flyway = Flyway.configure().dataSource(URL, USER, password)
                    .locations("filesystem:/opt/staging/migrations").target("7")
                    .cleanDisabled(true).baselineOnMigrate(false).ignoreMigrationPatterns(new String[0]).load();
            if (operation.equals("apply-fresh")) {
                try (var db = DriverManager.getConnection(URL, USER, password)) {
                    verifyTls(db);
                    if (count(db, "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=DATABASE()") != 0) {
                        throw new IllegalStateException("Fresh migration target must be empty");
                    }
                }
                if (flyway.migrate().migrationsExecuted != 7) throw new IllegalStateException("Expected V1–V7");
            }
            flyway.validate();
            try (var db = DriverManager.getConnection(URL, USER, password)) {
                verifyTls(db);
                try (var statement = db.createStatement(); var rows = statement.executeQuery("""
                        SELECT version, checksum FROM flyway_schema_history
                        WHERE success AND version IS NOT NULL ORDER BY installed_rank
                        """)) {
                    for (int version = 1; version <= 7; version++) {
                        if (!rows.next() || !String.valueOf(version).equals(rows.getString(1))
                                || rows.getObject(2) == null) throw new IllegalStateException("Unexpected Flyway history");
                        System.out.println("V" + version + " checksum " + rows.getInt(2));
                    }
                    if (rows.next()) throw new IllegalStateException("Unexpected later migration");
                }
            }
            System.out.println("Verified MySQL TLS identity and V1–V7.");
        } catch (Exception failure) {
            // Never emit connection properties, credentials, or exception SQL text.
            System.err.println("Staging migration check failed (" + failure.getClass().getSimpleName() + ").");
            System.exit(1);
        }
    }

    private static int count(Connection db, String query) throws SQLException {
        try (var statement = db.createStatement(); var row = statement.executeQuery(query)) {
            if (!row.next()) throw new SQLException("Expected a count");
            return row.getInt(1);
        }
    }

    private static void verifyTls(Connection db) throws SQLException {
        try (var statement = db.createStatement(); var row = statement.executeQuery("SHOW SESSION STATUS LIKE 'Ssl_cipher'")) {
            if (!row.next() || row.getString(2).isBlank()) throw new SQLException("TLS cipher absent");
        }
    }
}
