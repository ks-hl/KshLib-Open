package dev.kshl.kshlib.sql;

import dev.kshl.kshlib.collection.BiDiCacheString;
import dev.kshl.kshlib.collection.TreeSetString;
import dev.kshl.kshlib.exceptions.BusyException;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.Collections;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;


public class SQLUsernameManager extends AbstractDAO<ConnectionManager> {

    private final String table;
    private final BiDiCacheString<Integer> cache = new BiDiCacheString<>(Duration.ofHours(1));

    private static final class OrderedIds {
        static final int COUNTER_FACTOR = 100_000;
        private long lastTime;
        private int counter;

        synchronized long next() {
            long now = System.currentTimeMillis();
            if (now > lastTime) {
                lastTime = now;
                counter = 0;
            } else if (counter + 1 < COUNTER_FACTOR) {
                counter++;
            } else {
                lastTime++;
                counter = 0;
            }
            return lastTime * COUNTER_FACTOR + counter;
        }
    }

    private final OrderedIds orderedIds = new OrderedIds();
    private final TreeSetString recentUsernames = new TreeSetString.CaseInsensitive();
    private boolean recentUsernamesInitialized;

    public SQLUsernameManager(String table) {
        ConnectionManager.validateTableName(table);

        this.table = ConnectionManager.validateTableName(table);
    }

    public void init(Connection connection) throws SQLException {
        init(connection, true);
    }

    void init(Connection connection, boolean index) throws SQLException {
        getSQL().executeTransaction(connection, () -> {
            boolean tableAlreadyExists = getSQL().tableExists(connection, table);
            boolean needsMigration = tableAlreadyExists && !getSQL().uniqueConstraintExists(connection, table, "uid", "username");
            if (needsMigration) {
                getSQL().execute(connection, "DROP TABLE IF EXISTS " + table + "_temp");
                getSQL().execute(connection, "ALTER TABLE " + table + " RENAME TO " + table + "_temp");
            }

            if (tableAlreadyExists) {
                getSQL().execute(connection, "UPDATE " + table + " SET time=time*? WHERE time<176179285000000", OrderedIds.COUNTER_FACTOR);
            }

            getSQL().execute(connection, String.format("""
                    CREATE TABLE IF NOT EXISTS %s (
                        time BIGINT,
                        uid INTEGER,
                        username VARCHAR(255)%s,
                        UNIQUE(uid,username)
                    )""", table, getSQL().isMySQL() ? " COLLATE utf8mb4_general_ci" : "")); // utf8mb4_general_ci gives case-insensitive indexing to MySQL

            if (needsMigration) {
                getSQL().execute(connection, getSQL().getInsertOrIgnore() + " INTO " + table + " SELECT * FROM " + table + "_temp ORDER BY TIME DESC");
                getSQL().execute(connection, "DROP TABLE IF EXISTS " + table + "_temp");
            }

            if (getSQL().isMySQL()) {
                getSQL().execute(connection, "DROP INDEX IF EXISTS idx_time ON " + table);
            } else {
                getSQL().execute(connection, "DROP INDEX IF EXISTS idx_time");
            }
            if (index) {
                getSQL().execute(connection, String.format("CREATE INDEX IF NOT EXISTS idx_%s_time ON %s (time)", table, table));
                getSQL().execute(connection, String.format("CREATE INDEX IF NOT EXISTS idx_%s_uid_time ON %s (uid, time DESC)", table, table));

                // Case-insensitive username index
                if (getSQL().isMySQL()) {
                    getSQL().execute(connection, String.format("CREATE INDEX IF NOT EXISTS idx_%s_username_time ON %s (username, time DESC)", table, table));
                } else {
                    getSQL().execute(connection, String.format("CREATE INDEX IF NOT EXISTS idx_%s_username_time ON %s (username COLLATE NOCASE, time DESC)", table, table)); // Case-insensitive indexing
                }
            }
        });
    }

    public void updateUsername(int uid, String username) throws SQLException, BusyException {
        checkInitialized();
        getSQL().accept(connection -> updateUsername(connection, uid, username)).executeQuery(3000L);
    }

    public void updateUsername(Connection connection, int uid, String username) throws SQLException {
        checkInitialized();
        Objects.requireNonNull(username, "Username must not be null");
        if (uid <= 0) throw new IllegalArgumentException("UID must be > 0");

        String stored = getUsername(connection, uid).orElse(null);
        long now = orderedIds.next();
        if (getSQL().isMySQL()) {
            getSQL().execute(connection, String.format("""
                    INSERT INTO %s (time, uid, username)
                    VALUES (?, ?, ?)
                    ON DUPLICATE KEY UPDATE time = VALUES(time)
                    """, table), now, uid, username);
        } else {
            getSQL().execute(connection, String.format("""
                    INSERT INTO %s (time, uid, username)
                    VALUES (?, ?, ?)
                    ON CONFLICT(uid, username) DO UPDATE SET time = excluded.time
                    """, table), now, uid, username);
        }

        if (stored != null && !stored.equals(username)) {
            recentUsernames.remove(stored);
        }
        cache(uid, username);
    }

    void cache(Integer uid, String username) {
        cache.put(uid, username);
        if (username == null) return;
        synchronized (recentUsernames) {
            recentUsernames.add(username);
        }
    }

    public Optional<String> getUsername(int uid) throws SQLException, BusyException {
        checkInitialized();
        return getSQL().apply(connection -> getUsername(connection, uid)).executeQuery(3000L);
    }

    public Optional<String> getUsername(Connection connection, int uid) throws SQLException {
        checkInitialized();
        if (uid <= 0) return Optional.empty();

        String cached = cache.get(uid);
        if (cached != null) return Optional.of(cached);

        Optional<String> username = getSQL().query(connection, "SELECT username FROM " + table + " WHERE uid=? ORDER BY time DESC LIMIT 1", rs -> {
            if (!rs.next()) return Optional.empty();
            return Optional.ofNullable(rs.getString(1));
        }, uid);

        cache(uid, username.orElse(null));
        return username;
    }

    /**
     * Populates a TreeSet with recent usernames so it may be queried for command prefix uses
     *
     * @param limit The limit to retrieve from the database. It can grow larger than this as new usernames are added during runtime. 5,000 is a good starting point, this will use around 450KB of memory, so it's not insignificant.
     */
    public void populateRecentUsernames(Connection connection, int limit) throws SQLException {
        checkInitialized();
        synchronized (recentUsernames) {
            if (recentUsernamesInitialized) {
                throw new IllegalStateException("recentUsernames already initialized");
            }
            getSQL().query(connection, String.format("""
                    SELECT t.username
                    FROM %s AS t
                    JOIN (
                        SELECT uid, MAX(time) AS max_time
                        FROM %s
                        GROUP BY uid
                    ) m
                        ON m.uid = t.uid AND m.max_time = t.time
                    ORDER BY t.time DESC
                    LIMIT ?;
                    """, table, table), rs -> {
                while (rs.next()) {
                    String name = rs.getString(1);
                    if (name == null) continue;
                    recentUsernames.add(name);
                }
            }, limit);
            recentUsernamesInitialized = true;
        }
    }

    public Set<String> getRecentUsernamesStartingWith(String prefix) {
        checkInitialized();
        synchronized (recentUsernames) {
            if (!recentUsernamesInitialized) {
                throw new IllegalStateException("recentUsernames not initialized. Call populateRecentUsernames first.");
            }
            return Collections.unmodifiableSet(recentUsernames.getSubList(prefix));
        }
    }

    public int getRecentUsernamesSize() {
        checkInitialized();
        synchronized (recentUsernames) {
            if (!recentUsernamesInitialized) {
                throw new IllegalStateException("recentUsernames not initialized. Call populateRecentUsernames first.");
            }
            return recentUsernames.size();
        }
    }

    public Optional<Integer> getUID(String username) throws SQLException, BusyException {
        checkInitialized();
        return getUIDAndUsername(username).map(IDValue::id);
    }

    public Optional<IDValue<String>> getUIDAndUsername(String username) throws SQLException, BusyException {
        checkInitialized();
        if (username == null) return Optional.empty();

        var cached = cache.getBothFromValue(username);
        if (cached.isPresent()) {
            return cached.map(p -> new IDValue<>(p.getKey(), p.getValue()));
        }

        Optional<IDValue<String>> uidName = getSQL().query(String.format("""
                SELECT u.uid, u.username
                FROM %1$s u
                WHERE u.uid = (
                    SELECT uid FROM %1$s
                    WHERE username = ? %2$s
                    ORDER BY time DESC LIMIT 1
                )
                ORDER BY u.time DESC
                LIMIT 1
                """, table, getSQL().isMySQL() ? "" : "COLLATE NOCASE"), rs -> {
            if (!rs.next()) return Optional.empty();
            return Optional.of(new IDValue<>(rs.getInt(1), rs.getString(2)));
        }, 3000L, username);

        cache(uidName.map(IDValue::id).orElse(null), uidName.map(IDValue::value).orElse(username));

        if (uidName.filter(p -> p.value() != null).isEmpty()) return Optional.empty();
        return uidName;
    }
}
