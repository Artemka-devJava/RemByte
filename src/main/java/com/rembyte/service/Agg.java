package com.rembyte.service;

import com.rembyte.model.Money;

import java.math.BigDecimal;
import java.util.List;

/**
 * Разбор результатов агрегатных JPQL-запросов: SUM по пустому набору даёт
 * {@code null}, а тип числа зависит от БД (Long/Integer/BigDecimal/Double).
 */
final class Agg {

    private Agg() {}

    /** Первая строка результата или массив null-ов нужной длины. */
    static Object[] row(List<Object[]> rows, int width) {
        if (rows == null || rows.isEmpty() || rows.get(0) == null) return new Object[width];
        return rows.get(0);
    }

    static long count(Object v) {
        return v instanceof Number n ? n.longValue() : 0L;
    }

    static BigDecimal money(Object v) {
        if (v == null) return Money.ZERO;
        if (v instanceof BigDecimal b) return Money.nz(b);
        if (v instanceof Number n) return Money.nz(new BigDecimal(n.toString()));
        return Money.ZERO;
    }
}
