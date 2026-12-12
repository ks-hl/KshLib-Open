package dev.kshl.kshlib.exceptions;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class BusyExceptionTest {
    @Test
    public void constructor_smallStack_formatsFrames() {
        StackTraceElement[] stack = {new StackTraceElement("a.B", "c", "B.java", 7), new StackTraceElement("d.E", "f", "E.java", 9)};
        String message = new BusyException(stack, 5, System.currentTimeMillis()).getMessage();
        assertTrue(message.startsWith("Resource busy, currently held by Thread #5, held for "), message);
        assertTrue(message.endsWith("ms\n\n    at a.B.c(B.java:7)\n    at d.E.f(E.java:9)\n==== End held by ====\n"), message);
    }

    @Test
    public void constructor_stackOverLimit_truncatesTo50() {
        StackTraceElement[] stack = new StackTraceElement[51];
        for (int i = 0; i < stack.length; i++) {
            stack[i] = new StackTraceElement("a.B", "m" + i, "B.java", i);
        }
        String message = new BusyException(stack, 1, System.currentTimeMillis()).getMessage();
        assertTrue(message.contains("\n    [1 more lines]"));
        assertEquals(50, message.split("\n    at ", -1).length - 1);
    }

    @Test
    public void constructor_nullStackNoThread_saysNone() {
        String message = new BusyException(null, -1, System.currentTimeMillis()).getMessage();
        assertTrue(message.startsWith("Resource busy, currently held by none, held for "), message);
        assertTrue(message.endsWith("ms"), message);
    }
}
