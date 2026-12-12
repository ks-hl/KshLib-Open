package dev.kshl.kshlib.concurrent;

import dev.kshl.kshlib.exceptions.BusyException;

import javax.annotation.Nullable;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.Supplier;

@SuppressWarnings("UnusedReturnValue")
public class FunctionalConcurrentReadWriteLock {
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock(true);
    @Nullable
    private final Runnable runBeforeLock;

    public FunctionalConcurrentReadWriteLock() {
        this(null);
    }

    public FunctionalConcurrentReadWriteLock(@Nullable Runnable runBeforeLock) {
        this.runBeforeLock = runBeforeLock;
    }

    public void read(Runnable runnable) {
        readGet(() -> {
            runnable.run();
            return null;
        });
    }

    public void write(Runnable runnable) {
        writeGet(() -> {
            runnable.run();
            return null;
        });
    }

    public <T> T readGet(Supplier<T> supplier) {
        return lockGet(lock.readLock(), supplier);
    }

    public <T> T writeGet(Supplier<T> supplier) {
        assertNoReadHold();
        return lockGet(lock.writeLock(), supplier);
    }

    public void tryRead(Runnable runnable, Duration timeout) throws BusyException {
        tryReadGet(() -> {
            runnable.run();
            return null;
        }, timeout);
    }

    public void tryWrite(Runnable runnable, Duration timeout) throws BusyException {
        tryWriteGet(() -> {
            runnable.run();
            return null;
        }, timeout);
    }

    public <T> T tryReadGet(Supplier<T> supplier, Duration timeout) throws BusyException {
        return tryLockGet(lock.readLock(), supplier, timeout);
    }

    public <T> T tryWriteGet(Supplier<T> supplier, Duration timeout) throws BusyException {
        assertNoReadHold();
        return tryLockGet(lock.writeLock(), supplier, timeout);
    }

    private void assertNoReadHold() {
        if (lock.getReadHoldCount() > 0) {
            throw new IllegalStateException("Cannot obtain write lock while holding a read lock");
        }
    }

    private static long toMillisAssertPositive(Duration duration) {
        long millis = duration.toMillis();
        if (millis <= 0) throw new IllegalArgumentException("Duration must be positive");
        return millis;
    }

    private <T> T lockGet(Lock lock, Supplier<T> supplier) {
        if (runBeforeLock != null) runBeforeLock.run();
        lock.lock();
        try {
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }

    private <T> T tryLockGet(Lock lock, Supplier<T> supplier, Duration timeout) throws BusyException {
        if (runBeforeLock != null) runBeforeLock.run();
        try {
            if (!lock.tryLock(toMillisAssertPositive(timeout), TimeUnit.MILLISECONDS)) throw new BusyException();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new BusyException();
        }
        try {
            return supplier.get();
        } finally {
            lock.unlock();
        }
    }
}
