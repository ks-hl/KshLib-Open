package dev.kshl.kshlib.sql;

import dev.kshl.kshlib.exceptions.BusyException;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

public class SQLIDManagerStrTest {
    private SQLIDManager.Str idManagerStr;

    private void setup(ConnectionManager connectionManager) throws SQLException, BusyException {
        this.idManagerStr = new SQLIDManager.Str(checkTable(connectionManager, "id_str"));
        this.idManagerStr.sQL = connectionManager;
        connectionManager.accept(connection -> idManagerStr.init(connection)).executeQuery(3000L);
    }

    @DatabaseTest
    public void testSQLIDManagerStr(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        assert idManagerStr.getValueOpt(1).isEmpty();
        assert idManagerStr.getIDOpt("test", false).isEmpty();

        int uid = idManagerStr.getIDOrInsert("test");
        assert uid > 0;
        assertEquals("test", idManagerStr.getValueOpt(uid).orElse(null));
        assertEquals(uid, idManagerStr.getIDOpt("test", false).orElse(null));
    }


    @DatabaseTest
    public void testPutAllGetAll(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        List<String> values = List.of("a", "b", "c");
        idManagerStr.putAll(values);

        Map<String, Integer> ids = idManagerStr.getAll(values);
        assertEquals(3, ids.size());
        assertEquals(1, ids.get("a").intValue());
        assertEquals(2, ids.get("b").intValue());
        assertEquals(3, ids.get("c").intValue());
    }

    @DatabaseTest
    public void testUniqueInsertion(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        assertEquals(1, idManagerStr.getIDOrInsert("a"));
        assertEquals(1, idManagerStr.getIDOrInsert("a"));
    }

    @DatabaseTest
    public void testRemove(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        int uid = idManagerStr.getIDOrInsert("removeme");
        assertTrue(idManagerStr.getValueOpt(uid).isPresent());

        assertTrue(idManagerStr.remove(uid));
        idManagerStr.clearCache();
        assertTrue(idManagerStr.getValueOpt(uid).isEmpty());

        assertFalse(idManagerStr.remove(uid));
        assertFalse(idManagerStr.remove(99999));
    }

    @DatabaseTest
    public void testGetValueOptInvalidIds(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        assertTrue(idManagerStr.getValueOpt(0).isEmpty());
        assertTrue(idManagerStr.getValueOpt(-1).isEmpty());
        assertTrue(idManagerStr.getValueOpt(-100).isEmpty());
    }

    @DatabaseTest
    public void testGetIDOrInsertNullThrows(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        assertThrows(NullPointerException.class, () -> idManagerStr.getIDOrInsert(null));
    }

    @DatabaseTest
    public void testGetIDOrInsertInvalidValues(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        assertThrows(IllegalArgumentException.class, () -> idManagerStr.getIDOrInsert(""));
        assertThrows(IllegalArgumentException.class, () -> idManagerStr.getIDOrInsert("#null"));
        assertThrows(IllegalArgumentException.class, () -> idManagerStr.getIDOrInsert("#NULL"));
    }

    @DatabaseTest
    public void testGetIDOptInvalidReturnsEmpty(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        assertTrue(idManagerStr.getIDOpt(null, false).isEmpty());
        assertTrue(idManagerStr.getIDOpt("", false).isEmpty());
        assertTrue(idManagerStr.getIDOpt("#null", true).isEmpty());
    }

    @DatabaseTest
    public void testPut(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        idManagerStr.put(100, "forced");
        idManagerStr.clearCache();
        assertEquals("forced", idManagerStr.getValueOpt(100).orElse(null));
        assertEquals(100, idManagerStr.getIDOpt("forced", false).orElse(null));
    }

    @DatabaseTest
    public void testPutDuplicateIdThrows(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        idManagerStr.put(1, "first");
        assertThrows(Exception.class, () -> idManagerStr.put(1, "second"));
    }

    @DatabaseTest
    public void testGetOrInsertAll(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        idManagerStr.getIDOrInsert("a");

        List<String> values = List.of("a", "b", "c");
        Map<String, Integer> ids = idManagerStr.getOrInsertAll(values);

        assertEquals(3, ids.size());
        assertEquals(1, ids.get("a").intValue());
        assertTrue(ids.get("b") > 0);
        assertTrue(ids.get("c") > 0);
        assertTrue(!Objects.equals(ids.get("b"), ids.get("c")));
    }

    @DatabaseTest
    public void testGetIDRequireNewDistinctIds(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        int uid1 = idManagerStr.getIDRequireNew("x");
        assertThrows(SQLException.class, () -> idManagerStr.getIDRequireNew("x"));

        int uid2 = idManagerStr.getIDRequireNew("y");
        assertTrue(uid1 != uid2);
    }


    @DatabaseTest
    public void testLongNullIsInvalid(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        assertTrue(idManagerStr.getIDOpt(null, false).isEmpty());
        assertTrue(idManagerStr.getIDOpt(null, true).isEmpty());
    }

    @DatabaseTest
    public void testUUIDNullIsInvalid(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        assertTrue(idManagerStr.getIDOpt(null, false).isEmpty());
        assertTrue(idManagerStr.getIDOpt(null, true).isEmpty());
    }

    @DatabaseTest
    public void testPutAllIdempotent(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        List<String> values = List.of("x", "y", "z");
        idManagerStr.putAll(values);
        idManagerStr.putAll(values);

        Map<String, Integer> ids = idManagerStr.getAll(values);
        assertEquals(3, ids.size());
        assertEquals(1, ids.get("x").intValue());
        assertEquals(2, ids.get("y").intValue());
        assertEquals(3, ids.get("z").intValue());
    }

    @DatabaseTest
    public void testCaseSensitiveCache(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        idManagerStr.getIDOrInsert("Hello");
        connectionManager.execute("DROP TABLE " + idManagerStr.getTableName(), 3000);
        assertThrows(SQLException.class, () -> idManagerStr.getIDOpt("hello", false));
        assertThrows(SQLException.class, () -> idManagerStr.getIDOpt("HELLO", false));
    }

    @DatabaseTest
    public void testRemoveAndReinsert(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        int uid1 = idManagerStr.getIDOrInsert("val");
        assertTrue(idManagerStr.remove(uid1));
        idManagerStr.clearCache();

        int uid2 = idManagerStr.getIDOrInsert("val");
        assertTrue(uid2 > uid1);
        assertEquals("val", idManagerStr.getValueOpt(uid2).orElse(null));
    }

    @DatabaseTest
    public void testManyValues(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        for (int i = 0; i < 100; i++) {
            int uid = idManagerStr.getIDOrInsert("val_" + i);
            assertEquals(i + 1, uid);
        }

        idManagerStr.clearCache();
        for (int i = 0; i < 100; i++) {
            assertEquals("val_" + i, idManagerStr.getValueOpt(i + 1).orElse(null));
        }
    }

    @DatabaseTest
    public void testGetAll(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        Set<String> values = new HashSet<>();

        for (int i = 0; i < 10; i++) {
            String val = "val_" + i;
            values.add(val);
            idManagerStr.getIDOrInsert(val);
        }

        var valuesRetrieved = idManagerStr.getAll((Integer) null);
        assertEquals(values.size(), valuesRetrieved.size());
        for (String value : valuesRetrieved.values()) {
            assertTrue(values.contains(value));
        }

        assertEquals(5, idManagerStr.getAll(5).size());
    }


    @DatabaseTest
    public void testClearCacheForcesDbLookup(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        int uid = idManagerStr.getIDOrInsert("cached");
        assertEquals("cached", idManagerStr.getValueOpt(uid).orElse(null));
        assertEquals(uid, idManagerStr.getIDOpt("cached", false).orElse(null));

        idManagerStr.clearCache();

        assertEquals("cached", idManagerStr.getValueOpt(uid).orElse(null));
        assertEquals(uid, idManagerStr.getIDOpt("cached", false).orElse(null));
    }

    @DatabaseTest
    public void testGetIDAndValue(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        assertTrue(idManagerStr.getIDAndValue("nope").isEmpty());

        int uid = idManagerStr.getIDOrInsert("hello");
        idManagerStr.clearCache();

        var pair = idManagerStr.getIDAndValue("hello").orElseThrow();
        assertEquals(uid, pair.id());
        assertEquals("hello", pair.value());
    }

    @DatabaseTest
    public void testGetIDAndValueInvalidReturnsEmpty(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        assertTrue(idManagerStr.getIDAndValue(null).isEmpty());
        assertTrue(idManagerStr.getIDAndValue("").isEmpty());
        assertTrue(idManagerStr.getIDAndValue("#null").isEmpty());
    }

    @DatabaseTest
    public void testInitTwiceThrows(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        assertThrows(IllegalStateException.class, () -> connectionManager.execute(idManagerStr::init, 100));
    }

    @DatabaseTest
    public void getIDAndValueIsCaseSensitive(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);
        int uid = idManagerStr.getIDOrInsert("bob");
        idManagerStr.clearCache();
        var found = idManagerStr.getIDAndValue("bob").orElseThrow();
        assertEquals(uid, found.id());
        assertEquals("bob", found.value());
        if (!connectionManager.isMySQL()) {
            idManagerStr.clearCache();
            assertTrue(idManagerStr.getIDAndValue("Bob").isEmpty());
        }
    }

    @DatabaseTest
    public void getOrInsertAllWithQuote(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);
        Map<String, Integer> ids = idManagerStr.getOrInsertAll(List.of("o'brien", "plain"));
        assertEquals(2, ids.size());
        assertNotNull(ids.get("o'brien"));
        assertNotNull(ids.get("plain"));
        assertNotEquals(ids.get("o'brien"), ids.get("plain"));
        assertEquals(ids.get("o'brien"), idManagerStr.getIDOpt("o'brien", false).orElse(null));
    }

    @DatabaseTest
    public void getAllDoesNotInject(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);
        idManagerStr.getIDOrInsert("a");
        idManagerStr.getIDOrInsert("b");
        String evil = "x') OR 1=1 --";
        Map<String, Integer> ids = idManagerStr.getAll(List.of(evil));
        assertEquals(1, ids.size());
        assertTrue(ids.containsKey(evil));
        assertNull(ids.get(evil));
    }

    @DatabaseTest
    public void getAllEmptyReturnsEmpty(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);
        assertTrue(idManagerStr.getAll(List.<String>of()).isEmpty());
    }

    @DatabaseTest
    public void getAllManyValues(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);
        List<String> values = new ArrayList<>();
        for (int i = 0; i < 1200; i++) values.add("v" + i);
        idManagerStr.putAll(values);
        Map<String, Integer> ids = idManagerStr.getAll(values);
        assertEquals(1200, ids.size());
        assertFalse(ids.containsValue(null));
    }

    @DatabaseTest
    public void removeClearsCache(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);
        int uid = idManagerStr.getIDOrInsert("removeme");
        assertTrue(idManagerStr.remove(uid));
        assertTrue(idManagerStr.getValueOpt(uid).isEmpty());
        assertTrue(idManagerStr.getIDOpt("removeme", false).isEmpty());
        int newId = idManagerStr.getIDOrInsert("removeme");
        idManagerStr.clearCache();
        assertEquals(Optional.of("removeme"), idManagerStr.getValueOpt(newId));
    }

    private static String checkTable(ConnectionManager connectionManager, String table) throws SQLException, BusyException {
    assertFalse(connectionManager.tableExists(table));
    return table;
    }

}
