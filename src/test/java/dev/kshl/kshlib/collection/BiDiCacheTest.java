package dev.kshl.kshlib.collection;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class BiDiCacheTest {
    private static final long TTL_MS = 10;

    private BiDiCache<String, Integer> cache;
    private long currentTimeMillis;

    @BeforeEach
    void setUp() {
        currentTimeMillis = 0;
        cache = new BiDiCache<>(Duration.ofMillis(TTL_MS)) {
            @Override
            long currentTimeMillis() {
                return currentTimeMillis;
            }
        };
    }

    @AfterEach
    void tearDown() {
        cache.shutdown();
    }

    @Test
    public void testBasicFunctionality() {
        cache.put("a", 1);
        cache.put("b", 2);

        assertEquals(1, cache.get("a"));
        assertEquals("a", cache.getKey(1));

        assertEquals(2, cache.get("b"));
        assertEquals("b", cache.getKey(2));
    }

    @Test
    public void testTTL() {
        cache.put("a", 1);
        currentTimeMillis += TTL_MS + 1;
        cache.cleanup();
        assertNull(cache.get("a"));
        assertNull(cache.getKey(1));
    }

    @Test
    public void testValueReassignment_removesOldValueFromReverse() {
        cache.put("a", 1);
        cache.put("a", 2);

        assertEquals(2, cache.get("a"));
        assertEquals("a", cache.getKey(2));
        assertNull(cache.getKey(1));
    }

    @Test
    public void testValueMigration_removesOldKeyFromForward() {
        cache.put("a", 1);
        cache.put("b", 1);

        assertNull(cache.get("a"));
        assertEquals(1, cache.get("b"));
        assertEquals("b", cache.getKey(1));
        assertEquals(1, cache.size());
    }

    @Test
    public void testRemove_cleansUpReverse() {
        cache.put("a", 1);
        cache.remove("a");

        assertNull(cache.getKey(1));
        assertFalse(cache.containsValue(1));
    }

    @Test
    public void testClear_cleansUpReverse() {
        cache.put("a", 1);
        cache.put("b", 2);
        cache.clear();

        assertNull(cache.getKey(1));
        assertNull(cache.getKey(2));
        assertFalse(cache.containsValue(1));
    }

    @Test
    public void testContainsValue() {
        cache.put("a", 1);

        assertTrue(cache.containsValue(1));
        assertFalse(cache.containsValue(2));
    }

    @Test
    public void testGetKey_missing() {
        assertNull(cache.getKey(999));
    }

    @Test
    public void testGetKey_touchesEntry() {
        cache.put("a", 1);

        currentTimeMillis += TTL_MS / 2; // right at boundary, not past
        cache.cleanup();

        cache.getKey(1); // should refresh TTL

        currentTimeMillis += TTL_MS;
        cache.cleanup();

        assertEquals("a", cache.getKey(1));
        assertNotNull(cache.get("a"));
    }

    @Test
    public void testGetBothFromValue() {
        cache.put("a", 1);

        var result = cache.getBothFromValue(1);
        assertTrue(result.isPresent());
        assertEquals("a", result.get().getKey());
        assertEquals(1, result.get().getValue());
    }

    @Test
    public void testGetBothFromValue_missing() {
        assertTrue(cache.getBothFromValue(999).isEmpty());
    }

    @Test
    public void testTTL_reverseCleanedUp() {
        cache.put("a", 1);
        currentTimeMillis += TTL_MS + 1;
        cache.cleanup();

        assertFalse(cache.containsValue(1));
    }

    @Test
    public void testPutIfAbsent_maintainsReverse() {
        cache.putIfAbsent("a", 1);
        assertEquals("a", cache.getKey(1));

        cache.putIfAbsent("a", 2);
        assertEquals("a", cache.getKey(1));
        assertNull(cache.getKey(2));
    }

    @Test
    public void testMultipleValueMigrations() {
        cache.put("a", 1);
        cache.put("b", 1);
        cache.put("c", 1);

        assertNull(cache.get("a"));
        assertNull(cache.get("b"));
        assertEquals(1, cache.get("c"));
        assertEquals("c", cache.getKey(1));
        assertEquals(1, cache.size());
    }

    @Test
    public void testNullHandling() {
        cache.put("a", null);
        cache.put("b", null);
        cache.put(null, 1);
        cache.put(null, 2);
        assertTrue(cache.containsKey("a"));
        assertTrue(cache.containsKey("b"));
        assertTrue(cache.containsValue(1));
        assertTrue(cache.containsValue(2));
        assertNull(cache.getKey(null));
        assertNull(cache.getKey(1));
        assertNull(cache.getKey(1));
    }
}