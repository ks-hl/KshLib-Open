package dev.kshl.kshlib.sql;

import dev.kshl.kshlib.exceptions.BusyException;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

import java.sql.SQLException;
import java.util.Optional;
import java.util.function.Function;

@RequiredArgsConstructor
public class LazyResolverSQL<T, CM extends ConnectionManager> {
    private final CM connectionManager;
    private final Function<CM, T> resolver;

    @Getter
    private boolean resolved;
    private T value;

    public T get(boolean resolve) throws SQLException, BusyException {
        if (resolved || !resolve) return value;

        value = resolver.apply(connectionManager);
        resolved = true;
        return value;
    }

    public T get() throws SQLException, BusyException {
        return get(true);
    }

    public Optional<T> getOpt(boolean resolve) throws SQLException, BusyException {
        return Optional.ofNullable(get(resolve));
    }

    public Optional<T> getOpt() throws SQLException, BusyException {
        return getOpt(true);
    }

    public void set(T value) {
        this.value = value;
        this.resolved = true;
    }
}
