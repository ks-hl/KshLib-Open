package dev.kshl.kshlib.sql;

import dev.kshl.kshlib.exceptions.BusyException;

import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class SQLStringValueTest {
    @DatabaseTest
    public void prepare_sqlStringValue_storedAsToStringText(ConnectionManager connectionManager) throws SQLException, BusyException {
        connectionManager.execute("DROP TABLE IF EXISTS sql_string_value", 100);
        connectionManager.execute("CREATE TABLE sql_string_value (v TEXT)", 100);
        SQLStringValue value = new SQLStringValue() {
            @Override
            public String toString() {
                return "[1.0,2.0]";
            }
        };
        connectionManager.execute("INSERT INTO sql_string_value (v) VALUES (?)", 100, value);
        String read = connectionManager.query("SELECT v FROM sql_string_value", rs -> rs.next() ? rs.getString(1) : null, 100);
        assertEquals("[1.0,2.0]", read);
    }
}
