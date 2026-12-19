package dev.kshl.kshlib.collection;

import dev.kshl.kshlib.concurrent.FunctionalConcurrentReadWriteLock;
import lombok.AllArgsConstructor;
import lombok.Getter;

import javax.annotation.Nonnull;
import javax.annotation.OverridingMethodsMustInvokeSuper;
import java.time.Duration;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;

public class MapCache<K, V> implements Map<K, V> {
    private static final AtomicInteger cleanupThreadId = new AtomicInteger(0);
    private static final ScheduledExecutorService executor = Executors.newScheduledThreadPool(3, r -> {
        Thread t = new Thread(r, "KshLib-MapCache-Cleaner-" + cleanupThreadId.getAndIncrement());
        t.setDaemon(true);
        return t;
    });

    protected final long timeToLive;
    final HashMap<K, ValueRecord<V>> forward = new HashMap<>();

    protected final FunctionalConcurrentReadWriteLock lock;

    private final ScheduledFuture<?> cleanupFuture;

    public MapCache(long timeToLive, TimeUnit timeUnit) {
        this(Duration.of(timeToLive, timeUnit.toChronoUnit()));
    }

    public MapCache(Duration timeToLive) {
        this(Objects.requireNonNull(timeToLive, "timeUnit must not be null").toMillis());
    }

    MapCache(long timeToLiveMillis) {
        this.timeToLive = timeToLiveMillis;

        if (this.timeToLive <= 0) throw new IllegalArgumentException("timeToLive must be greater than 0");
        if (this.timeToLive > TimeUnit.DAYS.toMillis(7))
            throw new IllegalArgumentException("timeToLive must be less than 1 week");

        long interval = timeToLiveMillis * 100_000;
        this.cleanupFuture = executor.scheduleAtFixedRate(this::cleanup, interval, interval, TimeUnit.NANOSECONDS);
        this.lock = new FunctionalConcurrentReadWriteLock(this::checkNotClosed);
    }

    @Override
    @OverridingMethodsMustInvokeSuper
    public final void clear() {
        lock.write(() -> {
            forward.clear();
            doClear();
        });
    }

    protected void doClear() {
    }

    @Override
    public final int size() {
        return lock.readGet(forward::size);
    }

    @Override
    public final boolean containsKey(Object key) {
        return containsKey(key, true);
    }

    public final boolean containsKey(Object key, boolean touch) {
        return lock.readGet(() -> {
            if (touch) {
                //noinspection SuspiciousMethodCalls
                ValueRecord<V> record = forward.get(key);
                if (record == null) return false;
                record.lastTouch().set(currentTimeMillis());
                return true;
            } else {
                //noinspection SuspiciousMethodCalls
                return forward.containsKey(key);
            }
        });
    }

    @Override
    public boolean containsValue(Object value) {
        return lock.readGet(() -> {
            for (ValueRecord<V> other : forward.values()) {
                if (Objects.equals(other.value(), value)) return true;
            }
            return false;
        });
    }

    @Override
    public final V get(Object key) {
        return get(key, true);
    }

    public final V get(Object key, boolean touch) {
        //noinspection SuspiciousMethodCalls
        return lock.readGet(() -> getValue(forward.get(key), touch));
    }

    @Override
    public final V put(K key, V value) {
        return lock.writeGet(() -> {
            var oldRecord = forward.put(key, new ValueRecord<>(value, new AtomicLong(currentTimeMillis())));
            var oldValue = getValue(oldRecord, false);
            doPut(key, value, oldValue);
            return oldValue;
        });
    }

    protected void doPut(K key, V value, V oldValue) {
    }


    @Override
    @OverridingMethodsMustInvokeSuper
    public V remove(Object key) {
        return lock.writeGet(() -> {
            var value = getValue(forward.remove(key), false);
            doRemove(key, value);
            return value;
        });
    }

    protected void doRemove(Object key, V value) {
    }

    @Override
    @OverridingMethodsMustInvokeSuper
    public void putAll(@Nonnull Map<? extends K, ? extends V> m) {
        lock.write(() -> {
            for (Map.Entry<? extends K, ? extends V> entry : m.entrySet()) {
                put(entry.getKey(), entry.getValue());
            }
        });
    }

    public Set<Map.Entry<K, V>> entrySetCopy() {
        return lock.readGet(() -> forward.entrySet().stream().map(e -> new Entry<>(e.getKey(), getValue(e.getValue(), false))).collect(Collectors.toSet()));
    }

    @Override
    public final @Nonnull Set<Map.Entry<K, V>> entrySet() {
        return Collections.unmodifiableSet(entrySetCopy());
    }

    @Override
    public final @Nonnull Set<K> keySet() {
        throw new UnsupportedOperationException();
    }

    @Override
    public final @Nonnull Collection<V> values() {
        throw new UnsupportedOperationException();
    }

    final void cleanup() {
        lock.write(() -> {
            final long currentTime = currentTimeMillis();

            Set<Object> toRemove = new HashSet<>();
            for (Map.Entry<K, ValueRecord<V>> entry : forward.entrySet()) {
                if (currentTime - entry.getValue().lastTouch().get() > timeToLive) {
                    toRemove.add(entry.getKey());
                }
            }
            toRemove.forEach(this::remove);
        });
    }

    @Override
    public final boolean isEmpty() {
        return lock.readGet(forward::isEmpty);
    }

    public void shutdown() {
        cleanupFuture.cancel(false);
    }

    private void checkNotClosed() {
        if (cleanupFuture.isCancelled()) throw new IllegalStateException("MapCache is closed");
    }

    public void removeIf(BiPredicate<K, V> filter) {
        lock.write(() -> forward.entrySet().removeIf(e -> filter.test(e.getKey(), getValue(e.getValue(), false))));
    }

    public void removeIfKey(Predicate<K> filter) {
        removeIf((k, v) -> filter.test(k));
    }

    public void removeIfValues(Predicate<V> filter) {
        removeIf((k, v) -> filter.test(v));
    }

    long currentTimeMillis() {
        return System.currentTimeMillis();
    }

    @Override
    public void replaceAll(BiFunction<? super K, ? super V, ? extends V> function) {
        throw new UnsupportedOperationException();
    }

    @Override
    public V putIfAbsent(K key, V value) {
        return lock.writeGet(() -> Map.super.putIfAbsent(key, value));
    }

    @Override
    public boolean remove(Object key, Object value) {
        return lock.writeGet(() -> Map.super.remove(key, value));
    }

    @Override
    public boolean replace(K key, V oldValue, V newValue) {
        return lock.writeGet(() -> Map.super.replace(key, oldValue, newValue));
    }

    @Override
    public V replace(K key, V value) {
        return lock.writeGet(() -> Map.super.replace(key, value));
    }

    @Override
    public final V computeIfAbsent(K key, @Nonnull Function<? super K, ? extends V> mappingFunction) {
        V value = lock.readGet(() -> get(key)); // read done first to avoid needing to acquire write lock
        if (value != null) return value;
        return lock.writeGet(() -> Map.super.computeIfAbsent(key, mappingFunction));
    }

    @Override
    public V computeIfPresent(K key, @Nonnull BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
        return lock.writeGet(() -> Map.super.computeIfPresent(key, remappingFunction));
    }

    @Override
    public V compute(K key, @Nonnull BiFunction<? super K, ? super V, ? extends V> remappingFunction) {
        return lock.writeGet(() -> Map.super.compute(key, remappingFunction));
    }

    @Override
    public V merge(K key, @Nonnull V value, @Nonnull BiFunction<? super V, ? super V, ? extends V> remappingFunction) {
        return lock.writeGet(() -> Map.super.merge(key, value, remappingFunction));
    }

    private record ValueRecord<V>(V value, AtomicLong lastTouch) {
    }

    @AllArgsConstructor
    @Getter
    private static class Entry<K, V> implements Map.Entry<K, V> {
        private final K key;
        private V value;

        @Override
        public V setValue(V value) {
            V oldValue = this.value;
            this.value = value;
            return oldValue;
        }
    }

    private V getValue(ValueRecord<V> record, boolean touch) {
        if (record == null) return null;
        if (touch) record.lastTouch().set(currentTimeMillis());
        return record.value();
    }
}
