package dev.kshl.kshlib.function;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.function.Supplier;

@FunctionalInterface
public interface ResultSetFunction<T> {
    T apply(ResultSet connection) throws SQLException;

    /**
     * If the ResultSet has a next row (first row), apply the function, otherwise return the default value.
     */
    static <T> ResultSetFunction<T> queryOne(ResultSetFunction<T> function, T def) {
        return rs -> {
            if (rs.next()) {
                return function.apply(rs);
            } else {
                return def;
            }
        };
    }

    /**
     * If the ResultSet has a next row (first row), apply the function, otherwise throw.
     */
    static <T, E extends RuntimeException> ResultSetFunction<T> queryOneOrThrow(ResultSetFunction<T> function, Supplier<E> exceptionSupplier) {
        return rs -> {
            if (rs.next()) {
                return function.apply(rs);
            } else {
                throw exceptionSupplier.get();
            }
        };
    }

    /**
     * If the ResultSet has a next row (first row), apply the function, otherwise throw.
     */
    static <T> ResultSetFunction<Optional<T>> queryOneOpt(ResultSetFunction<T> function) {
        return rs -> {
            if (rs.next()) {
                return Optional.ofNullable(function.apply(rs));
            } else {
                return Optional.empty();
            }
        };
    }
}
