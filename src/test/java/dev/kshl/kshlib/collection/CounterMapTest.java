package dev.kshl.kshlib.collection;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

public class CounterMapTest {
    @Test
    public void test() {
        CounterMap<String> map = new CounterMap<>();

        map.increment("a");
        map.increment("a");
        map.increment("b");

        assertEquals(2, map.get("a"));
        assertEquals(1, map.get("b"));
        assertNull(map.get("c"));
    }
}
