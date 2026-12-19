package dev.kshl.kshlib.sql;

import dev.kshl.kshlib.exceptions.BusyException;
import dev.kshl.kshlib.function.ConnectionConsumer;
import dev.kshl.kshlib.function.ConnectionFunction;
import dev.kshl.kshlib.function.ConnectionResultSetConsumer;
import dev.kshl.kshlib.function.ConnectionResultSetFunction;
import dev.kshl.kshlib.function.ResultSetConsumer;
import dev.kshl.kshlib.function.ResultSetFunction;
import dev.kshl.kshlib.function.ThrowingFunction;
import dev.kshl.kshlib.function.ThrowingRunnable;
import dev.kshl.kshlib.function.ThrowingSupplier;
import io.github.classgraph.ClassGraph;
import io.github.classgraph.ClassInfo;
import io.github.classgraph.ClassInfoList;
import io.github.classgraph.ScanResult;
import lombok.AccessLevel;
import lombok.Getter;

import javax.annotation.CheckReturnValue;
import javax.annotation.Nullable;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.SQLSyntaxErrorException;
import java.sql.Savepoint;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public abstract class ConnectionManager implements Closeable, AutoCloseable {
    @Getter(AccessLevel.PACKAGE)
    private final ConnectionPool connectionPool;
    @Getter
    private boolean closed;
    @Getter
    private boolean ready;
    private boolean shuttingDown;
    private final CompletableFuture<Void> readyCompletable = new CompletableFuture<>();

    public ConnectionManager(File sqliteFile) throws IOException, SQLException, ClassNotFoundException {
        this(sqliteFile, null, null, null, null, 0);
    }

    public ConnectionManager(String uri, String database, String user, String password, int poolSize) throws IOException, SQLException, ClassNotFoundException {
        this(null, uri, database, user, password, poolSize);
    }

    public ConnectionManager(@Nullable File sqliteFile, @Nullable String hostAndPort, @Nullable String database, @Nullable String user, @Nullable String password, int poolSize) throws ClassNotFoundException, SQLException, IOException {
        if (sqliteFile != null) {
            this.connectionPool = new ConnectionPoolSQLite(sqliteFile);
        } else if (hostAndPort != null) {
            this.connectionPool = new ConnectionPoolHikari(hostAndPort, database, user, password, poolSize);
        } else {
            throw new NullPointerException("sqliteFile or hostAndPort must be not null");
        }
    }

    ConnectionManager(ConnectionPool connectionPool) {
        this.connectionPool = connectionPool;
    }

    @SuppressWarnings("unused")
    @Nullable
    public static String sanitize(@Nullable String str) {
        if (str == null) return null;
        return str.replaceAll("[^\\u0020-\\u007F]", "¿");
    }

    public boolean isConstraintViolation(Exception e) {
        if (!(e instanceof SQLException sqlException)) return false;

        for (SQLException cur = sqlException; cur != null; cur = cur.getNextException()) {
            String state = cur.getSQLState();
            if (state != null && state.startsWith("23")) return true;
        }

        final int code = sqlException.getErrorCode();
        if (isMySQL()) {
            return switch (code) {
                case 1062, // duplicate key
                     1022, // duplicate key (ALTER TABLE, etc.)
                     1451, // cannot delete/update parent row: FK constraint
                     1452, // cannot add/update child row: FK constraint
                     3819 // CHECK constraint failed
                        -> true;
                default -> false;
            };
        } else {
            return switch (code) {
                case 19, // SQLITE_CONSTRAINT (generic)
                     1555, // SQLITE_CONSTRAINT_PRIMARYKEY
                     2067, // SQLITE_CONSTRAINT_UNIQUE
                     275, // SQLITE_CONSTRAINT_CHECK
                     787, // SQLITE_CONSTRAINT_FOREIGNKEY
                     1299 // SQLITE_CONSTRAINT_NOTNULL
                        -> true;
                default -> false;
            };
        }
    }

    public final void init() throws SQLException {
        init(getClass().getPackageName());
    }

    public final void init(@Nullable String daoPackageRoot) throws SQLException {
        if (ready) throw new IllegalStateException("Already initialized");
        if (daoPackageRoot != null && !daoPackageRoot.isBlank()) {
            loadDAOs(daoPackageRoot);
        }
        try {
            connectionPool.consume(connection -> {
                executeTransaction(connection, () -> {
                    init(connection);
                    for (AbstractDAO<?> dao : daoMap.values()) {
                        dao.init(connection);
                        dao.setInitialized();
                    }
                    for (AbstractDAO<?> dao : daoFieldList) {
                        dao.init(connection);
                        dao.setInitialized();
                    }
                });
            }, 1000000L);
        } catch (BusyException ignored) {
            // impossible (ready not marked true until after this)
        } catch (Throwable e) {
            warning("An error occurred during initialization " + e.getClass() + ": " + e.getMessage() + ", rolling back any changes");
            if (e instanceof RuntimeException e1) throw e1;
            if (e instanceof SQLException e1) throw e1;
            throw new RuntimeException(e);
        }
        ready = true;
        readyCompletable.complete(null);
        postInit();
        for (AbstractDAO<?> dao : daoMap.values()) {
            dao.postInit();
        }
    }

    @SuppressWarnings("unused")
    public String autoincrement() {
        return isMySQL() ? "AUTO_INCREMENT" : "AUTOINCREMENT";
    }

    @SuppressWarnings("unused")
    public String indexedBy(String index) {
        return String.format(isMySQL() ? "USE INDEX (%s)" : "INDEXED BY %s", index);
    }

    protected abstract void init(Connection connection) throws SQLException;

    protected void postInit() throws SQLException {
    }

    @Override
    public void close() {
        if (closed) return;

        for (AbstractDAO<?> dao : daoMap.values()) {
            dao.close();
        }
        for (AbstractDAO<?> dao : daoFieldList) {
            dao.close();
        }

        closed = true;
        connectionPool.close();
    }

    /**
     * @see PreparedStatement#executeUpdate()
     */
    @SuppressWarnings("unused")
    public final int executeReturnRows(String stmt, long wait, Object... args) throws SQLException, BusyException {
        return execute(stmt).args(args).executeReturnRows(wait);
    }

    /**
     * @see PreparedStatement#executeUpdate()
     */
    public final int executeReturnRows(Connection connection, String stmt, Object... args) throws SQLException {
        return execute(stmt).args(args).executeReturnRows(connection);
    }

    /**
     * @see PreparedStatement#executeUpdate()
     */
    public final int executeReturnGenerated(String stmt, long wait, Object... args) throws SQLException, BusyException {
        return execute(stmt).args(args).executeReturnGenerated(wait);
    }

    /**
     * @see PreparedStatement#executeUpdate()
     */
    public final int executeReturnGenerated(Connection connection, String stmt, Object... args) throws SQLException {
        return execute(stmt).args(args).executeReturnGenerated(connection);
    }

    @SuppressWarnings("unused")
    public final ResultMap executeReturnMap(String stmt, long wait, Object... args) throws SQLException, BusyException {
        return applyResultSet(stmt, rs -> new ResultMap(this, rs)).args(args).executeQuery(wait);
    }

    //
    //   EXECUTE
    //

    /**
     * Same as {@link ConnectionManager#execute(ConnectionFunction, long)} with no return
     */
    public final void execute(ConnectionConsumer task, long wait) throws SQLException, BusyException {
        accept(task).executeQuery(wait);
    }

    /**
     * Executes a given task under a write-lock, providing the writeable Connection, then returns a value
     *
     * @param task The task to be executed under the write-lock
     * @param wait How long to wait for a lock
     * @return The value returned by the task
     * @throws BusyException If the wait time is exceeded
     * @throws SQLException  For SQLException thrown by the task
     */
    public final <T> T execute(ConnectionFunction<T> task, long wait) throws SQLException, BusyException {
        return execute(task, wait, false);
    }

    final <T> T execute(ConnectionFunction<T> task, long wait, boolean readOnly) throws SQLException, BusyException {
        if (closed) throw new IllegalStateException("closed");
        if (!ready) throw new IllegalStateException("Not yet initialized");
        checkAsync_();
        try {
            return connectionPool.executeWithException(task::apply, wait, readOnly);
        } catch (SQLException | BusyException | RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }


    /**
     * Same as {@link ConnectionManager#execute(ConnectionFunction, long)} with no return
     */
    public final void executeTransaction(ConnectionConsumer task, long wait) throws SQLException, BusyException {
        executeTransaction(connection -> {
            task.accept(connection);
            return null;
        }, wait);
    }

    /**
     * Executes a given task under a write-lock, providing the writeable Connection, then returns a value, all within a transaction. If a SQLException is thrown by the function, the transaction will be rolled back, otherwise it will be committed.
     *
     * @param task The task to be executed under the write-lock
     * @param wait How long to wait for a lock
     * @return The value returned by the task
     * @throws BusyException If the wait time is exceeded
     * @throws SQLException  For SQLException thrown by the task
     */
    public final <T> T executeTransaction(ConnectionFunction<T> task, long wait) throws SQLException, BusyException {
        return execute((ConnectionFunction<T>) connection -> executeTransaction(connection, () -> task.apply(connection)), wait);
    }

    /**
     * Same as {@link ConnectionManager#execute(ConnectionFunction, long)} with no return
     */
    public final void executeTransaction(Connection connection, ThrowingRunnable<SQLException> task) throws SQLException {
        executeTransaction(connection, () -> {
            task.run();
            return null;
        });
    }

    /**
     * Executes a given task under a write-lock, providing the writeable Connection, then returns a value, all within a transaction. If a SQLException is thrown by the function, the transaction will be rolled back, otherwise it will be committed.
     *
     * @param connection The connection to use
     * @param task       The task to be executed under the write-lock
     * @return The value returned by the task
     * @throws SQLException For SQLException thrown by the task
     */
    public <T> T executeTransaction(Connection connection, ThrowingSupplier<T, SQLException> task) throws SQLException {
        final boolean originalAutoCommit = connection.getAutoCommit();
        Savepoint sp = null;
        boolean beganTransaction = false;
        Throwable throwable = null;

        try {
            if (originalAutoCommit) {
                connection.setAutoCommit(false);
                beganTransaction = true;
            } else {
                // We're already inside a larger transaction: use a savepoint for isolation.
                sp = connection.setSavepoint();
            }

            T result = task.get();

            // Commit only if we began the transaction here, otherwise just release the savepoint.
            if (beganTransaction) {
                connection.commit();
            } else if (sp != null) {
                try {
                    connection.releaseSavepoint(sp);
                } catch (SQLSyntaxErrorException e) {
                    if (!e.getMessage().contains("SAVEPOINT " + sp.getSavepointName() + " does not exist")) throw e;
                }
            }

            return result;

        } catch (SQLException | RuntimeException e) {
            throwable = e;
            safeRollback(connection, beganTransaction, sp, e);
            throw e;
        } catch (Throwable e) {
            throwable = e;
            safeRollback(connection, beganTransaction, sp, e);
            if (e instanceof Error error) throw error;
            throw new RuntimeException(e);
        } finally {
            if (beganTransaction) {
                try {
                    connection.setAutoCommit(true);
                } catch (SQLException e) {
                    if (throwable != null) {
                        throwable.addSuppressed(e);
                    } else {
                        throw e;
                    }
                }
            }
        }
    }

    private void safeRollback(Connection connection, boolean beganTransaction, Savepoint sp, Throwable cause) throws SQLException {
        try {
            if (beganTransaction) {
                connection.rollback();
            } else if (sp != null) {
                connection.rollback(sp);
            }
        } catch (SQLException e) {
            cause.addSuppressed(e);
        }
    }

    public final void execute(String stmt, long wait, Object... args) throws SQLException, BusyException {
        execute(stmt).args(args).executeQuery(wait);
    }


    public final void execute(Connection connection, String stmt, Object... args) throws SQLException {
        execute(stmt).args(args).executeQuery(connection);
    }

    public <T> void executeBatch(String statement, Collection<T> collection, ThrowingFunction<T, List<?>, SQLException> valueFunction, long wait) throws SQLException, BusyException {
        execute((ConnectionConsumer) connection -> executeBatch(connection, statement, collection, valueFunction), wait);
    }

    public <T> void executeBatch(Connection connection, String statement, Collection<T> collection, ThrowingFunction<T, List<?>, SQLException> valueFunction) throws SQLException {
        executeTransaction(connection, () -> {
            try (PreparedStatement ps = connection.prepareStatement(statement)) {
                boolean any = false;
                for (T element : collection) {
                    List<?> values = valueFunction.apply(element);
                    if (values == null || values.isEmpty()) continue;
                    any = true;
                    for (int i = 0; i < values.size(); i++) {
                        Object value = values.get(i);
                        prepare(ps, i + 1, value);
                    }
                    ps.addBatch();
                }
                if (any) ps.executeBatch();
            }
        });
    }

    //
    // QUERY
    //

    @SuppressWarnings({"unused", "UnusedReturnValue"})
    public <T> T query(String statement, ResultSetFunction<T> resultSetFunction, long wait, Object... args) throws SQLException, BusyException {
        return applyResultSet(statement, resultSetFunction).args(args).executeQuery(wait);
    }


    @SuppressWarnings("unused")
    public <T> void query(String statement, ResultSetConsumer resultSetConsumer, long wait, Object... args) throws SQLException, BusyException {
        acceptResultSet(statement, resultSetConsumer).args(args).executeQuery(wait);
    }


    @SuppressWarnings({"unused", "UnusedReturnValue"})
    public final <T> T query(Connection connection, String statement, ResultSetFunction<T> resultSetFunction, Object... args) throws SQLException {
        return applyResultSet(statement, resultSetFunction).args(args).executeQuery(connection);
    }


    @SuppressWarnings({"unused", "UnusedReturnValue"})
    public final void query(Connection connection, String statement, ResultSetConsumer resultSetConsumer, Object... args) throws SQLException {
        acceptResultSet(statement, resultSetConsumer).args(args).executeQuery(connection);
    }

    /**
     * A helper method of {@link this#query(String, ResultSetConsumer, long, Object...)}
     * which retrieves all elements from the ResultSet and maps them to a Stream of {@link T}
     * as specified by the resultSetFunction
     *
     * @param statement         The SQL statement
     * @param resultSetFunction The function to convert the ResultSet to ONE instance of {@link T}
     * @param wait              How long to wait
     * @param args              SQL parameters
     * @param <T>               The type of object
     */
    public final <T> Stream<T> queryAll(String statement, ResultSetFunction<T> resultSetFunction, long wait, Object... args) throws SQLException, BusyException {
        return execute(connection -> {
            return queryAll(connection, statement, resultSetFunction, args);
        }, wait);
    }

    public final <T> Stream<T> queryAll(Connection connection, String statement, ResultSetFunction<T> resultSetFunction, Object... args) throws SQLException {
        Stream.Builder<T> stream = Stream.builder();
        query(connection, statement, rs -> {
            while (rs.next()) {
                stream.add(resultSetFunction.apply(rs));
            }
        }, args);
        return stream.build();
    }

    @SuppressWarnings("unused")
    public final byte[] getBlob(ResultSet rs, String key) throws SQLException {
        if (isMySQL()) {
            try (InputStream in = rs.getBlob(key).getBinaryStream()) {
                return in.readAllBytes();
            } catch (IOException e) {
                throw new IllegalArgumentException(e.getMessage());
            }
        } else {
            return rs.getBytes(key);
        }
    }

    public final byte[] getBlob(ResultSet rs, int index) throws SQLException {
        if (isMySQL()) {
            try (InputStream in = rs.getBlob(index).getBinaryStream()) {
                return in.readAllBytes();
            } catch (IOException e) {
                throw new IllegalArgumentException(e.getMessage());
            }
        } else {
            return rs.getBytes(index);
        }
    }

    @SuppressWarnings("unused")
    public final String concat(String... strings) {
        if (strings == null || strings.length < 2) {
            throw new IllegalArgumentException("Must provide 2 or more strings to concatenate");
        }
        if (isMySQL()) {
            return "CONCAT(" + String.join(",", strings) + ")";
        } else {
            return "(" + String.join("||", strings) + ")";
        }
    }

    @SuppressWarnings("unused")
    public final int count(Connection connection, String table) throws SQLException {
        String stmtStr = getCountStmt() + table;
        debugSQLStatement(stmtStr, table);
        return query(connection, stmtStr, rs -> {
            if (rs.next()) return rs.getInt(1);
            return -1;
        });
    }

    @SuppressWarnings("unused")
    public final int count(String table, long wait) throws SQLException, BusyException {
        return execute((ConnectionFunction<Integer>) connection -> count(connection, table), wait);
    }

    public long hash(String table, String orderByColumn, Predicate<String> doIncludeColumn) throws SQLException, BusyException {
        return query("SELECT * FROM " + table + " ORDER BY " + orderByColumn, rs -> {
            List<String> columns = new ArrayList<>();
            for (int i = 0; i < rs.getMetaData().getColumnCount(); i++) {
                String columnName = rs.getMetaData().getColumnName(i + 1);
                if (!doIncludeColumn.test(columnName)) continue;
                columns.add(columnName);
            }
            columns.sort(String::compareTo);
            long hash = 0;
            for (String column : columns) hash = hash * 31 + column.hashCode();

            while (rs.next()) {
                for (String column : columns) {
                    hash *= 31;
                    hash += Objects.hash(rs.getObject(column));
                }
            }
            return hash;
        }, 10000L);
    }

    public List<Map.Entry<String, AtomicLong>> hashEachColumn(String table, String orderByColumn) throws SQLException, BusyException {
        return query("SELECT * FROM " + table + " ORDER BY " + orderByColumn, rs -> {
            List<String> columns = new ArrayList<>();
            for (int i = 0; i < rs.getMetaData().getColumnCount(); i++) {
                columns.add(rs.getMetaData().getColumnName(i + 1));
            }
            columns.sort(String::compareTo);
            Map<String, AtomicLong> hash = new HashMap<>();
            while (rs.next()) {
                for (String column : columns) {
                    AtomicLong columnHash = hash.computeIfAbsent(column, c -> new AtomicLong());
                    Object value = rs.getObject(column);
                    columnHash.getAndUpdate(l -> l * 31 + Objects.hash(value));
                }
            }
            var out = new ArrayList<>(hash.entrySet());
            out.sort(Map.Entry.comparingByKey());
            return out;
        }, 10000L);
    }

    public List<String> listTables() throws SQLException, BusyException {
        return apply(this::listTables).executeQuery(3000);
    }

    public List<String> listTables(Connection connection) throws SQLException {
        String statement;
        if (isMySQL()) statement = "SHOW TABLES";
        else statement = "SELECT name FROM sqlite_master WHERE type ='table' AND name NOT LIKE 'sqlite_%'";

        return query(connection, statement, rs -> {
            List<String> out = new ArrayList<>();
            while (rs.next()) {
                out.add(rs.getString(1));
            }
            out.sort(String::compareTo);
            return out;
        });
    }

    public final String getCountStmt() {
        if (isMySQL()) {
            return "SELECT COUNT(*) FROM ";
        } else {
            return "SELECT COUNT(1) FROM ";
        }
    }

    public final String getDropIndexStatement(String index, String table, boolean ifExists) {
        String base = "DROP INDEX " + (ifExists ? "IF EXISTS " : "") + index;
        if (isMySQL()) {
            return base + " ON " + table;
        } else {
            return base;
        }
    }

    /**
     * @return "INSERT OR IGNORE" or "INSERT IGNORE" for SQLite or MySQL respectively
     */
    public final String getInsertOrIgnore() {
        return "INSERT " + (isMySQL() ? "" : "OR ") + "IGNORE";
    }

    /**
     * Builds the dialect-specific upsert clause to append to an INSERT ... VALUES statement.
     * <p>
     * On MySQL/MariaDB this returns {@code ON DUPLICATE KEY UPDATE col = VALUES(col), ...}; on SQLite it returns
     * {@code ON CONFLICT(key, ...) DO UPDATE SET col = excluded.col, ...}. For key columns [a, b] and update columns
     * v, w the results are {@code ON DUPLICATE KEY UPDATE v = VALUES(v), w = VALUES(w)} (MySQL) and
     * {@code ON CONFLICT(a, b) DO UPDATE SET v = excluded.v, w = excluded.w} (SQLite). The returned string has no
     * leading or trailing space.
     * <p>
     * Usage:
     * <pre>{@code
     * sql.execute("INSERT INTO " + table + " (uid, setting, value) VALUES (?,?,?) "
     *         + sql.onConflictUpdate(List.of("uid", "setting"), "value"), 3000L, uid, setting, value);
     * }</pre>
     * <p>
     * Each update column is set to the value the INSERT tried to write.
     * <p>
     * The key columns are the SQLite conflict target and are ignored on MySQL, which updates the row on a collision
     * with any unique key or the primary key. The two engines therefore behave the same only when the key columns
     * are the table's only unique constraint: with another unique key, SQLite throws a constraint error for a
     * collision on it while MySQL updates the row.
     * <p>
     * MySQL's {@code VALUES(col)} is deprecated since MySQL 8.0.20 but not removed; it is used because MariaDB does
     * not support the row-alias replacement.
     * <p>
     * The affected-row count differs between engines (MySQL: 1 for an insert, 2 for an update, 0 when nothing
     * changed; SQLite: 1), so callers must not branch on it.
     * <p>
     * The clause is meant for INSERT ... VALUES. With INSERT ... SELECT, SQLite needs a WHERE clause (for example
     * {@code WHERE true}) before it to parse.
     *
     * @param keyColumns    the unique key columns, used as the SQLite conflict target (ignored on MySQL)
     * @param updateColumns the columns to overwrite with the inserted values when the row already exists
     * @return the ON DUPLICATE KEY UPDATE (MySQL) or ON CONFLICT ... DO UPDATE SET (SQLite) clause
     * @throws IllegalArgumentException if keyColumns is empty, updateColumns is empty, or a column name is invalid
     */
    public final String onConflictUpdate(Collection<String> keyColumns, String... updateColumns) {
        if (keyColumns == null || keyColumns.isEmpty()) {
            throw new IllegalArgumentException("onConflictUpdate needs at least one key column (SQLite requires a conflict target)");
        }
        if (updateColumns == null || updateColumns.length == 0) {
            throw new IllegalArgumentException("onConflictUpdate needs at least one update column; use getInsertOrIgnore() to skip conflicting rows instead");
        }
        for (String keyColumn : keyColumns) {
            validateColumnName(keyColumn);
        }
        for (String updateColumn : updateColumns) {
            validateColumnName(updateColumn);
        }
        if (isMySQL()) {
            return "ON DUPLICATE KEY UPDATE " + Arrays.stream(updateColumns).map(col -> col + " = VALUES(" + col + ")").collect(Collectors.joining(", "));
        }
        return "ON CONFLICT(" + String.join(", ", keyColumns) + ") DO UPDATE SET " + Arrays.stream(updateColumns).map(col -> col + " = excluded." + col).collect(Collectors.joining(", "));
    }

    public void prepare(PreparedStatement preparedStatement, Object... args) throws SQLException {
        if (args == null) return;

        for (int i = 0; i < args.length; i++) {
            try {
                prepare(preparedStatement, i + 1, args[i]);
            } catch (SQLException e) {
                if (!e.getMessage().contains("index out of range")) throw e;
                throw new ArrayIndexOutOfBoundsException(i);
            }
        }
    }

    public void prepare(PreparedStatement preparedStatement, int index, Object o) throws SQLException {
        if (o instanceof SQLStringValue) {
            o = o.toString();
        }
        if (o == null) {
            preparedStatement.setNull(index, Types.NULL);
        } else if (o instanceof String c) {
            preparedStatement.setString(index, c);
        } else if (o instanceof Integer c) {
            preparedStatement.setInt(index, c);
        } else if (o instanceof Long c) {
            preparedStatement.setLong(index, c);
        } else if (o instanceof Short s) {
            preparedStatement.setShort(index, s);
        } else if (o instanceof Boolean c) {
            preparedStatement.setBoolean(index, c);
        } else if (o instanceof Byte b) {
            preparedStatement.setByte(index, b);
        } else if (o instanceof byte[] c) {
            preparedStatement.setBytes(index, c);
        } else if (o instanceof Double c) {
            preparedStatement.setDouble(index, c);
        } else if (o instanceof Float f) {
            preparedStatement.setFloat(index, f);
        } else {
            throw new IllegalArgumentException(o.toString());
        }
    }

    /**
     * @return Whether to generate debug statements and call {@link #debug(String)}
     */
    protected boolean isDebug() {
        return false;
    }

    /**
     * Handles debug Strings. Only called if {@link #isDebug()} returns true.
     *
     * @param line The line to print
     */
    protected void debug(String line) {
    }

    /**
     * @return If the current thread is allowed to be used for database calls
     */
    protected boolean checkAsync() {
        return true;
    }

    protected void warning(String message) {
        System.err.println("WARNING: " + message);
    }

    private void checkAsync_() throws IllegalStateException {
        if (shuttingDown) return;
        if (checkAsync()) return;
        throw new IllegalStateException("Synchronous call to database.");
    }

    protected void debugSQLStatement(String stmt, Object... args) {
        if (!isDebug()) return;
        final String originalStmt = stmt;
        if (args == null) args = new Object[0];
        try {
            for (Object arg : args) {
                stmt = stmt.replaceFirst("\\?", Objects.toString(arg).replace("\\", "\\\\"));
            }
        } catch (Exception e) {
            stmt = originalStmt + ": ";
            boolean first = true;
            StringBuilder stmtBuilder = new StringBuilder(stmt);
            for (Object o : args) {
                if (first) first = false;
                else stmtBuilder.append(", ");
                stmtBuilder.append(o);
            }
            stmt = stmtBuilder.toString();
        }
        debug(stmt);
    }

    public final boolean isMySQL() {
        return connectionPool.isMySQL();
    }

    public boolean tableExists(String table) throws SQLException, BusyException {
        return execute((ConnectionFunction<Boolean>) connection -> tableExists(connection, table), 3000L);
    }

    public boolean tableExists(Connection connection, String table) throws SQLException {
        DatabaseMetaData meta = connection.getMetaData();
        try (ResultSet rs = meta.getTables(connection.getCatalog(), null, table, new String[]{"TABLE"})) {
            return rs.next();
        }
    }

    public boolean columnExists(String table, String column) throws SQLException, BusyException {
        return execute((ConnectionFunction<Boolean>) connection -> columnExists(connection, table, column), 3000L);
    }

    public boolean columnExists(Connection connection, String table, String column) throws SQLException {
        DatabaseMetaData meta = connection.getMetaData();
        try (ResultSet rs = meta.getColumns(connection.getCatalog(), null, table, column)) {
            return rs.next();
        }
    }

    public boolean primaryKeyExists(String table) throws SQLException, BusyException {
        return execute((ConnectionFunction<Boolean>) connection -> primaryKeyExists(connection, table), 3000L);
    }

    public boolean primaryKeyExists(Connection connection, String table) throws SQLException {
        DatabaseMetaData meta = connection.getMetaData();
        try (ResultSet rs = meta.getPrimaryKeys(connection.getCatalog(), null, table)) {
            return rs.next();
        }
    }

    public boolean indexExists(String table, String index) throws SQLException, BusyException {
        return execute((ConnectionFunction<Boolean>) connection -> indexExists(connection, table, index), 3000L);
    }

    public boolean indexExists(Connection connection, String table, String index) throws SQLException {
        DatabaseMetaData meta = connection.getMetaData();
        try (ResultSet rs = meta.getIndexInfo(connection.getCatalog(), null, table, false, false)) {
            while (rs.next()) {
                String idxName = rs.getString("INDEX_NAME");
                if (idxName != null && idxName.equalsIgnoreCase(index)) {
                    return true;
                }
            }
        }
        return false;
    }

    public boolean uniqueConstraintExists(String table, String... columns) throws SQLException, BusyException {
        return execute((ConnectionFunction<Boolean>) connection -> uniqueConstraintExists(connection, table, columns), 3000L);
    }

    public boolean uniqueConstraintExists(Connection connection, String table, String... columns) throws SQLException {
        DatabaseMetaData meta = connection.getMetaData();
        Set<String> requested = Arrays.stream(columns)
                .map(String::toLowerCase)
                .collect(Collectors.toSet());

        // Map of indexName -> set of columns in that index
        Map<String, Set<String>> indexColumns = new HashMap<>();

        try (ResultSet rs = meta.getIndexInfo(connection.getCatalog(), null, table, true, false)) {
            while (rs.next()) {
                boolean nonUnique = rs.getBoolean("NON_UNIQUE"); // false means unique
                if (nonUnique) continue;

                String idxName = rs.getString("INDEX_NAME");
                String colName = rs.getString("COLUMN_NAME");

                if (idxName != null && colName != null) {
                    indexColumns.computeIfAbsent(idxName, k -> new HashSet<>())
                            .add(colName.toLowerCase());
                }
            }
        }

        // Check if any unique index fully covers all requested columns
        for (Set<String> cols : indexColumns.values()) {
            if (cols.equals(requested)) {
                return true;
            }
        }
        return false;
    }

    public boolean isWithoutRowID(String table, long waitMillis) throws SQLException, BusyException {
        if (isMySQL()) throw new IllegalStateException("'WITHOUT ROWID' does not exist on MySQL");
        return execute((ConnectionFunction<Boolean>) connection -> isWithoutRowID(connection, table), waitMillis);
    }

    public boolean isWithoutRowID(Connection connection, String table) throws SQLException {
        if (isMySQL()) throw new IllegalStateException("'WITHOUT ROWID' does not exist on MySQL");
        return query(connection, "SELECT sql FROM sqlite_master WHERE type='table' AND name=?", rs -> {
            if (!rs.next()) throw new IllegalStateException("Table '" + table + "' does not exist");
            return rs.getString(1).toUpperCase().contains("WITHOUT ROWID");
        }, table);
    }

    /**
     * Starts the build process for a statement which provides a Connection and expects and return {@param T}
     */
    @CheckReturnValue
    public <T> StatementBuilder<T> apply(ConnectionFunction<T> function) {
        return new StatementBuilder<>(this, function);
    }

    /**
     * Starts the build process for a statement which provides a Connection
     */
    @CheckReturnValue
    public StatementBuilder<Void> accept(ConnectionConsumer consumer) {
        return apply(rs -> {
            consumer.accept(rs);
            return null;
        });
    }

    /**
     * Starts the build process for a statement which provides a ResultSet after executing the provided statement string in the specified way and returns {@param T}
     */
    @CheckReturnValue
    public <T> StatementBuilder<T> applyResultSet(String statement, ResultSetFunction<T> function) {
        return new StatementBuilder<>(this, statement, function);
    }

    /**
     * Starts the build process for a statement which provides a ResultSet after executing the provided statement string in the specified way
     */
    @CheckReturnValue
    public StatementBuilder<Void> acceptResultSet(String statement, ResultSetConsumer consumer) {
        return applyResultSet(statement, rs -> {
            consumer.consume(rs);
            return null;
        });
    }

    /**
     * Starts the build process for a statement which provides a ResultSet after executing the provided statement string in the specified way and returns {@param T}
     */
    @CheckReturnValue
    public <T> StatementBuilder<T> applyResultSet(String statement, ConnectionResultSetFunction<T> function) {
        return new StatementBuilder<>(this, statement, function);
    }

    /**
     * Starts the build process for a statement which provides a ResultSet after executing the provided statement string in the specified way
     */
    @CheckReturnValue
    public StatementBuilder<Void> acceptResultSet(String statement, ConnectionResultSetConsumer consumer) {
        return applyResultSet(statement, (connection, rs) -> {
            consumer.consume(connection, rs);
            return null;
        });
    }

    /**
     * Starts the build process for a statement which simply executes a statement string
     */
    @CheckReturnValue
    public StatementBuilder<Void> execute(String statement) {
        return new StatementBuilder<>(this, statement);
    }

    @Override
    public String toString() {
        return String.format("ConnectionManager[type=%s,ready=%s,closed=%s]", isMySQL() ? "mysql" : "sqlite", isReady(), closed);
    }

    /**
     * Allows Synchronous calls to the database to allow for shutdown tasks
     */
    public void markAsShuttingDown() {
        shuttingDown = true;
    }

    /**
     * The ratio of time this pool has been actively accessing the database in the past [5 minutes], [1 minute], and [5 seconds]
     * Note: This may be >1 if there are multiple Connections
     */
    public double[] getUsageTimeRatios() {
        return connectionPool.getUsageTimeRatios();
    }

    public int getActiveConnections() {
        return connectionPool.getActiveConnections();
    }

    public int getAllEstablishedConnections() {
        return connectionPool.getAllEstablishedConnections();
    }

    void checkEnoughArguments(PreparedStatement preparedStatement, Object... args) throws SQLException {
        int parameters = -1;
        try {
            parameters = preparedStatement.getParameterMetaData().getParameterCount();
        } catch (SQLFeatureNotSupportedException ignored) {
        }
        if (args == null) args = new Object[0];
        if (parameters > args.length) {
            throw new IllegalArgumentException(String.format("Not enough arguments provided (%s) for the number of parameters (%s) in the query.", args.length, parameters));
        }
    }

    private static final String TABLE_NAME_REGEX = "[a-zA-Z0-9_]+";

    public static String validateTableName(String tableName) {
        if (!tableName.matches(TABLE_NAME_REGEX)) {
            throw new IllegalArgumentException("Invalid table name: " + tableName + ", must match " + TABLE_NAME_REGEX);
        }
        return tableName;
    }

    /**
     * Returns columnName if it matches [a-zA-Z0-9_]+, otherwise throws IllegalArgumentException.
     */
    public static String validateColumnName(String columnName) {
        if (columnName == null || !columnName.matches(TABLE_NAME_REGEX)) {
            throw new IllegalArgumentException("Invalid column name: " + columnName + ", must match " + TABLE_NAME_REGEX);
        }
        return columnName;
    }

    public final CompletionStage<Void> whenInitialized() {
        return readyCompletable.minimalCompletionStage();
    }

    private final Map<Class<?>, AbstractDAO> daoMap = new HashMap<>();
    private final List<AbstractDAO> daoFieldList = new ArrayList<>();

    public <T extends AbstractDAO> T getDAO(Class<T> daoClass) {
        //noinspection unchecked
        return (T) daoMap.get(daoClass);
    }

    public void loadDAOs(String daoPackageRoot) {
        try (ScanResult scanResult = new ClassGraph()
                .acceptPackages(daoPackageRoot)
                .enableAnnotationInfo()
                .scan()) {

            ClassInfoList annotatedClasses = scanResult.getClassesWithAnnotation(DAO.class);

            for (ClassInfo classInfo : annotatedClasses) {
                if (classInfo.isAbstract() || !classInfo.isStandardClass()) {
                    warning("Skipping abstract class/interface " + classInfo.getName());
                    acceptBadDAO(classInfo.loadClass());
                    continue;
                }

                if (!classInfo.extendsSuperclass(AbstractDAO.class)) {
                    warning("Class " + classInfo.getName() + " is annotated with @DAO but does not extend AbstractDAO. Skipping.");
                    acceptBadDAO(classInfo.loadClass());
                    continue;
                }
                Class<? extends AbstractDAO> daoClass = classInfo.loadClass().asSubclass(AbstractDAO.class);

                if (daoClass.getDeclaredConstructors().length != 1) {
                    warning("Class " + daoClass.getName() + " is annotated with @DAO but does not have exactly one constructor. Skipping.");
                    acceptBadDAO(classInfo.loadClass());
                    continue;
                }
                //noinspection unchecked
                Constructor<AbstractDAO> constructor = (Constructor<AbstractDAO>) daoClass.getDeclaredConstructors()[0];
                if (constructor.getParameterCount() > 0) {
                    warning(daoClass.getName() + " has invalid constructor. Constructor must have no parameters.");
                    acceptBadDAO(classInfo.loadClass());
                    continue;
                }

                DAO annotation = daoClass.getAnnotation(DAO.class);

                if (annotation.tableName() == null || !annotation.tableName().matches(TABLE_NAME_REGEX)) {
                    warning("Invalid table name for DAO " + daoClass.getName() + ": " + annotation.tableName());
                    acceptBadDAO(daoClass);
                    continue;
                }

                AbstractDAO dao;
                try {
                    dao = constructor.newInstance();
                } catch (Exception e) {
                    warning("Failed to instantiate DAO " + daoClass.getName() + ": " + e.getMessage());
                    acceptBadDAO(daoClass);
                    continue;
                }

                dao.sQL = this;
                dao.tableName = annotation.tableName();

                daoMap.put(daoClass, dao);
            }
        }

        Class<?> currentClass = getClass();
        do {
            Field[] declaredFields = currentClass.getDeclaredFields();
            for (Field field : declaredFields) {
                if (!field.isAnnotationPresent(DAOField.class)) continue;
                if (Modifier.isStatic(field.getModifiers())) {
                    warning("Field " + field.getName() + " in class " + currentClass.getName() + " is annotated with @DAOField but is static. Skipping.");
                    acceptBadDAOField(field);
                    continue;
                }
                field.setAccessible(true);

                try {
                    var val = field.get(this);
                    if (val == null) {
                        warning("Field " + field.getName() + " in class " + currentClass.getName() + " is annotated with @DAOField but is null. Fields should be initialized manually. Skipping.");
                        acceptBadDAOField(field);
                        continue;
                    }

                    if (!AbstractDAO.class.isAssignableFrom(val.getClass())) {
                        warning("Field " + field.getName() + " is annotated with @DAOField but does not extend AbstractDAO. Skipping.");
                        acceptBadDAOField(field);
                        continue;
                    }

                    AbstractDAO<ConnectionManager> dao = (AbstractDAO<ConnectionManager>) val;
                    dao.sQL = this;

                    daoFieldList.add(dao);
                } catch (IllegalAccessException e) {
                    throw new RuntimeException(e);
                }
            }

            currentClass = currentClass.getSuperclass();
        } while (currentClass != null);
    }

    void acceptBadDAO(Class<?> badDAO) {
    }

    void acceptBadDAOField(Field badField) {
    }
}
