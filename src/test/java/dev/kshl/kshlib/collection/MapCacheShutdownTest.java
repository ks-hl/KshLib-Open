package dev.kshl.kshlib.collection;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

public class MapCacheShutdownTest {
    @Test
    public void cacheStaysOpenDuringOwnersShutdownHook() throws Exception {
        Process p = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"),
                MapCacheShutdownChild.class.getName())
                .redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!p.waitFor(20, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            fail("child did not exit. Output: " + out);
        }
        assertEquals(0, p.exitValue(), out);
        assertTrue(out.contains("OK 1"), out);
        assertFalse(out.contains("MapCache is closed"), out);
        assertFalse(out.contains("FAIL"), out);
    }
}
