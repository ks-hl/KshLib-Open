package dev.kshl.kshlib.sql;

import dev.kshl.kshlib.exceptions.BusyException;

import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SQLIDManagerTest {
    private SQLIDManager.UUIDText idManagerUID;
    private SQLIDManager.L idManagerLong;

    private static String checkTable(ConnectionManager connectionManager, String table) throws SQLException, BusyException {
        assertFalse(connectionManager.tableExists(table));
        return table;
    }

    private void setup(ConnectionManager connectionManager) throws SQLException, BusyException {
        this.idManagerUID = new SQLIDManager.UUIDText(checkTable(connectionManager, "id_uuid"));
        this.idManagerLong = new SQLIDManager.L(checkTable(connectionManager, "id_long"));

        this.idManagerUID.sQL = connectionManager;
        this.idManagerLong.sQL = connectionManager;

        connectionManager.execute(connection -> {
            idManagerUID.init(connection);
            idManagerLong.init(connection);
        }, 3000L);
    }


    @DatabaseTest
    public void testSQLIDManagerUUID(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        UUID val1 = UUID.randomUUID();
        UUID val2 = UUID.randomUUID();

        assert idManagerUID.getIDOpt(val1, false).isEmpty();
        assert idManagerUID.getIDOpt(val2, false).isEmpty();

        int uid1 = idManagerUID.getIDOrInsert(val1);
        assert uid1 > 0;

        int uid2 = idManagerUID.getIDOrInsert(val2);
        assert uid2 > 0;

        assert uid1 != uid2;

        assertEquals(val1, idManagerUID.getValueOpt(uid1).orElse(null));
        assertEquals(val2, idManagerUID.getValueOpt(uid2).orElse(null));

        assertEquals(uid1, idManagerUID.getIDOpt(val1, false).orElse(null));
        assertEquals(uid2, idManagerUID.getIDOpt(val2, false).orElse(null));
    }

    @DatabaseTest
    public void testSQLIDManagerLong(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        assertTrue(idManagerLong.getValueOpt(1).isEmpty());
        assertTrue(idManagerLong.getIDOpt(42L, false).isEmpty());

        int uid1 = idManagerLong.getIDOrInsert(42L);
        assertTrue(uid1 > 0);
        assertEquals(42L, idManagerLong.getValueOpt(uid1).orElse(null));
        assertEquals(uid1, idManagerLong.getIDOpt(42L, false).orElse(null));

        int uid2 = idManagerLong.getIDOrInsert(Long.MAX_VALUE);
        assertTrue(uid2 > 0);
        assertTrue(uid1 != uid2);
        assertEquals(Long.MAX_VALUE, idManagerLong.getValueOpt(uid2).orElse(null));
    }

    @DatabaseTest
    public void testGetNewUniqueID(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        UUID generated = idManagerUID.getNewUniqueID(UUID::randomUUID);
        assertTrue(idManagerUID.getIDOpt(generated, false).isPresent());
    }

    @DatabaseTest
    public void getNewUniqueIDRetriesOnCollision(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        UUID existing = UUID.randomUUID();
        idManagerUID.getIDOrInsert(existing);
        UUID fresh = UUID.randomUUID();
        var iterator = List.of(existing, fresh).iterator();
        int[] calls = {0};
        UUID result = idManagerUID.getNewUniqueID(() -> {
            calls[0]++;
            return iterator.next();
        });
        assertEquals(fresh, result);
        assertEquals(2, calls[0]);
        assertTrue(idManagerUID.getIDOpt(fresh, false).isPresent());
    }

    @DatabaseTest
    public void getIDRequireNewDuplicateIsConstraintViolation(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        UUID value = UUID.randomUUID();
        idManagerUID.getIDRequireNew(value);
        SQLException e = assertThrows(SQLException.class, () -> idManagerUID.getIDRequireNew(value));
        assertTrue(connectionManager.isConstraintViolation(e));
        assertTrue(e.getMessage().startsWith("ID already exists for value "));
    }

    @DatabaseTest
    public void testOperationsBeforeInitThrow(ConnectionManager connectionManager) throws SQLException, BusyException {
        String table = "id_no_init";
        assertFalse(connectionManager.tableExists(table));
        SQLIDManager.Str idManager = new SQLIDManager.Str(table);
        idManager.sQL = connectionManager;

        assertThrows(IllegalStateException.class, () -> idManager.getIDOrInsert("test"));
        assertThrows(IllegalStateException.class, () -> idManager.getValueOpt(1));
    }
}















