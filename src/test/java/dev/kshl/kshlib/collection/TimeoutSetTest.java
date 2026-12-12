package dev.kshl.kshlib.collection;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class TimeoutSetTest {

    /**
     * Subclass that allows manual control of the clock for deterministic testing.
     */
    static class TestableTimeoutSet<E> extends TimeoutSet<E> {
        private long now;

        TestableTimeoutSet(Duration ttl, long initialTime) {
            super(ttl);
            this.now = initialTime;
        }

        void advanceTime(long millis) {
            this.now += millis;
        }

        void setTime(long millis) {
            this.now = millis;
        }

        @Override
        long currentTimeMillis() {
            return now;
        }
    }

    private static final Duration TTL = Duration.ofSeconds(10);
    private TestableTimeoutSet<String> set;

    @BeforeEach
    void setUp() {
        set = new TestableTimeoutSet<>(TTL, 1000L);
    }

    // --- add / contains / size: basic behavior ---

    @Test
    void add_singleElement_isPresentAndSizeIsOne() {
        set.add("a");
        assertTrue(set.contains("a"));
        assertEquals(1, set.size());
    }

    @Test
    void add_duplicateElement_sizeRemainsOne() {
        set.add("a");
        set.add("a");
        assertEquals(1, set.size());
    }

    @Test
    void add_alwaysReturnsTrue_evenForDuplicates() {
        assertTrue(set.add("a"));
        assertFalse(set.add("a"));
    }

    @Test
    void contains_elementNotAdded_returnsFalse() {
        assertFalse(set.contains("missing"));
    }

    @Test
    void size_emptySet_returnsZero() {
        assertEquals(0, set.size());
    }

    // --- expiration ---

    /*
     * An element should be purged once the elapsed time since it was
     * added exceeds the TTL.
     */
    @Test
    void contains_afterTtlExpires_returnsFalse() {
        set.add("a");
        set.advanceTime(TTL.toMillis() + 1);
        assertFalse(set.contains("a"));
    }

    @Test
    void size_afterAllElementsExpire_returnsZero() {
        set.add("a");
        set.add("b");
        set.advanceTime(TTL.toMillis() + 1);
        assertEquals(0, set.size());
    }

    /*
     * An element that has not yet exceeded the TTL should still be present.
     */
    @Test
    void contains_beforeTtlExpires_returnsTrue() {
        set.add("a");
        set.advanceTime(TTL.toMillis() - 1);
        assertTrue(set.contains("a"));
    }

    /*
     * Boundary: at exactly TTL milliseconds elapsed the element should
     * still be present (expiration is strictly-greater-than).
     */
    @Test
    void contains_exactlyAtTtl_returnsTrue() {
        set.add("a");
        set.advanceTime(TTL.toMillis());
        assertTrue(set.contains("a"));
    }

    // --- re-adding resets the timeout ---

    /*
     * Re-adding an element should reset its expiration clock so that it
     * survives for a full TTL from the most recent add.
     */
    @Test
    void add_reAddBeforeExpiry_resetsTtl() {
        set.add("a");
        set.advanceTime(7_000); // 7s of 10s TTL elapsed
        set.add("a");           // reset; new expiry at 7000 + 10000 = 17000 from start
        set.advanceTime(7_000); // total 14s from start, only 7s from re-add
        assertTrue(set.contains("a"));
    }

    @Test
    void add_reAddBeforeExpiry_eventuallyExpiresFromNewTimestamp() {
        set.add("a");
        set.advanceTime(7_000);
        set.add("a");
        set.advanceTime(TTL.toMillis() + 1); // 10001ms after re-add
        assertFalse(set.contains("a"));
    }

    // --- partial expiration of multiple elements ---

    /*
     * Elements added at different times should expire independently.
     */
    @Test
    void size_partialExpiration_reflectsOnlyLiveElements() {
        set.add("early");
        set.advanceTime(5_000);
        set.add("late");

        // Advance so "early" expires but "late" does not
        set.advanceTime(5_001); // 10001ms after "early", 5001ms after "late"
        assertFalse(set.contains("early"));
        assertTrue(set.contains("late"));
        assertEquals(1, set.size());
    }

    @Test
    void contains_multipleElements_eachExpiresAtOwnTime() {
        set.add("a");
        set.advanceTime(3_000);
        set.add("b");
        set.advanceTime(3_000);
        set.add("c");

        // 6s after "a", 3s after "b", 0s after "c" -- all alive
        assertEquals(3, set.size());

        set.advanceTime(4_001); // 10001ms after "a", 7001 after "b", 4001 after "c"
        assertFalse(set.contains("a"));
        assertTrue(set.contains("b"));
        assertTrue(set.contains("c"));
        assertEquals(2, set.size());
    }

    // --- iterator ---

    @Test
    void iterator_emptySet_hasNoElements() {
        Iterator<String> it = set.iterator();
        assertFalse(it.hasNext());
    }

    @Test
    void iterator_returnsSnapshotOfLiveElements() {
        set.add("a");
        set.add("b");
        set.advanceTime(TTL.toMillis() + 1);
        set.add("c");

        List<String> elements = new ArrayList<>();
        set.iterator().forEachRemaining(elements::add);

        assertEquals(1, elements.size());
        assertTrue(elements.contains("c"));
    }

    /*
     * The iterator is backed by an unmodifiable snapshot, so remove()
     * should throw UnsupportedOperationException.
     */
    @Test
    void iterator_remove_throwsUnsupportedOperationException() {
        set.add("a");
        Iterator<String> it = set.iterator();
        it.next();
        assertThrows(UnsupportedOperationException.class, it::remove);
    }

    @Test
    void iterator_nextPastEnd_throwsNoSuchElementException() {
        set.add("a");
        Iterator<String> it = set.iterator();
        it.next();
        assertThrows(NoSuchElementException.class, it::next);
    }

    // --- interaction with AbstractSet inherited methods ---

    @Test
    void remove_existingElement_removesAndReturnsTrue() {
        set.add("a");
        assertTrue(set.remove("a"));
        assertFalse(set.contains("a"));
        assertFalse(set.remove("a"));
        assertEquals(0, set.size());
    }

    @Test
    void remove_nonExistingElement_returnsFalse() {
        assertFalse(set.remove("missing"));
    }

    /*
     * AbstractSet.isEmpty() delegates to size() == 0, which should
     * account for expiration.
     */
    @Test
    void isEmpty_afterExpiration_returnsTrue() {
        set.add("a");
        assertFalse(set.isEmpty());
        set.advanceTime(TTL.toMillis() + 1);
        assertTrue(set.isEmpty());
    }

    // --- zero-duration TTL ---

    @Test
    void add_zeroTtl_elementExpiresImmediatelyOnNextAccess() {
        TestableTimeoutSet<String> zeroSet = new TestableTimeoutSet<>(Duration.ZERO, 1000L);
        zeroSet.add("a");
        zeroSet.advanceTime(1); // any positive advancement
        assertFalse(zeroSet.contains("a"));
        assertEquals(0, zeroSet.size());
    }

    // --- large number of elements ---

    @Test
    void add_manyElements_allTrackedAndExpireCorrectly() {
        for (int i = 0; i < 1000; i++) {
            set.add("item-" + i);
        }
        assertEquals(1000, set.size());

        set.advanceTime(TTL.toMillis() + 1);
        assertEquals(0, set.size());
    }

    // --- null handling ---

    /*
     * HashMap supports null keys, so TimeoutSet should accept null
     * unless explicitly documented otherwise.
     */
    @Test
    void add_nullElement_isSupported() {
        set.add(null);
        assertTrue(set.contains(null));
        assertEquals(1, set.size());
    }

    @Test
    void contains_nullWhenEmpty_returnsFalse() {
        assertFalse(set.contains(null));
    }

    // --- forEach (inherited from AbstractCollection via AbstractSet) ---

    @Test
    void forEach_afterPartialExpiration_iteratesOnlyLiveElements() {
        set.add("alive");
        set.advanceTime(5_000);
        set.add("alsoAlive");
        set.advanceTime(5_001); // "alive" expired

        Set<String> visited = new java.util.HashSet<>();
        // forEach uses iterator() internally
        set.forEach(visited::add);

        assertEquals(1, visited.size());
        assertTrue(visited.contains("alsoAlive"));
    }

    // --- getRemainingTTL ---

    @Test
    void getRemainingTTL_elementNotPresent_returnsNull() {
        assertNull(set.getRemainingTTL("missing"));
    }

    @Test
    void getRemainingTTL_justAdded_returnsFullTtl() {
        set.add("a");
        assertEquals(TTL.toMillis(), set.getRemainingTTL("a"));
    }

    @Test
    void getRemainingTTL_partiallyElapsed_returnsRemainingTime() {
        set.add("a");
        set.advanceTime(3_000);
        assertEquals(7_000L, set.getRemainingTTL("a"));
    }

    /*
     * At exactly the TTL boundary the element has not yet expired,
     * so remaining should be 0 (clamped by Math.max).
     */
    @Test
    void getRemainingTTL_exactlyAtTtl_returnsZero() {
        set.add("a");
        set.advanceTime(TTL.toMillis());
        assertEquals(0L, set.getRemainingTTL("a"));
    }

    /*
     * Once past the TTL, purge() runs before the lookup,
     * so the element is gone and the result is null.
     */
    @Test
    void getRemainingTTL_afterExpiration_returnsNull() {
        set.add("a");
        set.advanceTime(TTL.toMillis() + 1);
        assertNull(set.getRemainingTTL("a"));
    }

    /*
     * Re-adding resets the clock; remaining TTL should reflect
     * the time since the most recent add.
     */
    @Test
    void getRemainingTTL_afterReAdd_reflectsResetTtl() {
        set.add("a");
        set.advanceTime(6_000);
        set.add("a"); // reset
        set.advanceTime(2_000);
        // 2s elapsed since re-add, so 8s remaining
        assertEquals(8_000L, set.getRemainingTTL("a"));
    }

    @Test
    void getRemainingTTL_removedElement_returnsNull() {
        set.add("a");
        set.remove("a");
        assertNull(set.getRemainingTTL("a"));
    }
}