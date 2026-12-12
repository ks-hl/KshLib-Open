package dev.kshl.kshlib.collection;

import javax.annotation.Nullable;
import java.time.Duration;

/**
 * A BiDiCache with String values whose reverse lookup ignores the case of ASCII letters only, matching SQLite's lower().
 */
public class BiDiCacheString<L> extends BiDiCache<L, String> {
    public BiDiCacheString(Duration timeToLive) {
        super(timeToLive);
    }

    @Nullable
    @Override
    protected String adaptValueForReverse(@Nullable String value) {
        if (value == null) return null;
        char[] chars = null;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                if (chars == null) chars = value.toCharArray();
                chars[i] = (char) (c + 32);
            }
        }
        return chars == null ? value : new String(chars);
    }
}
