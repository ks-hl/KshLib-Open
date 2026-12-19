package dev.kshl.kshlib.sql;

/**
 * A row of an ID table: the numeric id and the value it stands for.
 */
public record IDValue<V>(int id, V value) {
}
