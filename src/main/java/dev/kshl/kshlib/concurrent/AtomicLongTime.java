package dev.kshl.kshlib.concurrent;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;

public class AtomicLongTime {
    private final AtomicLong lastAction;
    private final long intervalMillis;

    public AtomicLongTime() {
        this(0, Duration.ZERO);
    }

    public AtomicLongTime(Duration interval) {
        this(0, interval);
    }

    public AtomicLongTime(long initialValue, Duration interval) {
        this.lastAction = new AtomicLong(initialValue);
        this.intervalMillis = interval.toMillis();

        if (intervalMillis < 0) throw new IllegalArgumentException("interval must not be negative");
    }

    /**
     * Atomically sets the value to the current time and returns true if the value was set.<br>
     * The interval set in the constructor is used. If no interval was set, an {@link IllegalArgumentException} is thrown.
     *
     * @return Whether to perform the action
     */
    public boolean doAction() {
        if (intervalMillis == 0) {
            throw new IllegalArgumentException("interval must not be zero (use doAction(Duration) instead of doAction()");
        }
        return doAction(intervalMillis);
    }

    /**
     * Atomically sets the value to the current time and returns true if the value was set.
     *
     * @param interval Overrides the interval set in the constructor
     * @return Whether to perform the action
     */
    public boolean doAction(Duration interval) {
        return doAction(interval.toMillis());
    }

    private boolean doAction(long intervalMillis) {
        long last = lastAction.get();
        long now = System.currentTimeMillis();
        if (now - last >= intervalMillis) {
            return lastAction.compareAndSet(last, now);
        }
        return false;
    }

    /**
     * Sets the last action time to the current time without checking any interval.
     */
    public void setLastActionNow() {
        lastAction.set(System.currentTimeMillis());
    }
}