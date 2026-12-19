package dev.kshl.kshlib.sql;

import dev.kshl.kshlib.exceptions.BusyException;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class OnConflictUpdateTest {
    private static final String TABLE = "on_conflict_update_test";
    private static final String INSERT = "INSERT INTO " + TABLE + " (a, b, v, w) VALUES (?,?,?,?) ";

    @DatabaseTest
    public void clauseText(ConnectionManager cm) {
        String clause = cm.onConflictUpdate(List.of("a", "b"), "v", "w");
        if (cm.isMySQL()) {
            assertEquals("ON DUPLICATE KEY UPDATE v = VALUES(v), w = VALUES(w)", clause);
        } else {
            assertEquals("ON CONFLICT(a, b) DO UPDATE SET v = excluded.v, w = excluded.w", clause);
        }
    }

    @DatabaseTest
    public void upsertInsertsThenUpdates(ConnectionManager cm) throws SQLException, BusyException {
        cm.execute("DROP TABLE IF EXISTS " + TABLE, 3000L);
        cm.execute("CREATE TABLE " + TABLE + " (a INTEGER, b INTEGER, v INTEGER, w INTEGER, UNIQUE(a,b))", 3000L);

        String vw = INSERT + cm.onConflictUpdate(List.of("a", "b"), "v", "w");
        String vOnly = INSERT + cm.onConflictUpdate(List.of("a", "b"), "v");

        cm.execute(vw, 3000L, 1, 1, 1, 1);
        assertEquals(List.of(List.of(1, 1, 1, 1)), rows(cm));

        cm.execute(vw, 3000L, 1, 1, 5, 6);
        assertEquals(List.of(List.of(1, 1, 5, 6)), rows(cm));

        cm.execute(vOnly, 3000L, 1, 1, 7, 8);
        assertEquals(List.of(List.of(1, 1, 7, 6)), rows(cm));

        cm.execute(vw, 3000L, 2, 1, 3, 3);
        assertEquals(List.of(List.of(1, 1, 7, 6), List.of(2, 1, 3, 3)), rows(cm));
    }

    @DatabaseTest
    public void rejectsBadInput(ConnectionManager cm) {
        assertThrows(IllegalArgumentException.class, () -> cm.onConflictUpdate(List.of(), "v"));
        IllegalArgumentException noUpdate = assertThrows(IllegalArgumentException.class, () -> cm.onConflictUpdate(List.of("a")));
        assertTrue(noUpdate.getMessage().contains("getInsertOrIgnore"));
        assertThrows(IllegalArgumentException.class, () -> cm.onConflictUpdate(List.of("a"), "v; DROP TABLE x"));
        assertThrows(IllegalArgumentException.class, () -> cm.onConflictUpdate(List.of("a b"), "v"));
    }

    private static List<List<Integer>> rows(ConnectionManager cm) throws SQLException, BusyException {
        return cm.query("SELECT a, b, v, w FROM " + TABLE + " ORDER BY a, b", rs -> {
            List<List<Integer>> out = new ArrayList<>();
            while (rs.next()) {
                out.add(List.of(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)));
            }
            return out;
        }, 3000L);
    }
}
