package dev.kshl.kshlib.sql;

import dev.kshl.kshlib.exceptions.BusyException;
import dev.kshl.kshlib.function.ConnectionConsumer;

import java.sql.SQLException;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SQLUsernameManagerTest {
    private SQLUsernameManager manager;

    /**
     * Helper to build a clean manager and init the table for each test.
     */
    private void setup(ConnectionManager connectionManager) throws SQLException, BusyException {
        assertFalse(connectionManager.tableExists("usernames"));
        manager = new SQLUsernameManager("usernames") {
            @Override
            void cache(Integer uid, String username) {
                // disable external caching side-effects for tests
                super.cache(uid, username);
            }
        };
        manager.sQL = connectionManager;
        connectionManager.execute((ConnectionConsumer) connection -> manager.init(connection, false), 3000L);
        manager.setInitialized();
    }

    // --- Basic initialization / empty state -------------------------------------------------------
    @DatabaseTest
    public void init_createsEmptyState(ConnectionManager cm) throws Exception {
        setup(cm);

        assertTrue(manager.getUsername(1).isEmpty());
        assertTrue(manager.getUID("nobody").isEmpty());
    }

    // --- Insert and retrieve (UID -> username) ---------------------------------------------------
    @DatabaseTest
    public void updateAndGetUsername(ConnectionManager cm) throws Exception {
        setup(cm);

        manager.updateUsername(1, "testuser");
        Optional<String> u = manager.getUsername(1);
        assertTrue(u.isPresent());
        assertEquals("testuser", u.get());
    }

    // --- Case-insensitive username lookup and (UID, username) pair -------------------------------
    @DatabaseTest
    public void getUIDAndUsername_caseInsensitive(ConnectionManager cm) throws Exception {
        setup(cm);

        manager.updateUsername(1, "testuser");
        Optional<IDValue<String>> p = manager.getUIDAndUsername("TESTUSER");
        assertTrue(p.isPresent());
        assertEquals(1, p.get().id());
        assertEquals("testuser", p.get().value());
    }

    // --- “Most recent UID wins” for the same username --------------------------------------------
    @DatabaseTest
    public void mostRecentUIDWinsForSameUsername(ConnectionManager cm) throws Exception {
        setup(cm);

        manager.updateUsername(1, "testuser");
        manager.updateUsername(2, "testuser");
        var uid = manager.getUID("testuser");
        assertTrue(uid.isPresent());
        assertEquals(2, uid.get().intValue());

        // Insert another, ensure it becomes most recent
        manager.updateUsername(4, "testuser");
        uid = manager.getUID("testuser");
        assertTrue(uid.isPresent());
        assertEquals(4, uid.get().intValue());
    }

    // --- Non-existent username returns empty ------------------------------------------------------
    @DatabaseTest
    public void getUID_nonExistent_returnsEmpty(ConnectionManager cm) throws Exception {
        setup(cm);

        assertTrue(manager.getUID("nonexistentuser").isEmpty());
    }

    // --- Case-insensitive insert & lookup for different users ------------------------------------
    @DatabaseTest
    public void caseInsensitiveLookup_differentUser(ConnectionManager cm) throws Exception {
        setup(cm);

        manager.updateUsername(3, "AnotherUser");
        var uid = manager.getUID("anotheruser");
        assertTrue(uid.isPresent());
        assertEquals(3, uid.get().intValue());
    }

    // --- Null / invalid argument handling ---------------------------------------------------------
    @DatabaseTest
    public void nullAndInvalidHandling(ConnectionManager cm) throws Exception {
        setup(cm);

        assertTrue(manager.getUsername(-1).isEmpty());
        assertTrue(manager.getUID(null).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> manager.updateUsername(0, "name"));
        assertThrows(NullPointerException.class, () -> manager.updateUsername(1, null));
    }

    // --- Username change: old username maps to latest UID & new username is reflected ------------
    @DatabaseTest
    public void usernameChangeOldAliasResolvesToLatestUID(ConnectionManager cm) throws Exception {
        setup(cm);

        manager.updateUsername(4, "testuser");
        manager.updateUsername(4, "newuser");

        // New name resolves to UID 4
        var uid = manager.getUID("newuser");
        assertTrue(uid.isPresent());
        assertEquals(4, uid.get().intValue());

        // Old alias should still resolve to the latest (UID 4) and latest username (“newuser”)
        var pair = manager.getUIDAndUsername("testuser").orElseThrow();
        assertEquals(4, pair.id());
        assertEquals("newuser", pair.value());

        // UID -> username path reflects the latest username
        var name = manager.getUsername(4).orElseThrow();
        assertEquals("newuser", name);
    }

    // --- Repeat history for a single UID ----------------------------------------------------------
    @DatabaseTest
    public void repeatHistoryForSingleUID(ConnectionManager cm) throws Exception {
        setup(cm);

        manager.updateUsername(1, "1");
        assertEquals("1", manager.getUsername(1).orElseThrow());
        manager.updateUsername(1, "2");
        assertEquals("2", manager.getUsername(1).orElseThrow());
        manager.updateUsername(1, "1");
        assertEquals("1", manager.getUsername(1).orElseThrow());
    }

    // --- Recent usernames lifecycle (extra coverage) ----------------------------------------------
    @DatabaseTest
    public void recentUsernames_mustBeInitialized_thenQueryable(ConnectionManager cm) throws Exception {
        setup(cm);

        // Not initialized -> methods should throw
        assertThrows(IllegalStateException.class, () -> manager.getRecentUsernamesStartingWith("t"));
        assertThrows(IllegalStateException.class, manager::getRecentUsernamesSize);

        // Seed some data
        manager.updateUsername(10, "Tom");
        manager.updateUsername(11, "tony");
        manager.updateUsername(12, "Alice");
        manager.updateUsername(13, "ALISON");
        manager.updateUsername(13, "ALISON2");

        // Populate and query
        cm.execute((ConnectionConsumer) connection -> manager.populateRecentUsernames(connection, 5000), 3000L);
        cm.query("SELECT * FROM usernames", rs -> {
            while (rs.next()) {
                System.out.println("Snowflake: " + rs.getLong("time") + ", Username: " + rs.getString("username"));
            }
        }, 3000L);
        assertEquals(4, manager.getRecentUsernamesSize());

        Set<String> tNames = manager.getRecentUsernamesStartingWith("to");
        assertTrue(tNames.contains("Tom"));
        assertTrue(tNames.contains("tony"));

        // Cannot populate twice
        assertThrows(IllegalStateException.class, () ->
                cm.execute((ConnectionConsumer) connection -> manager.populateRecentUsernames(connection, 5000), 3000L)
        );

        // Ensure replaced usernames are not in recent
        manager.updateUsername(10, "Tom2");
        assertFalse(manager.getRecentUsernamesStartingWith("to").contains("Tom"));
        assertTrue(manager.getRecentUsernamesStartingWith("to").contains("Tom2"));
        assertFalse(manager.getRecentUsernamesStartingWith("al").contains("ALISON"));
        assertTrue(manager.getRecentUsernamesStartingWith("al").contains("ALISON2"));
    }
}
