package dev.kshl.kshlib.function;

import java.sql.ResultSet;
import java.sql.SQLException;

@FunctionalInterface
public interface ResultSetConsumer {
    void consume(ResultSet connection) throws SQLException;

    /**
     * If the ResultSet has a next row (first row), accept the ResultSet, otherwise do nothing.
     */
    static <T> ResultSetConsumer queryOne(ResultSetConsumer consumer) {
        return rs -> {
            if (rs.next()) consumer.consume(rs);
        };
    }
}
