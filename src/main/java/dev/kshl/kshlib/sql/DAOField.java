package dev.kshl.kshlib.sql;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a field as a DAO.
 *
 * <ul>
 *     <li>This field's type must extend {@link AbstractDAO}</li>
 *     <li>The field should be initialized manually, prior to calling {@link ConnectionManager#init()}.</li>
 *     <li>As expected, this class' Constructors do not matter, unlike {@link DAO}</li>
 * </ul>
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
public @interface DAOField {
}
