package dev.kshl.kshlib.sql;

import dev.kshl.kshlib.collection.BiDiCache;
import dev.kshl.kshlib.collection.BiDiCacheString;
import dev.kshl.kshlib.exceptions.BusyException;
import dev.kshl.kshlib.function.ConnectionConsumer;
import dev.kshl.kshlib.function.ConnectionFunction;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

public abstract class SQLIDManager<V> extends AbstractDAO {

    private final String table;
    private final BiDiCache<Integer, V> cache;
    private boolean initDone;

    protected SQLIDManager(String table, BiDiCache<Integer, V> cache) {
        this.table = ConnectionManager.validateTableName(table);
        this.cache = cache;
    }

    protected SQLIDManager(String table) {
        this(table, new BiDiCache<>(1, TimeUnit.HOURS));
    }

    public void init(Connection connection) throws SQLException {
        if (initDone) throw new IllegalStateException("Initialization is already complete.");

        boolean migrationRequired = getSQL().tableExists(connection, table) && !getSQL().uniqueConstraintExists(connection, table, "id");

        if (migrationRequired) {
            System.out.println("Migrating ID table `" + table + "` to add unique constraint");
            getSQL().execute(connection, "DROP TABLE IF EXISTS " + table + "_temp");
            getSQL().execute(connection, "ALTER TABLE " + table + " RENAME TO " + table + "_temp");
        }

        String metaData = getTableMetaDataColumns().trim();
        if (!metaData.isBlank() && !metaData.startsWith(",")) metaData = "," + metaData;
        getSQL().execute(connection, String.format("""
                CREATE TABLE IF NOT EXISTS %s (
                    value %s UNIQUE,
                    id INTEGER PRIMARY KEY %s UNIQUE
                    %s
                )""", table, getDataType(), getSQL().autoincrement(), metaData));

        if (migrationRequired) {
            getSQL().query(connection, "SELECT id,value FROM " + table + "_temp ORDER BY id ASC", rs -> {
                while (rs.next()) {
                    V value = getValue(rs, 2);
                    int id = rs.getInt(1);
                    try {
                        getSQL().execute(connection, "INSERT INTO " + table + " (id,value) VALUES (?,?)", id, toDatabaseObject(value));
                    } catch (SQLException e) {
                        if (getSQL().isConstraintViolation(e)) {
                            System.err.println("Found duplicate ID `" + id + "` for value `" + value + "` in table " + table);
                        }
                    }
                }
            });
        }
        getSQL().execute(connection, "DROP TABLE IF EXISTS " + table + "_temp");

        createValueIndex(connection);

        initDone = true;
    }

    void createValueIndex(Connection connection) throws SQLException {
    }

    protected String getTableMetaDataColumns() {
        return "";
    }


    public int getIDOrInsert(@Nonnull V value) throws SQLException, BusyException {
        return getSQL().execute((ConnectionFunction<Integer>) connection -> getIDOrInsert(connection, value), 3000L);
    }

    public int getIDOrInsert(Connection connection, @Nonnull V value) throws SQLException {
        Objects.requireNonNull(value, "value must be nonnull");
        if (isInvalid(value)) throw new IllegalArgumentException("Invalid value: " + value);

        return getIDOpt(connection, value, true, false).orElseThrow();
    }

    public Optional<Integer> getIDOpt(V value, boolean insert) throws SQLException, BusyException {
        return getIDOpt(value, insert, false);
    }

    private Optional<Integer> getIDOpt(V value, boolean insert, boolean requireNew) throws SQLException, BusyException {
        if (!requireNew) {
            var preExisting = getSQL().apply(connection -> getIDOpt(connection, value, false, false)).readOnly().executeQuery(3000L);
            if (preExisting.isPresent() || !insert) return preExisting;
        }
        return getSQL().execute((ConnectionFunction<Optional<Integer>>) connection -> getIDOpt(connection, value, insert, requireNew), 10000L);
    }

    public Optional<Integer> getIDOpt(Connection connection, V value, boolean insert) throws SQLException {
        return getIDOpt(connection, value, insert, false);
    }

    protected V mapValue(V value) {
        return value;
    }

    private Optional<Integer> getIDOpt(Connection connection, V _value, boolean insert, boolean requireNew) throws SQLException {
        if (!initDone) throw new IllegalStateException("Initialization is not complete.");
        V value = mapValue(_value);
        if (value == null || isInvalid(value)) return Optional.empty();

        if (!requireNew) {
            Integer cachedUID = cache.getKey(value);
            if (cachedUID != null) return Optional.of(cachedUID);
        }

        if (insert || requireNew) {
            String statement = requireNew ? "INSERT" : getSQL().getInsertOrIgnore();
            statement += " INTO " + table + " (value) VALUES (?)";
            try {
                getSQL().execute(connection, statement, toDatabaseObject(value));
            } catch (SQLException e) {
                if (getSQL().isConstraintViolation(e))
                    throw new SQLException("ID already exists for value " + value, e.getSQLState(), e.getErrorCode(), e);
                throw e;
            }
        }
        return getSQL().query(connection, "SELECT id,value FROM " + table + " WHERE " + getWhereValueEquals(), rs -> {
            if (!rs.next()) return Optional.empty();
            int result = rs.getInt(1);
            cache(result, getValue(rs, 2));
            return Optional.of(result);
        }, toDatabaseObject(value));
    }

    public Optional<IDValue<V>> getIDAndValue(V value) throws SQLException, BusyException {
        return getSQL().apply(connection -> getIDAndValue(connection, value)).executeQuery(3000L);
    }

    public Optional<IDValue<V>> getIDAndValue(Connection connection, V _value) throws SQLException {
        if (!initDone) throw new IllegalStateException("Initialization is not complete.");
        V value = mapValue(_value);
        if (value == null || isInvalid(value)) return Optional.empty();

        var cachedEntryOpt = cache.getBothFromValue(value);
        if (cachedEntryOpt.isPresent()) {
            var entry = cachedEntryOpt.get();
            return Optional.of(new IDValue<>(entry.getKey(), entry.getValue()));
        }

        Optional<IDValue<V>> out = getSQL().query(connection, "SELECT id,value FROM " + table + " WHERE " + getWhereValueEquals(), rs -> {
            if (!rs.next()) return Optional.empty();
            return Optional.of(new IDValue<>(rs.getInt(1), getValue(rs, 2)));
        }, toDatabaseObject(value));
        out.ifPresent(opt -> cache(opt.id(), opt.value()));
        return out;
    }

    public int getIDRequireNew(V value) throws SQLException, BusyException {
        return getIDOpt(value, true, true).orElseThrow();
    }

    public V getNewUniqueID(Supplier<V> idCreator) throws SQLException, BusyException {
        for (int i = 0; i < 10000; i++) {
            V id = idCreator.get();
            try {
                getIDRequireNew(id);
            } catch (SQLException e) {
                if (getSQL().isConstraintViolation(e)) continue;
                throw e;
            }
            return id;
        }
        throw new IllegalStateException("Failed to generate a new ID after 10000 iterations");
    }

    /**
     * Forces the provided uid/value pair into the database. This should really only be used for migrations or testing. Otherwise use {@link #getIDOpt(Object, boolean)}
     */
    public void put(int id, V value) throws SQLException, BusyException {
        getSQL().execute("INSERT INTO " + table + " (id,value) VALUES (?,?)", 3000L, id, toDatabaseObject(mapValue(value)));
    }

    public Optional<V> getValueOpt(int id) throws SQLException, BusyException {
        return getSQL().apply(connection -> getValueOpt(connection, id)).readOnly().executeQuery(3000L);
    }

    public Optional<V> getValueOpt(Connection connection, int id) throws SQLException {
        if (!initDone) throw new IllegalStateException("Initialization is not complete.");
        if (id <= 0) return Optional.empty();
        V cachedValue = cache.get(id);
        if (cachedValue != null) return Optional.of(cachedValue);
        return getSQL().query(connection, "SELECT value FROM " + table + " WHERE id=?", rs -> {
            if (!rs.next()) return Optional.empty();

            V value = getValue(rs, 1);
            cache(id, value);
            return Optional.ofNullable(value);
        }, id);
    }

    public void putAll(Collection<V> values) throws SQLException, BusyException {
        getSQL().execute((ConnectionConsumer) connection -> putAll(connection, values), 3000L);
    }

    public void putAll(Connection connection, Collection<V> values) throws SQLException {
        getSQL().executeBatch(connection, getSQL().getInsertOrIgnore() + " INTO " + table + " (value) VALUES (?)", values, v -> List.of(toDatabaseObject(mapValue(v))));
    }

    public Map<Integer, V> getAll(@Nullable Integer limit) throws SQLException, BusyException {
        return getSQL().apply(connection -> getAll(connection, limit)).readOnly().executeQuery(3000L);
    }

    public Map<Integer, V> getAll(Connection connection, @Nullable Integer limit) throws SQLException {
        return getAllStmt(limit).executeQuery(connection);
    }

    public StatementBuilder<Map<Integer, V>> getAllStmt(@Nullable Integer limit) {
        String stmt = "SELECT id,value FROM $tableName";
        if (limit != null) stmt += " LIMIT " + limit;
        return getSQL().applyResultSet(stmt, rs -> {
            Map<Integer, V> out = new HashMap<>();
            while (rs.next()) {
                int id = rs.getInt(1);
                V value = getValue(rs, 2);
                out.put(id, value);
                cache(id, value);
            }
            return out;
        }).tableName(table);
    }

    public Map<V, Integer> getAll(Collection<V> values) throws SQLException, BusyException {
        return getSQL().execute((ConnectionFunction<Map<V, Integer>>) connection -> getAll(connection, values), 3000L);
    }

    public Map<V, Integer> getAll(Connection connection, Collection<V> values) throws SQLException {
        Map<V, Integer> out = new HashMap<>();
        values.forEach(v -> out.put(v, null));
        if (values.isEmpty()) return out;
        List<V> list = new ArrayList<>(values);
        for (int start = 0; start < list.size(); start += 500) {
            List<V> batch = list.subList(start, Math.min(list.size(), start + 500));
            String placeholders = String.join(",", Collections.nCopies(batch.size(), "?"));
            Object[] params = batch.stream().map(this::toDatabaseObject).toArray();
            getSQL().query(connection, "SELECT id,value FROM " + table + " WHERE value IN (" + placeholders + ")", rs -> {
                while (rs.next()) {
                    out.put(getValue(rs, 2), rs.getInt(1));
                }
            }, params);
        }
        return out;
    }

    public Map<V, Integer> getOrInsertAll(Collection<V> values) throws SQLException, BusyException {
        return getSQL().execute((ConnectionFunction<Map<V, Integer>>) connection -> getOrInsertAll(connection, values), 3000L);
    }

    public Map<V, Integer> getOrInsertAll(Connection connection, Collection<V> values) throws SQLException {
        return getSQL().executeTransaction(connection, () -> {
            putAll(connection, values);
            return getAll(connection, values);
        });
    }

    protected void cache(int id, V value) {
        if (id <= 0) return;
        cache.put(id, value);
    }

    public void clearCache() {
        cache.clear();
    }

    public boolean remove(int id) throws SQLException, BusyException {
        return getSQL().execute((ConnectionFunction<Boolean>) connection -> remove(connection, id), 3000L);
    }

    public boolean remove(Connection connection, int id) throws SQLException {
        boolean removed = getSQL().executeReturnRows(connection, "DELETE FROM " + table + " WHERE id=?", id) > 0;
        cache.remove(id);
        return removed;
    }

    @Override
    public String getTableName() {
        return table;
    }

    protected abstract V getValue(ResultSet rs, int index) throws SQLException;

    protected abstract Object toDatabaseObject(V value);

    protected abstract boolean isInvalid(V v);

    protected abstract String getDataType();

    protected String getWhereValueEquals() {
        return "value=?";
    }

    public static class Str extends SQLIDManager<String> {

        private final int varcharLength;

        public Str(String table) {
            this(table, 255);
        }

        public Str(String table, int varcharLength) {
            super(table);

            this.varcharLength = varcharLength;
        }

        public Str(String table, int varcharLength, BiDiCache<Integer, String> cache) {
            super(table, cache);

            this.varcharLength = varcharLength;
        }

        @Override
        protected String getValue(ResultSet rs, int i) throws SQLException {
            return rs.getString(i);
        }

        @Override
        protected Object toDatabaseObject(String value) {
            return value;
        }

        @Override
        protected boolean isInvalid(String string) {
            return string == null || string.isEmpty() || string.equalsIgnoreCase("#null");
        }

        @Override
        protected String getTableMetaDataColumns() {
            if (!super.getSQL().isMySQL()) return "";
            return "UNIQUE KEY uniq_" + getTableName() + "_value (value)";
        }

        @Override
        protected String getDataType() {
            return "VARCHAR(" + varcharLength + ")";
        }
    }

    public static class StrCaseInsensitive extends Str {
        public StrCaseInsensitive(String table) {
            this(table, 255);
        }

        public StrCaseInsensitive(String table, int varcharLength) {
            super(table, varcharLength, new BiDiCacheString<>(Duration.ofHours(1)));
        }

        @Override
        void createValueIndex(Connection connection) throws SQLException {
            if (!super.getSQL().isMySQL()) {
                super.getSQL().execute(connection, "CREATE UNIQUE INDEX IF NOT EXISTS idx_" + getTableName() + "_value ON " + getTableName() + " (lower(value))");
            }
        }

        @Override
        public Map<String, Integer> getAll(Connection connection, Collection<String> values) throws SQLException {
            Map<String, Integer> out = super.getAll(connection, values);
            for (String value : values) {
                if (out.get(value) != null) continue;
                getIDOpt(connection, value, false).ifPresent(id -> out.put(value, id));
            }
            out.keySet().retainAll(new HashSet<>(values));
            return out;
        }

        @Override
        protected String getWhereValueEquals() {
            if (!super.getSQL().isMySQL()) {
                return "lower(value)=lower(?)";
            }
            return super.getWhereValueEquals();
        }

        @Override
        protected String getDataType() {
            return super.getDataType() + (getSQL().isMySQL() ? " CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci" : "");
        }
    }

    public static class L extends SQLIDManager<Long> {

        public L(String table) {
            super(table);
        }

        @Override
        protected Long getValue(ResultSet rs, int i) throws SQLException {
            return rs.getLong(i);
        }

        @Override
        protected boolean isInvalid(Long l) {
            return l == null;
        }

        @Override
        protected String getDataType() {
            return "BIGINT";
        }

        @Override
        protected Object toDatabaseObject(Long value) {
            return value;
        }

    }

    static UUID parseUUID(String uuid) {
        if (uuid == null) throw new IllegalArgumentException("uuid cannot be null");
        if (uuid.length() == 32) {
            uuid = uuid.substring(0, 8) + '-' + uuid.substring(8, 12) + '-' + uuid.substring(12, 16) + '-' + uuid.substring(16, 20) + '-' + uuid.substring(20, 32);
        }
        return UUID.fromString(uuid);
    }

    public static class UUIDText extends SQLIDManager<java.util.UUID> {
        public UUIDText(String table) {
            super(table);
        }

        @Override
        protected UUID getValue(ResultSet rs, int i) throws SQLException {
            try {
                return parseUUID(rs.getString(i));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        @Override
        protected boolean isInvalid(UUID uuid) {
            return uuid == null;
        }

        @Override
        protected String getDataType() {
            return "TEXT";
        }

        @Override
        protected Object toDatabaseObject(UUID value) {
            return Objects.requireNonNull(value).toString();
        }

    }
}
