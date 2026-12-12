package dev.kshl.kshlib.collection;

import javax.annotation.Nonnull;
import java.time.Duration;
import java.util.AbstractSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedList;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

public class TimeoutSet<E> extends AbstractSet<E> {
    private final ReentrantLock lock = new ReentrantLock();

    private final long ttlMillis;
    private final Map<E, Long> timeLastAdded;
    private final LinkedList<Node<E>> removeQueue = new LinkedList<>();

    public TimeoutSet(Duration ttl) {
        this(new HashMap<>(), ttl);
    }

    TimeoutSet(Map<E, Long> timeLastAdded, Duration ttl) {
        this.timeLastAdded = timeLastAdded;
        this.ttlMillis = ttl.toMillis();
    }

    @Override
    public boolean add(E e) {
        return lock(() -> {
            long now = currentTimeMillis();
            boolean isNew = timeLastAdded.put(e, now) == null;
            removeQueue.add(new Node<>(e, now));
            return isNew;
        });
    }

    @Override
    public boolean remove(Object o) {
        return lock(() -> timeLastAdded.remove(o) != null);
    }

    @Override
    public void clear() {
        lock(() -> {
            timeLastAdded.clear();
            removeQueue.clear();
        });
    }

    @Override
    @Nonnull
    public Iterator<E> iterator() {
        //noinspection Java9CollectionFactory - null safety
        return lock(() -> Collections.unmodifiableSet(new HashSet<>(timeLastAdded.keySet())).iterator());
    }

    @Override
    public int size() {
        return lock(timeLastAdded::size);
    }

    @Override
    public boolean contains(Object o) {
        //noinspection SuspiciousMethodCalls
        return lock(() -> timeLastAdded.containsKey(o));
    }

    public Long getRemainingTTL(E e) {
        return lock(() -> {
            Long timeAdded = timeLastAdded.get(e);
            if (timeAdded == null) return null;
            return Math.max(0, ttlMillis - (currentTimeMillis() - timeAdded));
        });
    }

    private record Node<E>(E element, long timestamp) {
    }

    protected <T> T lock(Supplier<T> supplier) {
        lock.lock();
        try {
            purge();
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    protected void lock(Runnable runnable) {
        lock(() -> {
            runnable.run();
            return null;
        });
    }

    long currentTimeMillis() {
        return System.currentTimeMillis();
    }

    private void purge() {
        long now = currentTimeMillis();
        while (!removeQueue.isEmpty()) {
            var node = removeQueue.peek();
            if (now - node.timestamp() <= ttlMillis) return;
            removeQueue.remove();

            Long lastAdded = timeLastAdded.get(node.element());
            if (lastAdded != null && node.timestamp() >= lastAdded) {
                timeLastAdded.remove(node.element());
            }
        }
    }
}
