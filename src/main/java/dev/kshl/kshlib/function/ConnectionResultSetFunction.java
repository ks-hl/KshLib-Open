package dev.kshl.kshlib.function;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;

@FunctionalInterface
public interface ConnectionResultSetFunction<T> {
    T apply(Connection connection, ResultSet resultSet) throws SQLException;

    /**
     * If the ResultSet has a next row (first row), apply the function, otherwise return the default value.
     */
    static <T> ConnectionResultSetFunction<T> queryOne(ConnectionResultSetFunction<T> function, T def) {
        return (connection, rs) -> {
            if (rs.next()) {
                return function.apply(connection, rs);
            } else {
                return def;
            }
        };
    }
}
