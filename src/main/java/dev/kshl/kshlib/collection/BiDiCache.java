package dev.kshl.kshlib.collection;

import lombok.AllArgsConstructor;
import lombok.Getter;

import javax.annotation.Nullable;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

public class BiDiCache<K, V> extends MapCache<K, V> {
    private final Map<V, K> reverse = new HashMap<>();

    public BiDiCache(long timeToLive, TimeUnit timeUnit) {
        super(timeToLive, timeUnit);
    }

    public BiDiCache(long timeToLiveMillis) {
        super(timeToLiveMillis);
    }

    public BiDiCache(Duration timeToLive) {
        super(timeToLive);
    }

    @Override
    protected void doClear() {
        reverse.clear();
    }

    @Override
    public boolean containsValue(Object value) {
        try {
            //noinspection unchecked
            return lock.readGet(() -> reverse.containsKey(adaptValueForReverse((V) value)));
        } catch (ClassCastException e) {
            return false;
        }
    }

    public K getKey(V value) {
        return lock.readGet(() -> {
            var key = reverse.get(adaptValueForReverse(value));
            get(key); // Touch
            return key;
        });
    }

    public Optional<Entry<K, V>> getBothFromValue(V value) {
        return lock.readGet(() -> {
            K key = getKey(value);
            if (key == null) return Optional.empty();
            V valueActual = get(key);
            if (valueActual == null) return Optional.empty();
            return Optional.of(new Entry<>(key, valueActual));
        });
    }

    @Override
    protected void doPut(K key, V value, V oldValue) {
        if (key != null) doRemove(key, adaptValueForReverse(oldValue));
        if (value == null) return;
        K previousKey = reverse.put(adaptValueForReverse(value), key);
        if (previousKey != null && !previousKey.equals(key)) {
            forward.remove(previousKey);
        }
    }

    @Override
    protected void doRemove(Object key, V value) {
        reverse.remove(adaptValueForReverse(value));
    }

    @Nullable
    protected V adaptValueForReverse(@Nullable V value) {
        return value;
    }

    @Getter
    @AllArgsConstructor
    public static class Entry<K, V> implements Map.Entry<K, V> {
        private final K key;
        private V value;

        public V setValue(V value) {
            V oldValue = this.value;
            this.value = value;
            return oldValue;
        }
    }
}
