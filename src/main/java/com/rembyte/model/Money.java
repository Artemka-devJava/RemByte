package com.rembyte.model;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Денежные суммы CRM: {@link BigDecimal} с двумя знаками после запятой.
 * <p>
 * До версии 2.1 суммы хранились в {@code double}, из-за чего накапливались
 * копеечные погрешности (0.1 + 0.2 ≠ 0.3). Колонки в БД — {@code DECIMAL(12,2)}.
 */
public final class Money {

    public static final int SCALE = 2;
    public static final int PRECISION = 12;
    public static final BigDecimal ZERO = BigDecimal.ZERO.setScale(SCALE);

    private Money() {}

    public static BigDecimal of(long v) {
        return BigDecimal.valueOf(v).setScale(SCALE, RoundingMode.HALF_UP);
    }

    /** Из литерала вроде {@code 3500.3}: через Double.toString, т.е. без «хвоста» двоичной дроби. */
    public static BigDecimal of(double v) {
        return BigDecimal.valueOf(v).setScale(SCALE, RoundingMode.HALF_UP);
    }

    public static BigDecimal of(String v) {
        return new BigDecimal(v).setScale(SCALE, RoundingMode.HALF_UP);
    }

    /** Привести к 2 знакам; {@code null} остаётся {@code null}. */
    public static BigDecimal scale(BigDecimal v) {
        return v == null ? null : v.setScale(SCALE, RoundingMode.HALF_UP);
    }

    /** {@code null} → 0.00, иначе значение с 2 знаками. */
    public static BigDecimal nz(BigDecimal v) {
        return v == null ? ZERO : v.setScale(SCALE, RoundingMode.HALF_UP);
    }

    /** {@code null} и отрицательные → 0.00. */
    public static BigDecimal nonNegative(BigDecimal v) {
        return v == null || v.signum() < 0 ? ZERO : v.setScale(SCALE, RoundingMode.HALF_UP);
    }

    public static boolean isPositive(BigDecimal v) {
        return v != null && v.signum() > 0;
    }

    public static boolean isNegative(BigDecimal v) {
        return v != null && v.signum() < 0;
    }

    /** Безопасное деление для средних значений (округление до копеек). */
    public static BigDecimal divide(BigDecimal sum, long count) {
        if (count <= 0) return ZERO;
        return nz(sum).divide(BigDecimal.valueOf(count), SCALE, RoundingMode.HALF_UP);
    }
}
