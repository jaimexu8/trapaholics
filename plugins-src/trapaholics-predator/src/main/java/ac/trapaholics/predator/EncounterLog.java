package ac.trapaholics.predator;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

final class EncounterLog implements AutoCloseable {
    private static final String COLUMNS = "player_uuid, player_name, trigger, phase, started_at, ended_at, "
            + "world, x, y, z, distance, outcome, noticed, dread_before, dread_after";
    private static final String LAST_REPORT = "last_report_at";

    private final Connection connection;

    private EncounterLog(Connection connection) {
        this.connection = connection;
    }

    static EncounterLog open(Path file) throws SQLException {
        Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
        try (Statement statement = connection.createStatement()) {
            statement.execute("PRAGMA journal_mode=WAL");
            statement.execute("PRAGMA busy_timeout=5000");
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS encounters (
                        id INTEGER PRIMARY KEY,
                        player_uuid TEXT NOT NULL,
                        player_name TEXT NOT NULL,
                        trigger TEXT NOT NULL,
                        phase TEXT NOT NULL,
                        started_at INTEGER NOT NULL,
                        ended_at INTEGER NOT NULL,
                        world TEXT NOT NULL,
                        x REAL NOT NULL,
                        y REAL NOT NULL,
                        z REAL NOT NULL,
                        distance REAL NOT NULL,
                        outcome TEXT NOT NULL,
                        noticed INTEGER NOT NULL,
                        dread_before INTEGER NOT NULL,
                        dread_after INTEGER NOT NULL
                    )""");
            statement.execute("CREATE INDEX IF NOT EXISTS encounters_by_player ON encounters (player_name COLLATE NOCASE, started_at)");
            statement.execute("CREATE INDEX IF NOT EXISTS encounters_by_end ON encounters (ended_at)");
            statement.execute("CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT NOT NULL)");
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
        return new EncounterLog(connection);
    }

    void insert(EncounterRecord r) throws SQLException {
        try (PreparedStatement s = connection.prepareStatement(
                "INSERT INTO encounters (" + COLUMNS + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")) {
            s.setString(1, r.playerId().toString());
            s.setString(2, r.playerName());
            s.setString(3, r.trigger().id());
            s.setString(4, r.phase().id());
            s.setLong(5, r.startedAt().toEpochMilli());
            s.setLong(6, r.endedAt().toEpochMilli());
            s.setString(7, r.world());
            s.setDouble(8, r.x());
            s.setDouble(9, r.y());
            s.setDouble(10, r.z());
            s.setDouble(11, r.distance());
            s.setString(12, r.outcome().name().toLowerCase(Locale.ROOT));
            s.setInt(13, r.noticed() ? 1 : 0);
            s.setInt(14, r.dreadBefore());
            s.setInt(15, r.dreadAfter());
            s.executeUpdate();
        }
    }

    List<EncounterRecord> recent(String playerName, int limit) throws SQLException {
        try (PreparedStatement s = connection.prepareStatement("SELECT " + COLUMNS
                + " FROM encounters WHERE player_name = ? COLLATE NOCASE ORDER BY started_at DESC, id DESC LIMIT ?")) {
            s.setString(1, playerName);
            s.setInt(2, limit);
            return read(s);
        }
    }

    List<EncounterRecord> endedBetween(Instant after, Instant upTo) throws SQLException {
        try (PreparedStatement s = connection.prepareStatement("SELECT " + COLUMNS
                + " FROM encounters WHERE ended_at > ? AND ended_at <= ? ORDER BY ended_at, id")) {
            s.setLong(1, after.toEpochMilli());
            s.setLong(2, upTo.toEpochMilli());
            return read(s);
        }
    }

    Optional<Instant> lastReport() throws SQLException {
        try (PreparedStatement s = connection.prepareStatement("SELECT value FROM meta WHERE key = ?")) {
            s.setString(1, LAST_REPORT);
            try (ResultSet rs = s.executeQuery()) {
                return rs.next() ? Optional.of(Instant.ofEpochMilli(Long.parseLong(rs.getString(1)))) : Optional.empty();
            }
        }
    }

    void setLastReport(Instant at) throws SQLException {
        try (PreparedStatement s = connection.prepareStatement(
                "INSERT INTO meta (key, value) VALUES (?, ?) ON CONFLICT (key) DO UPDATE SET value = excluded.value")) {
            s.setString(1, LAST_REPORT);
            s.setString(2, Long.toString(at.toEpochMilli()));
            s.executeUpdate();
        }
    }

    @Override
    public void close() throws SQLException {
        connection.close();
    }

    private static List<EncounterRecord> read(PreparedStatement statement) throws SQLException {
        List<EncounterRecord> records = new ArrayList<>();
        try (ResultSet rs = statement.executeQuery()) {
            while (rs.next()) {
                records.add(new EncounterRecord(
                        UUID.fromString(rs.getString("player_uuid")),
                        rs.getString("player_name"),
                        Trigger.valueOf(rs.getString("trigger").toUpperCase(Locale.ROOT)),
                        Phase.parse(rs.getString("phase")).orElseThrow(),
                        Instant.ofEpochMilli(rs.getLong("started_at")),
                        Instant.ofEpochMilli(rs.getLong("ended_at")),
                        rs.getString("world"),
                        rs.getDouble("x"),
                        rs.getDouble("y"),
                        rs.getDouble("z"),
                        rs.getDouble("distance"),
                        Outcome.valueOf(rs.getString("outcome").toUpperCase(Locale.ROOT)),
                        rs.getInt("noticed") != 0,
                        rs.getInt("dread_before"),
                        rs.getInt("dread_after")));
            }
        }
        return records;
    }
}
