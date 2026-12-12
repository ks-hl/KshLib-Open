package dev.kshl.kshlib.sql;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

public class SQLIDManagerUUIDParseTest {
    private static final UUID EXPECTED = UUID.fromString("123e4567-e89b-12d3-a456-426614174000");

    @Test
    public void parseUUID_dashed_parses() {
        assertEquals(EXPECTED, SQLIDManager.parseUUID("123e4567-e89b-12d3-a456-426614174000"));
    }

    @Test
    public void parseUUID_undashed_parses() {
        assertEquals(EXPECTED, SQLIDManager.parseUUID("123e4567e89b12d3a456426614174000"));
    }

    @Test
    public void parseUUID_null_throws() {
        assertThrows(IllegalArgumentException.class, () -> SQLIDManager.parseUUID(null));
    }

    @Test
    public void parseUUID_malformed_throws() {
        assertThrows(IllegalArgumentException.class, () -> SQLIDManager.parseUUID("nope"));
    }
}
