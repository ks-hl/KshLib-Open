package dev.kshl.kshlib.sql;

import dev.kshl.kshlib.exceptions.BusyException;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class StatementBuilderTest {
    @DatabaseTest
    public void testTableNameReplacement(ConnectionManager connectionManager) throws SQLException, BusyException {
        connectionManager.execute("DROP TABLE IF EXISTS tbl", 3000L);
        connectionManager.execute("CREATE TABLE tbl (a INT)", 3000L);
        connectionManager.execute("INSERT INTO $tableName (a) VALUES (1)").tableName("tbl").executeQuery(3000L);
        assertEquals(1, connectionManager.applyResultSet("SELECT a FROM $tableName", rs -> {
            if (!rs.next()) throw new IllegalStateException("No results");
            return rs.getInt(1);
        }).tableName("tbl").executeQuery(3000L));
        var iae = assertThrows(IllegalArgumentException.class, () -> connectionManager.execute("SELECT a FROM $tableName").executeQuery(3000L));
        assertTrue(iae.getMessage().contains("no tableName was provided"));
    }
}
