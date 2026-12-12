package dev.kshl.kshlib.collection;

import java.time.Duration;
import java.util.LinkedHashMap;

public class TimeoutLinkedSet<E> extends TimeoutSet<E> {

    public TimeoutLinkedSet(Duration ttl) {
        super(new LinkedHashMap<>(), ttl);
    }
}
