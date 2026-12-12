package dev.kshl.kshlib.collection;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

public class BiDiCacheStringTest {
    private BiDiCacheString<Integer> cache;

    @BeforeEach
    void setUp() {
        cache = new BiDiCacheString<>(Duration.ofMillis(1)) {
            @Override
            long currentTimeMillis() {
                return 0;
            }
        };
    }

    @AfterEach
    void tearDown() {
        cache.shutdown();
    }

    @Test
    public void testCaseInsensitivity() {
        cache.put(1, "a");

        assertEquals(1, cache.getKey("a"));
        assertEquals(1, cache.getKey("A"));
    }

    @Test
    public void getKey_asciiCaseVariants_findKey() {
        cache.put(1, "Hello");

        assertEquals(1, cache.getKey("hello"));
        assertEquals(1, cache.getKey("HELLO"));
        assertEquals(1, cache.getKey("Hello"));
    }

    @Test
    public void put_accentedCaseVariants_keptApart() {
        cache.put(1, "\u00C9cho");
        cache.put(2, "\u00e9cho");

        assertEquals(1, cache.getKey("\u00C9cho"));
        assertEquals(2, cache.getKey("\u00e9cho"));
        assertEquals("\u00C9cho", cache.get(1));
        assertEquals("\u00e9cho", cache.get(2));
    }

    @Test
    public void getKey_asciiAfterAccent_stillFolds() {
        cache.put(1, "\u00C9CHO");

        assertEquals(1, cache.getKey("\u00C9cho"));
        assertNull(cache.getKey("\u00e9cho"));
    }

    @Test
    public void getKey_turkishDefaultLocale_foldsAsciiI() {
        Locale previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            cache.put(1, "TITLE");
            assertEquals(1, cache.getKey("title"));
        } finally {
            Locale.setDefault(previous);
        }
    }
}
