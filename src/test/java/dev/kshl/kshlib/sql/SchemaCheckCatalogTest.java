package dev.kshl.kshlib.sql;

import dev.kshl.kshlib.exceptions.BusyException;
import org.junit.jupiter.api.Assumptions;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SchemaCheckCatalogTest {
    @DatabaseTest
    public void schemaChecksStayInOwnDatabase(ConnectionManager connectionManager) throws SQLException, BusyException {
        connectionManager.execute("CREATE TABLE catalog_probe (a INTEGER PRIMARY KEY, b VARCHAR(20) UNIQUE)", 3000);
        assertTrue(connectionManager.tableExists("catalog_probe"));
        assertTrue(connectionManager.columnExists("catalog_probe", "a"));
        assertTrue(connectionManager.primaryKeyExists("catalog_probe"));
        assertTrue(connectionManager.uniqueConstraintExists("catalog_probe", "b"));
        assertFalse(connectionManager.columnExists("catalog_probe", "nope"));

        if (!connectionManager.isMySQL()) return;
        try {
            try {
                connectionManager.execute("CREATE DATABASE IF NOT EXISTS kshlib_other_catalog", 3000);
            } catch (SQLException e) {
                Assumptions.abort("cannot create a second database");
            }
            connectionManager.execute("CREATE TABLE kshlib_other_catalog.other_only (a INT PRIMARY KEY, b VARCHAR(20) UNIQUE)", 3000);
            assertFalse(connectionManager.tableExists("other_only"));
            assertFalse(connectionManager.columnExists("other_only", "a"));
            assertFalse(connectionManager.primaryKeyExists("other_only"));
            assertFalse(connectionManager.indexExists("other_only", "b"));
            assertFalse(connectionManager.uniqueConstraintExists("other_only", "b"));
        } finally {
            connectionManager.execute("DROP DATABASE IF EXISTS kshlib_other_catalog", 3000);
        }
    }
}
