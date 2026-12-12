package dev.kshl.kshlib.sql;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

public class ConnectionManagerSanitizeTest {
    @Test
    public void sanitize_null_returnsNull() {
        assertNull(ConnectionManager.sanitize(null));
    }

    @Test
    public void sanitize_nonAscii_replacedWithInvertedQuestionMark() {
        assertEquals("ol¿ ¿¿", ConnectionManager.sanitize("olá 你好"));
    }

    @Test
    public void sanitize_plainAscii_unchanged() {
        assertEquals("plain ASCII ~", ConnectionManager.sanitize("plain ASCII ~"));
    }
}
