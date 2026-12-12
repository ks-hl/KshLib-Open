package dev.kshl.kshlib.sql;

import lombok.Getter;

import java.sql.Connection;
import java.sql.SQLException;

public abstract class AbstractDAO<S extends ConnectionManager> {
    @Getter
    S sQL; // yes, this is weird casing, tell that to lombok
    @Getter
    String tableName;

    /**
     * Attaches this DAO to a connection manager. For a DAO that is created by hand instead of being injected through {@link DAOField}.
     */
    public void bind(S connectionManager) {
        this.sQL = connectionManager;
    }

    /**
     * Whether the DAO is initialized
     */
    @Getter
    private boolean initialized = false;

    protected abstract void init(Connection connection) throws SQLException;

    /**
     * No-op by default, but can be overridden to perform post-initialization tasks.
     */
    protected void postInit() throws SQLException {
    }

    void setInitialized() {
        initialized = true;
    }

    /**
     * Throws an exception if the DAO is not yet initialized
     *
     * @throws IllegalStateException if the DAO is not yet initialized
     */
    public void checkInitialized() throws IllegalStateException {
        if (!initialized) throw new IllegalStateException("DAO not initialized");
    }

    protected void close() {
    }

    protected String replace(String statement) {
        return statement.replace("$table", getTableName());
    }
}
