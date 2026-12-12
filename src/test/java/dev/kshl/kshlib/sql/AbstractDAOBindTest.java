package dev.kshl.kshlib.sql;

import static org.junit.jupiter.api.Assertions.assertSame;

public class AbstractDAOBindTest {
    @DatabaseTest
    public void bind_connectionManager_isReturnedBySQLGetter(ConnectionManager connectionManager) {
        SQLIDManager.Str dao = new SQLIDManager.Str("bind_test", 16);
        dao.bind(connectionManager);
        assertSame(connectionManager, dao.getSQL());
    }
}
