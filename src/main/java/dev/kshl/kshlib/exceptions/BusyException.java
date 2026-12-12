package dev.kshl.kshlib.exceptions;

import javax.annotation.Nullable;

public class BusyException extends Exception {
    public BusyException(@Nullable StackTraceElement[] stack, long threadID, long heldSince) {
        this("Resource busy, currently held by " + (threadID < 0 ? "none" : ("Thread #" + threadID)) + ", held for " + (System.currentTimeMillis() - heldSince) + "ms" + //
                (stack != null ? ("\n" + formatStack(stack, 50) + "\n==== End held by ====\n") : ""));
    }

    private static String formatStack(StackTraceElement[] stack, int lineLimit) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lineLimit && i < stack.length; i++) {
            StackTraceElement element = stack[i];
            sb.append("\n").append(String.format("    at %s.%s(%s:%s)", element.getClassName(), element.getMethodName(), element.getFileName(), element.getLineNumber()));
        }
        if (lineLimit < stack.length) {
            sb.append("\n    [").append(stack.length - lineLimit).append(" more lines]");
        }
        return sb.toString();
    }

    public BusyException() {
        this("Resource busy.");
    }

    public BusyException(String message) {
        super(message);
    }
}
