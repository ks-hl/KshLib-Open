package dev.kshl.kshlib.collection;

import java.time.Duration;

public class MapCacheShutdownChild {
    public static void main(String[] args) {
        MapCache<String, Integer> cache = new MapCache<>(Duration.ofMinutes(1));
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                Thread.sleep(300);
                cache.put("a", 1);
                System.out.println("OK " + cache.get("a"));
            } catch (Throwable t) {
                System.out.println("FAIL " + t);
            }
            System.out.flush();
        }));
        System.out.println("STARTED");
    }
}
