package dev.kshl.kshlib.sql;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a class as a DAO.
 *
 * <ul>
 *     <li>This class must extend {@link AbstractDAO}</li>
 *     <li>The class must have exactly one constructor with no parameters</li>
 * </ul>
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface DAO {
    String tableName();
}
