package dev.kshl.kshlib.sql;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.SQLException;

class TestConnectionManager extends ConnectionManager {

    public TestConnectionManager(File sqliteFile) throws IOException, SQLException, ClassNotFoundException {
        super(sqliteFile);

        init();
    }

    public TestConnectionManager(ConnectionPoolHikari pool) throws SQLException {
        super(pool);
        init();
    }

    @Override
    protected boolean isDebug() {
        return true;
    }

    @Override
    protected void init(Connection connection) throws SQLException {
        if (isMySQL()) {
            query(connection, """
                    SELECT concat('DROP TABLE IF EXISTS `', table_name, '`;')
                    FROM information_schema.tables
                    WHERE table_schema = 'test';""", rs -> {
                while (rs.next()) {
                    execute(connection, rs.getString(1));
                }
            });
        }
    }

    @Override
    protected void debug(String line) {
        System.out.println(line);
    }

    @Override
    protected boolean checkAsync() {
        return true;
    }

    @Override
    public void close() {
    }
}
