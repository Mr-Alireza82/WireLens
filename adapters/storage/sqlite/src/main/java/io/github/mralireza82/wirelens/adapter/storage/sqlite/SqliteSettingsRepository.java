package io.github.mralireza82.wirelens.adapter.storage.sqlite;

import io.github.mralireza82.wirelens.inspection.application.render.Radix;
import io.github.mralireza82.wirelens.inspection.application.render.RenderSettings;
import io.github.mralireza82.wirelens.inspection.application.render.TextEncoding;
import io.github.mralireza82.wirelens.presentation.traffic.settings.SettingsRepository;
import io.github.mralireza82.wirelens.presentation.traffic.settings.UserSettings;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Stores user settings in an SQLite database as key/value rows.
 *
 * <p><b>Several copies of the app may run at once</b> (the portable app is not single-instance) and share one
 * database file. Three things keep that safe:
 * <ul>
 *   <li><b>WAL journal mode</b>: readers never block the writer and the writer never blocks readers; a crash
 *       mid-write leaves the last committed state.</li>
 *   <li><b>Short {@code BEGIN IMMEDIATE} transactions with a busy timeout</b>: a writer takes the write lock up
 *       front, and another copy that wants to write waits (up to {@link #BUSY_TIMEOUT_MS}) instead of failing.
 *       Every save is atomic: all of its rows or none.</li>
 *   <li><b>Unit of work with change tracking</b>: the repository remembers the values it last read or wrote and a
 *       save writes only the keys that this copy changed. Two copies that change different settings both keep
 *       their change (no lost update); for the same key, the last save wins, which is what a user expects.</li>
 * </ul>
 * Any unreadable value falls back to its default, so a damaged or older database never stops the app; a database
 * that cannot be opened at all is logged and the defaults are used.
 */
public final class SqliteSettingsRepository implements SettingsRepository {
    static final int BUSY_TIMEOUT_MS = 5_000;
    private static final System.Logger LOG = System.getLogger(SqliteSettingsRepository.class.getName());
    private static final int SCHEMA_VERSION = 1;
    private static final String UPSERT = "INSERT INTO settings(key, value) VALUES (?, ?) "
            + "ON CONFLICT(key) DO UPDATE SET value = excluded.value";

    private final String url;
    private final Properties connectionOptions = new Properties();
    /** What this copy last read from or wrote to the database: the base for change tracking. */
    private final Map<String, String> known = new HashMap<>();
    private final AtomicInteger failedSaves = new AtomicInteger();

    public SqliteSettingsRepository(Path database) {
        try {
            Path parent = database.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot create the folder for " + database, e);
        }
        this.url = "jdbc:sqlite:" + database.toAbsolutePath();
        connectionOptions.setProperty("journal_mode", "WAL");
        connectionOptions.setProperty("synchronous", "NORMAL");
        connectionOptions.setProperty("busy_timeout", Integer.toString(BUSY_TIMEOUT_MS));
        connectionOptions.setProperty("transaction_mode", "IMMEDIATE");
        connectionOptions.setProperty("foreign_keys", "true");
        try (Connection connection = open()) {
            migrate(connection);
        } catch (SQLException e) {
            LOG.log(System.Logger.Level.WARNING, "Cannot prepare " + url + "; settings will not be kept", e);
        }
    }

    @Override
    public synchronized UserSettings load() {
        UserSettings d = UserSettings.DEFAULTS;
        Map<String, String> values;
        try {
            values = readAll();
        } catch (SQLException e) {
            LOG.log(System.Logger.Level.WARNING, "Cannot read settings from " + url + "; using defaults", e);
            return d;
        }
        // A missing row means "the default": record it as such, so a save does not write defaults over another
        // copy's change.
        known.clear();
        known.putAll(toRows(d));
        known.putAll(values);
        try {
            return new UserSettings(
                    values.getOrDefault("listen.address", d.listenAddress()),
                    values.getOrDefault("listen.port", d.listenPort()),
                    values.getOrDefault("destination.address", d.destinationAddress()),
                    values.getOrDefault("destination.port", d.destinationPort()),
                    view(values, "view.source.", d.sourceView()),
                    view(values, "view.destination.", d.destinationView()),
                    bool(values.get("theme.dark"), d.darkTheme()),
                    integer(values.get("history.limit"), d.historyLimit()));
        } catch (RuntimeException e) {
            LOG.log(System.Logger.Level.WARNING, "Ignoring unreadable settings", e);
            return d;
        }
    }

    @Override
    public synchronized void save(UserSettings settings) {
        Map<String, String> changed = new LinkedHashMap<>();
        toRows(settings).forEach((key, value) -> {
            if (!value.equals(known.get(key))) {
                changed.put(key, value);
            }
        });
        if (changed.isEmpty()) {
            return;
        }
        try (Connection connection = open()) {
            connection.setAutoCommit(false);
            try (PreparedStatement upsert = connection.prepareStatement(UPSERT)) {
                for (Map.Entry<String, String> entry : changed.entrySet()) {
                    upsert.setString(1, entry.getKey());
                    upsert.setString(2, entry.getValue());
                    upsert.addBatch();
                }
                upsert.executeBatch();
                connection.commit();
                known.putAll(changed);
            } catch (SQLException e) {
                connection.rollback();
                throw e;
            }
        } catch (SQLException e) {
            failedSaves.incrementAndGet();
            LOG.log(System.Logger.Level.WARNING, "Could not save settings to " + url, e);
        }
    }

    /** Saves that failed since start-up (for tests and diagnostics). */
    int failedSaves() {
        return failedSaves.get();
    }

    /** Raw access for tests: writes one value as-is, like another copy of the app or a damaged file would. */
    void put(String key, String value) throws SQLException {
        try (Connection connection = open(); PreparedStatement upsert = connection.prepareStatement(UPSERT)) {
            upsert.setString(1, key);
            upsert.setString(2, value);
            upsert.executeUpdate();
        }
    }

    private static Map<String, String> toRows(UserSettings settings) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("listen.address", settings.listenAddress());
        values.put("listen.port", settings.listenPort());
        values.put("destination.address", settings.destinationAddress());
        values.put("destination.port", settings.destinationPort());
        putView(values, "view.source.", settings.sourceView());
        putView(values, "view.destination.", settings.destinationView());
        values.put("theme.dark", Boolean.toString(settings.darkTheme()));
        values.put("history.limit", Integer.toString(settings.historyLimit()));
        return values;
    }

    private Map<String, String> readAll() throws SQLException {
        Map<String, String> values = new HashMap<>();
        try (Connection connection = open();
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("SELECT key, value FROM settings")) {
            while (rows.next()) {
                values.put(rows.getString(1), rows.getString(2));
            }
        }
        return values;
    }

    private Connection open() throws SQLException {
        return DriverManager.getConnection(url, connectionOptions);
    }

    /** Creates or upgrades the schema in one transaction; {@code user_version} records the schema version. */
    private static void migrate(Connection connection) throws SQLException {
        connection.setAutoCommit(false);
        try (Statement statement = connection.createStatement()) {
            int version;
            try (ResultSet row = statement.executeQuery("PRAGMA user_version")) {
                version = row.next() ? row.getInt(1) : 0;
            }
            if (version < 1) {
                statement.executeUpdate(
                        "CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT NOT NULL)");
            }
            // future migrations: if (version < 2) { ... }
            if (version < SCHEMA_VERSION) {
                statement.executeUpdate("PRAGMA user_version = " + SCHEMA_VERSION);
            }
            connection.commit();
        } catch (SQLException e) {
            connection.rollback();
            throw e;
        }
    }

    private static RenderSettings view(Map<String, String> values, String prefix, RenderSettings fallback) {
        try {
            TextEncoding encoding = TextEncoding.valueOf(
                    values.getOrDefault(prefix + "encoding", fallback.encoding().name()));
            return new RenderSettings(encoding.isAvailable() ? encoding : fallback.encoding(),
                    Radix.valueOf(values.getOrDefault(prefix + "radix", fallback.radix().name())),
                    values.getOrDefault(prefix + "separator", fallback.separator()),
                    integer(values.get(prefix + "bytesPerLine"), fallback.bytesPerLine()));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    private static void putView(Map<String, String> values, String prefix, RenderSettings view) {
        values.put(prefix + "encoding", view.encoding().name());
        values.put(prefix + "radix", view.radix().name());
        values.put(prefix + "separator", view.separator());
        values.put(prefix + "bytesPerLine", Integer.toString(view.bytesPerLine()));
    }

    private static boolean bool(String value, boolean fallback) {
        return value == null ? fallback : Boolean.parseBoolean(value);
    }

    private static int integer(String value, int fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
