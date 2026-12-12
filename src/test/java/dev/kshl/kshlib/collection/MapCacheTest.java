package dev.kshl.kshlib.collection;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class MapCacheTest {
    private static final long TTL_MS = 40;

    /**
     * Real-time cache — used only to test the background scheduler.
     */
    private MapCache<String, Integer> cache;

    /**
     * Fake-clock cache — used for all TTL logic tests, zero sleeps.
     */
    private MapCache<String, Integer> cacheManual;
    private long currentTimeMillis;

    @BeforeEach
    void setUp() {
        currentTimeMillis = 10_000L; // arbitrary non-zero start
        cache = new MapCache<>(Duration.ofMillis(TTL_MS));
        cacheManual = new MapCache<>(TTL_MS, TimeUnit.MILLISECONDS) {
            @Override
            long currentTimeMillis() {
                return currentTimeMillis;
            }
        };
    }

    @AfterEach
    void tearDown() {
        cache.shutdown();
        cacheManual.shutdown();
    }

    private void advance(long millis) {
        currentTimeMillis += millis;
    }

    // ── Construction contracts ──────────────────────────────────────────

    @Test
    void all_three_constructors_produce_equivalent_caches() {
        var fromDuration = new MapCache<String, Integer>(Duration.ofMillis(50));
        var fromMillis = new MapCache<String, Integer>(50L);
        var fromUnit = new MapCache<String, Integer>(50, TimeUnit.MILLISECONDS);

        for (var c : List.of(fromDuration, fromMillis, fromUnit)) {
            c.put("k", 1);
            assertEquals(1, c.get("k"));
            c.shutdown();
        }
    }

    @Test
    void rejects_null_duration() {
        assertThrows(NullPointerException.class, () -> new MapCache<>(null));
    }

    @Test
    void rejects_zero_ttl() {
        assertThrows(IllegalArgumentException.class, () -> new MapCache<>(Duration.ZERO));
    }

    @Test
    void rejects_negative_ttl() {
        assertThrows(IllegalArgumentException.class, () -> new MapCache<>(Duration.ofMillis(-1)));
    }

    @Test
    void rejects_ttl_over_one_week() {
        assertThrows(IllegalArgumentException.class, () -> new MapCache<>(Duration.ofDays(7).plusMillis(1)));
    }

    // ── Core map behaviour ─────────────────────────────────────────────

    @Test
    void starts_empty() {
        assertTrue(cacheManual.isEmpty());
        assertEquals(0, cacheManual.size());
    }

    @Test
    void put_makes_entry_retrievable_and_returns_previous() {
        assertNull(cacheManual.put("a", 1), "first put should return null");
        assertEquals(1, cacheManual.get("a"));
        assertEquals(1, cacheManual.put("a", 2), "second put should return old value");
        assertEquals(2, cacheManual.get("a"));
        assertEquals(1, cacheManual.size(), "overwrite should not increase size");
    }

    @Test
    void get_for_absent_key_returns_null() {
        assertNull(cacheManual.get("missing"));
    }

    @Test
    void containsKey_and_containsValue_reflect_contents() {
        cacheManual.put("a", 1);
        assertTrue(cacheManual.containsKey("a"));
        assertFalse(cacheManual.containsKey("b"));
        assertTrue(cacheManual.containsValue(1));
        assertFalse(cacheManual.containsValue(99));
    }

    @Test
    void remove_returns_value_and_entry_disappears() {
        cacheManual.put("a", 1);
        assertEquals(1, cacheManual.remove("a"));
        assertFalse(cacheManual.containsKey("a", false));
        assertEquals(0, cacheManual.size());
    }

    @Test
    void remove_absent_key_returns_null() {
        assertNull(cacheManual.remove("nope"));
    }

    @Test
    void clear_removes_everything() {
        cacheManual.putAll(Map.of("a", 1, "b", 2));
        cacheManual.clear();
        assertTrue(cacheManual.isEmpty());
        assertNull(cacheManual.get("a", false));
        assertNull(cacheManual.get("b", false));
    }

    @Test
    void putAll_inserts_every_entry() {
        cacheManual.putAll(Map.of("a", 1, "b", 2, "c", 3));
        assertEquals(3, cacheManual.size());
        assertEquals(2, cacheManual.get("b"));
    }

    // ── computeIfAbsent ────────────────────────────────────────────────

    @Test
    void computeIfAbsent_invokes_factory_once_then_reuses() {
        AtomicInteger calls = new AtomicInteger();
        cacheManual.computeIfAbsent("x", k -> {
            calls.incrementAndGet();
            return 42;
        });
        cacheManual.computeIfAbsent("x", k -> {
            calls.incrementAndGet();
            return 99;
        });

        assertEquals(1, calls.get(), "factory should only be called once");
        assertEquals(42, cacheManual.get("x"));
    }

    @Test
    void computeIfAbsent_null_return_does_not_insert() {
        assertNull(cacheManual.computeIfAbsent("y", k -> null));
        assertFalse(cacheManual.containsKey("y", false));
        assertEquals(0, cacheManual.size());
    }

    // ── Views are safe snapshots ───────────────────────────────────────

    @Test
    void entrySet_is_unmodifiable_snapshot() {
        cacheManual.put("a", 1);
        var snapshot = cacheManual.entrySet();

        assertThrows(UnsupportedOperationException.class, snapshot::clear);

        cacheManual.put("b", 2);
        assertEquals(1, snapshot.size(), "snapshot must not reflect later mutations");
    }

    @Test
    void keySet_and_values_are_unmodifiable() {
        cacheManual.put("a", 1);
        assertThrows(UnsupportedOperationException.class, () -> cacheManual.keySet().add("x"));
        assertThrows(UnsupportedOperationException.class, () -> cacheManual.values().add(9));
    }

    // ── TTL expiration ─────────────────────────────────────────────────

    @Test
    void untouched_entry_expires_after_ttl() {
        cacheManual.put("a", 1);
        advance(TTL_MS + 1);
        cacheManual.cleanup();
        assertNull(cacheManual.get("a", false));
        assertEquals(0, cacheManual.size());
    }

    @Test
    void entry_survives_just_before_ttl() {
        cacheManual.put("a", 1);
        advance(TTL_MS);
        cacheManual.cleanup();
        assertNotNull(cacheManual.get("a", false), "entry should survive at exactly TTL (not past it)");
    }

    @Test
    void multiple_entries_expire_independently() {
        cacheManual.put("early", 1);
        advance(TTL_MS / 2);
        cacheManual.put("late", 2);

        advance(TTL_MS / 2 + 1);
        cacheManual.cleanup();

        assertNull(cacheManual.get("early", false), "older entry should have expired");
        assertNotNull(cacheManual.get("late", false), "newer entry should still be alive");
    }

    // ── Touch extends life (each test uses an untouched control) ───────

    @Test
    void get_touch_extends_life_vs_untouched_control() {
        cacheManual.put("touched", 1);
        cacheManual.put("control", 2);

        advance(TTL_MS / 2);
        cacheManual.get("touched");          // default touch=true
        cacheManual.get("control", false);   // explicit no touch

        advance(TTL_MS / 2 + 1);
        cacheManual.cleanup();

        assertNotNull(cacheManual.get("touched", false), "touched entry should survive past original TTL");
        assertNull(cacheManual.get("control", false), "untouched control should have expired");
    }

    @Test
    void containsKey_touch_extends_life_vs_untouched_control() {
        cacheManual.put("touched", 1);
        cacheManual.put("control", 2);

        advance(TTL_MS / 2);
        cacheManual.containsKey("touched");         // default touch=true
        cacheManual.containsKey("control", false);  // no touch

        advance(TTL_MS / 2 + 1);
        cacheManual.cleanup();

        assertNotNull(cacheManual.get("touched", false), "containsKey touch should extend life");
        assertNull(cacheManual.get("control", false), "untouched control should have expired");
    }

    @Test
    void computeIfAbsent_touch_extends_life_vs_untouched_control() {
        cacheManual.put("touched", 1);
        cacheManual.put("control", 2);

        advance(TTL_MS / 2);
        cacheManual.computeIfAbsent("touched", k -> 0);
        // control gets no interaction

        advance(TTL_MS / 2 + 1);
        cacheManual.cleanup();

        assertNotNull(cacheManual.get("touched", false), "computeIfAbsent should extend life");
        assertNull(cacheManual.get("control", false), "untouched control should have expired");
    }

    @Test
    void put_overwrite_resets_ttl_vs_untouched_control() {
        cacheManual.put("reput", 1);
        cacheManual.put("control", 2);

        advance(TTL_MS / 2);
        cacheManual.put("reput", 10);
        // control gets no interaction

        advance(TTL_MS / 2 + 1);
        cacheManual.cleanup();

        assertEquals(10, cacheManual.get("reput", false), "overwritten entry should survive with new value");
        assertNull(cacheManual.get("control", false), "untouched control should have expired");
    }

    @Test
    void touch_extends_life_repeatedly() {
        cacheManual.put("a", 1);

        // Touch at TTL/2, then again at TTL, then again at 3*TTL/2
        for (int i = 0; i < 3; i++) {
            advance(TTL_MS / 2);
            cacheManual.get("a"); // touch
        }
        // Now at 3*TTL/2 since last touch. Entry should still be alive.
        advance(TTL_MS / 2);
        cacheManual.cleanup();
        assertNotNull(cacheManual.get("a", false), "repeatedly touched entry should survive well past original TTL");

        // But if we stop touching, it should die after one more TTL
        advance(TTL_MS + 1);
        cacheManual.cleanup();
        assertNull(cacheManual.get("a", false), "entry should expire once touches stop");
    }

    @Test
    void noTouch_get_does_not_extend_life() {
        cacheManual.put("a", 1);

        advance(TTL_MS / 2);
        assertEquals(1, cacheManual.get("a", false)); // no touch

        advance(TTL_MS / 2 + 1);
        cacheManual.cleanup();

        assertNull(cacheManual.get("a", false), "get with touch=false should not extend life");
    }

    // ── Cleanup drives remove() correctly ──────────────────────────────

    @Test
    void cleanup_expiration_triggers_doRemove_with_correct_arguments() {
        record Event(Object key, Integer value) {
        }
        List<Event> removed = new ArrayList<>();

        var hooked = new MapCache<String, Integer>(TTL_MS, TimeUnit.MILLISECONDS) {
            @Override
            long currentTimeMillis() {
                return currentTimeMillis;
            }

            @Override
            protected void doRemove(Object key, Integer value) {
                removed.add(new Event(key, value));
            }
        };

        hooked.put("a", 1);
        hooked.put("b", 2);
        advance(TTL_MS + 1);
        hooked.cleanup();
        hooked.shutdown();

        var keys = removed.stream().map(Event::key).sorted().toList();
        var vals = removed.stream().map(Event::value).sorted().toList();
        assertEquals(List.of("a", "b"), keys);
        assertEquals(List.of(1, 2), vals);
    }

    @Test
    void cleanup_is_noop_when_nothing_expired() {
        cacheManual.put("a", 1);
        advance(TTL_MS - 1);
        cacheManual.cleanup();
        assertEquals(1, cacheManual.size());
        assertEquals(1, cacheManual.get("a", false));
    }

    // ── Background scheduler actually fires ────────────────────────────

    @Test
    void entries_expire_automatically_without_manual_cleanup() throws InterruptedException {
        // This is the ONE test that uses real time and real scheduling.
        cache.put("a", 1);

        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TTL_MS * 5);
        while (cache.containsKey("a", false)) {
            if (System.nanoTime() > deadline) {
                fail("entry was not automatically cleaned up within 5x TTL — " +
                        "background scheduler may not be running");
            }
            Thread.sleep(2);
        }
    }

    // ── Subclass hooks receive correct arguments ───────────────────────

    @Test
    void doPut_receives_key_newValue_and_oldValue() {
        record PutEvent(String key, int value, Integer oldValue) {
        }
        List<PutEvent> events = new ArrayList<>();

        var hooked = new MapCache<String, Integer>(Duration.ofMillis(TTL_MS)) {
            @Override
            long currentTimeMillis() {
                return currentTimeMillis;
            }

            @Override
            protected void doPut(String key, Integer value, Integer oldValue) {
                events.add(new PutEvent(key, value, oldValue));
            }
        };

        hooked.put("a", 1);
        hooked.put("a", 2);
        hooked.shutdown();

        assertEquals(new PutEvent("a", 1, null), events.get(0), "first put: oldValue should be null");
        assertEquals(new PutEvent("a", 2, 1), events.get(1), "second put: oldValue should be previous value");
    }

    @Test
    void doRemove_receives_key_and_value_including_null_for_absent() {
        record Event(Object key, Integer value) {
        }
        List<Event> events = new ArrayList<>();

        var hooked = new MapCache<String, Integer>(Duration.ofMillis(TTL_MS)) {
            @Override
            long currentTimeMillis() {
                return currentTimeMillis;
            }

            @Override
            protected void doRemove(Object key, Integer value) {
                events.add(new Event(key, value));
            }
        };

        hooked.put("a", 1);
        hooked.remove("a");
        hooked.remove("absent");
        hooked.shutdown();

        assertEquals(new Event("a", 1), events.get(0));
        assertEquals(new Event("absent", null), events.get(1));
    }

    @Test
    void doClear_called_every_time() {
        AtomicInteger count = new AtomicInteger();
        var hooked = new MapCache<String, Integer>(Duration.ofMillis(TTL_MS)) {
            @Override
            long currentTimeMillis() {
                return currentTimeMillis;
            }

            @Override
            protected void doClear() {
                count.incrementAndGet();
            }
        };

        hooked.clear();
        hooked.put("a", 1);
        hooked.clear();
        hooked.shutdown();

        assertEquals(2, count.get());
    }

    // ── removeIf variants ──────────────────────────────────────────────

    @Test
    void removeIf_filters_by_key_and_value() {
        cacheManual.put("a", 1);
        cacheManual.put("b", 2);
        cacheManual.put("c", 3);
        cacheManual.removeIf((k, v) -> v >= 2);
        assertEquals(Map.of("a", 1), Map.copyOf(cacheManual));
    }

    @Test
    void removeIfKey_filters_by_key() {
        cacheManual.put("keep", 1);
        cacheManual.put("drop", 2);
        cacheManual.removeIfKey(k -> k.equals("drop"));
        assertTrue(cacheManual.containsKey("keep", false));
        assertFalse(cacheManual.containsKey("drop", false));
    }

    @Test
    void removeIfValues_filters_by_value() {
        cacheManual.put("a", 10);
        cacheManual.put("b", 20);
        cacheManual.removeIfValues(v -> v == 10);
        assertFalse(cacheManual.containsKey("a", false));
        assertTrue(cacheManual.containsKey("b", false));
    }

    // ── shutdown ────────────────────────────────────────────────────────

    @Test
    void shutdown_is_idempotent() {
        cache.shutdown();
        cache.shutdown();
    }

    @Test
    void cache_unusable_after_shutdown() throws InterruptedException {
        // Uses real-time cache: after shutdown the scheduler is dead,
        // so entries must linger past TTL without manual cleanup.
        cache.put("a", 1);
        cache.shutdown();

        assertThrows(IllegalStateException.class, () -> assertEquals(1, cache.get("a")));
        assertThrows(IllegalStateException.class, () -> cache.put("b", 2));
    }

    // ── Concurrent access ──────────────────────────────────────────────

    @Test
    void concurrent_puts_gets_removes_do_not_corrupt_state() throws InterruptedException {
        int threadCount = 6;
        int opsPerThread = 150;
        var latch = new CountDownLatch(threadCount);
        var errors = new CopyOnWriteArrayList<Throwable>();

        for (int t = 0; t < threadCount; t++) {
            final int tid = t;
            new Thread(() -> {
                try {
                    for (int i = 0; i < opsPerThread; i++) {
                        String key = "t" + tid + "-" + (i % 10);
                        cacheManual.put(key, i);
                        cacheManual.get(key);
                        cacheManual.containsKey(key);
                        int finalI = i;
                        cacheManual.computeIfAbsent(key, k -> finalI);
                        if (i % 5 == 0) cacheManual.remove(key);
                    }
                } catch (Throwable e) {
                    errors.add(e);
                } finally {
                    latch.countDown();
                }
            }).start();
        }

        assertTrue(latch.await(5, TimeUnit.SECONDS));
        assertTrue(errors.isEmpty(), "no exceptions expected, got: " + errors);
        assertEquals(cacheManual.entrySet().size(), cacheManual.size());
    }

    @Test
    public void testNullValue() {
        cacheManual.put("a", null);
        assertTrue(cacheManual.containsKey("a"));
        assertNull(cacheManual.get("a"));
    }

    @Test
    public void testNullKey() {
        cacheManual.put(null, 1);
        assertTrue(cacheManual.containsKey(null));
        assertTrue(cacheManual.containsValue(1));
        assertEquals(1, cacheManual.get(null));
    }
}