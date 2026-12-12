package dev.kshl.kshlib.sql;

import lombok.Getter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class TestDAOInitialization {
    @TempDir
    public static Path tempDir;


    @Test
    public void testDAOInitialization() throws Exception {
        Set<Class<?>> expectedBadDAOs = new HashSet<>(List.of(BadConstructorDAO.class, ExtraConstructorDAO.class, DAONotExtends.class, DAOInterface.class, BadTableNameDAO.class, BlankTableNameDAO.class));
        Set<String> expectedBadDAOFields = new HashSet<>(List.of("wrongType", "daoStatic"));

        try (ConnectionManager connectionManager = new ConnectionManager(tempDir.resolve(UUID.randomUUID() + ".db").toFile()) {

            @DAOField
            private static final AbstractDAO<?> daoStatic = new GoodDAO();
            @DAOField
            private final AbstractDAO<?> goodDAO = new GoodDAO();
            @DAOField
            private final AbstractDAO<?> goodDAO2 = new GoodDAO();
            @DAOField
            private final int wrongType = 1;

            @Override
            protected void init(Connection connection) {
            }

            @Override
            void acceptBadDAO(Class<?> badDAO) {
                assertTrue(expectedBadDAOs.remove(badDAO));
                System.out.println("Bad DAO: " + badDAO);
            }

            @Override
            void acceptBadDAOField(Field badField) {
                assertTrue(expectedBadDAOFields.remove(badField.getName()));
                System.out.println("Bad DAO Field: " + badField.getName());
            }
        }) {
            connectionManager.init();

            GoodDAO dao = connectionManager.getDAO(GoodDAO.class);
            assertNotNull(dao);
            assertTrue(dao.isInitialized());
            assertEquals(connectionManager, dao.getSQL()); // Is this a valid equals? Works for now

            assertNull(connectionManager.getDAO(BadConstructorDAO.class));
            assertNull(connectionManager.getDAO(ExtraConstructorDAO.class));

            assertTrue(expectedBadDAOs.isEmpty(), "DAOs not marked as bad: " + expectedBadDAOs);
            assertTrue(expectedBadDAOFields.isEmpty(), "DAOs fields not marked as bad: " + expectedBadDAOFields);

            assertTrue(((GoodDAO) connectionManager.getClass().getDeclaredField("goodDAO").get(connectionManager)).isInitialized());
            assertTrue(((GoodDAO) connectionManager.getClass().getDeclaredField("goodDAO2").get(connectionManager)).isInitialized());
        }
    }

    @DAO(tableName = "GoodDAO")
    public static class GoodDAO extends AbstractDAO<ConnectionManager> {
        @Getter
        private boolean initialized = false;

        @Override
        public void init(Connection connection) throws SQLException {
            assertFalse(initialized);
            initialized = true;
        }
    }

    @DAO(tableName = "BadConstructorDAO")
    public static class BadConstructorDAO extends AbstractDAO<ConnectionManager> {
        public BadConstructorDAO(Void v) {
        }

        @Override
        public void init(Connection connection) throws SQLException {
        }
    }

    @DAO(tableName = "ExtraConstructorDAO")
    public static class ExtraConstructorDAO extends AbstractDAO<ConnectionManager> {
        public ExtraConstructorDAO() {
            super();
        }

        public ExtraConstructorDAO(Void v) {
            this();
        }

        @Override
        public void init(Connection connection) throws SQLException {
        }
    }

    @DAO(tableName = "DAONotExtends")
    public static class DAONotExtends {
    }

    @DAO(tableName = "DAOInterface")
    public interface DAOInterface {
    }

    @DAO(tableName = "badTableName!")
    public static class BadTableNameDAO extends GoodDAO {
    }

    @DAO(tableName = "")
    public static class BlankTableNameDAO extends GoodDAO {
    }
}
