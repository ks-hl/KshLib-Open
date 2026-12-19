package dev.kshl.kshlib.sql;

import dev.kshl.kshlib.exceptions.BusyException;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SettingManagerTest {
    @DatabaseTest
    public void testSQLSettingsInteger(ConnectionManager connectionManager) throws SQLException, BusyException {
        SettingManager.Int settingManager = new SettingManager.Int(connectionManager, "setting_manager_int", false, -1);
        connectionManager.execute(settingManager::init, 3000L);

        assertEquals(-1, settingManager.get(1));

        settingManager.set(2, 3);
        assertEquals(-1, settingManager.get(1));
        assertEquals(3, settingManager.get(2));

        settingManager.inc(2);
        assertEquals(4, settingManager.get(2));

        settingManager.dec(2);
        assertEquals(3, settingManager.get(2));

        settingManager.add(2, -2);
        assertEquals(1, settingManager.get(2));

        assertThrows(IllegalArgumentException.class, () -> settingManager.set(1, 1, 0));
        assertThrows(IllegalArgumentException.class, () -> settingManager.set(1, -1, 0));
    }

    @DatabaseTest
    public void testSQLSettingsIntegerMultiple(ConnectionManager connectionManager) throws SQLException, BusyException {
        SettingManager.Int settingManager = new SettingManager.Int(connectionManager, "setting_manager_int_multi", true, null);
        connectionManager.execute(settingManager::init, 3000L);

        assertNull(settingManager.get(1, 1));

        settingManager.set(2, 1, 3);
        settingManager.set(2, 2, 4);
        settingManager.set(3, 2, 5);

        assertNull(settingManager.get(1, 1));
        assertNull(settingManager.get(3, 1));
        assertEquals(3, settingManager.get(2, 1));
        assertEquals(4, settingManager.get(2, 2));
        assertEquals(5, settingManager.get(3, 2));

        settingManager.inc(2, 1);
        assertEquals(4, settingManager.get(2, 1));

        settingManager.dec(2, 1);
        assertEquals(3, settingManager.get(2, 1));

        settingManager.add(2, 1, -2);
        assertEquals(1, settingManager.get(2, 1));

        assertThrows(IllegalArgumentException.class, () -> settingManager.set(1, 0, 0));

        var all = settingManager.getAll(List.of(1, 2, 3), List.of(1, 2));
        System.out.println(all);

        assertEquals(3, all.size());
        assertTrue(all.containsKey(1));
        assertTrue(all.containsKey(2));
        assertTrue(all.containsKey(3));
        for (Map<Integer, Integer> value : all.values()) {
            assertEquals(2, value.size());
            assertTrue(value.containsKey(1));
            assertTrue(value.containsKey(2));
        }

        assertEquals(1, all.get(2).get(1));
        assertEquals(4, all.get(2).get(2));

        assertEquals(5, all.get(3).get(2));
    }

    @DatabaseTest
    public void testSQLSettingsBoolean(ConnectionManager connectionManager) throws SQLException, BusyException {
        SettingManager.Bool settingManager = new SettingManager.Bool(connectionManager, "setting_manager_int", false, false);
        connectionManager.execute(settingManager::init, 3000L);

        assertFalse(settingManager.get(1));
        assertTrue(settingManager.toggle(1));
        assertFalse(settingManager.toggle(1));

        settingManager.set(1, true);
        settingManager.set(1, true);
        assertTrue(settingManager.get(1));

        SettingManager.Bool settingManagerTrueDef = new SettingManager.Bool(connectionManager, "setting_manager_int", false, true);
        connectionManager.execute(settingManagerTrueDef::init, 3000L);

        assertTrue(settingManagerTrueDef.get(1));
        assertFalse(settingManagerTrueDef.toggle(1));
        assertTrue(settingManagerTrueDef.get(2));
        assertTrue(settingManagerTrueDef.toggle(1));
    }

    @DatabaseTest
    public void setOverwritesStoredRow(ConnectionManager connectionManager) throws SQLException, BusyException {
        SettingManager.Int settingManager = new SettingManager.Int(connectionManager, "setting_manager_upsert", false, -1);
        connectionManager.execute(settingManager::init, 3000L);

        settingManager.set(5, 10);
        settingManager.set(5, 11);

        List<Integer> values = connectionManager.query("SELECT value FROM setting_manager_upsert WHERE uid=5", rs -> {
            List<Integer> out = new ArrayList<>();
            while (rs.next()) {
                out.add(rs.getInt(1));
            }
            return out;
        }, 3000L);
        assertEquals(List.of(11), values);
    }

    @DatabaseTest
    public void testMigration(ConnectionManager sql) throws SQLException, BusyException {
        String table = "setting_migration";
        sql.execute("CREATE TABLE " + table + " (uid INTEGER PRIMARY KEY, value INT)", 3000L);
        sql.execute("INSERT INTO " + table + " (uid, value) VALUES (?,?)", 3000L, 1, 2);
        sql.execute("INSERT INTO " + table + " (uid, value) VALUES (?,?)", 3000L, 3, 4);

        SettingManager.Int settingManager = new SettingManager.Int(sql, table, false, 0);
        sql.execute(settingManager::init, 3000L);

        assertEquals(2, settingManager.get(1));
        assertEquals(4, settingManager.get(3));
    }
}
