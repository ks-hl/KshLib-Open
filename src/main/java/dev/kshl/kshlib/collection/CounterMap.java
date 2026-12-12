package dev.kshl.kshlib.collection;

import java.util.HashMap;

public class CounterMap<K> extends HashMap<K, Long> {
    public synchronized void increment(K k) {
        add(k, 1);
    }

    public synchronized void decrement(K k) {
        add(k, -1);
    }

    public synchronized void add(K k, long add) {
        compute(k, (key, value) -> (value == null ? 0 : value) + add);
    }
}
