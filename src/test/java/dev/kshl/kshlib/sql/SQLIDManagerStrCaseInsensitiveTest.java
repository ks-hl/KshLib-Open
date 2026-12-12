package dev.kshl.kshlib.sql;

import dev.kshl.kshlib.exceptions.BusyException;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

public class SQLIDManagerStrCaseInsensitiveTest {
    private SQLIDManager.StrCaseInsensitive idManagerStrCaseInsensitive;

    private void setup(ConnectionManager connectionManager) throws SQLException, BusyException {
        this.idManagerStrCaseInsensitive = new SQLIDManager.StrCaseInsensitive(checkTable(connectionManager, "id_str_case_insensitive"));
        this.idManagerStrCaseInsensitive.sQL = connectionManager;
        connectionManager.accept(connection -> idManagerStrCaseInsensitive.init(connection)).executeQuery(3000L);
    }

    @DatabaseTest
    public void testCaseInsensitiveCache(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);

        int uid = idManagerStrCaseInsensitive.getIDOrInsert("Hello");
        connectionManager.execute("DROP TABLE " + idManagerStrCaseInsensitive.getTableName(), 3000);
        assertEquals(uid, idManagerStrCaseInsensitive.getIDOpt("hello", false).orElse(-1));
        assertEquals(uid, idManagerStrCaseInsensitive.getIDOpt("HELLO", false).orElse(-1));
    }

    @DatabaseTest
    public void test(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);
        int uid = idManagerStrCaseInsensitive.getIDOrInsert("Hello");
        idManagerStrCaseInsensitive.clearCache();
        assertEquals(uid, idManagerStrCaseInsensitive.getIDOpt("hello", false).orElse(-1));
        idManagerStrCaseInsensitive.clearCache();
        assertEquals(uid, idManagerStrCaseInsensitive.getIDOpt("HELLO", false).orElse(-1));
    }

    private static final List<String> SPELLINGS = List.of("\u00c9cho", "\u00e9cho", "echo", "ECHO", "Echo");

    private Optional<Integer> direct(ConnectionManager connectionManager, String spelling) throws SQLException, BusyException {
        String sql = connectionManager.isMySQL()
                ? "SELECT id FROM id_str_case_insensitive WHERE value=?"
                : "SELECT id FROM id_str_case_insensitive WHERE lower(value)=lower(?)";
        return connectionManager.apply(connection -> connectionManager.query(connection, sql, rs -> {
            if (!rs.next()) return Optional.<Integer>empty();
            return Optional.of(rs.getInt(1));
        }, spelling)).executeQuery(3000L);
    }

    @DatabaseTest
    public void warmLookupsMatchDatabase(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);
        idManagerStrCaseInsensitive.getIDOrInsert("\u00c9cho");
        idManagerStrCaseInsensitive.getIDOrInsert("\u00e9cho");

        Map<String, Optional<Integer>> expected = new LinkedHashMap<>();
        for (String s : SPELLINGS) expected.put(s, direct(connectionManager, s));

        for (String s : SPELLINGS) {
            idManagerStrCaseInsensitive.clearCache();
            assertEquals(expected.get(s), idManagerStrCaseInsensitive.getIDOpt(s, false), "cold " + s);
        }
        idManagerStrCaseInsensitive.clearCache();
        for (int round = 0; round < 2; round++) {
            for (String s : SPELLINGS) {
                assertEquals(expected.get(s), idManagerStrCaseInsensitive.getIDOpt(s, false), "warm " + s);
            }
        }
        idManagerStrCaseInsensitive.clearCache();
        List<String> reversed = new ArrayList<>(SPELLINGS);
        Collections.reverse(reversed);
        for (String s : reversed) {
            assertEquals(expected.get(s), idManagerStrCaseInsensitive.getIDOpt(s, false), "reverse " + s);
        }
    }

    @DatabaseTest
    public void lookupKeepsStoredSpelling(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);
        idManagerStrCaseInsensitive.getIDOrInsert("Echo");
        idManagerStrCaseInsensitive.clearCache();
        int id = idManagerStrCaseInsensitive.getIDOpt("ECHO", false).orElseThrow();
        assertEquals(Optional.of("Echo"), idManagerStrCaseInsensitive.getValueOpt(id));
    }

    @DatabaseTest
    public void getIDAndValueIgnoresCase(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);
        int uid = idManagerStrCaseInsensitive.getIDOrInsert("bob");
        idManagerStrCaseInsensitive.clearCache();
        var found = idManagerStrCaseInsensitive.getIDAndValue("BOB").orElseThrow();
        assertEquals(uid, found.id());
        assertEquals("bob", found.value());
    }

    @DatabaseTest
    public void getAllIgnoresCase(ConnectionManager connectionManager) throws SQLException, BusyException {
        setup(connectionManager);
        int uid = idManagerStrCaseInsensitive.getIDOrInsert("Echo");
        idManagerStrCaseInsensitive.clearCache();
        Map<String, Integer> ids = idManagerStrCaseInsensitive.getAll(List.of("ECHO", "missing"));
        assertEquals(Set.of("ECHO", "missing"), ids.keySet());
        assertEquals(uid, ids.get("ECHO"));
        assertNull(ids.get("missing"));
    }

    private static String checkTable(ConnectionManager connectionManager, String table) throws SQLException, BusyException {
    assertFalse(connectionManager.tableExists(table));
    return table;
    }

}
