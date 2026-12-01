package com.rembyte.model;

import java.util.EnumSet;
import java.util.Set;

public enum OrderStatus {
    NEW("Новый"),
    IN_PROGRESS("В работе"),
    WAITING_FOR_PARTS("Ожидание деталей"),
    READY("Готов"),
    COMPLETED("Завершен"),
    CANCELLED("Отменен");

    public final String label;

    OrderStatus(String label) {
        this.label = label;
    }

    /** Заказ ещё в работе (не готов и не закрыт) — для просрочки срока готовности. */
    public static final Set<OrderStatus> ACTIVE = EnumSet.of(NEW, IN_PROGRESS, WAITING_FOR_PARTS);

    public static boolean isActive(String status) {
        if (status == null) return true; // новый заказ без статуса
        try {
            return ACTIVE.contains(valueOf(status));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /** Подпись статуса для людей; неизвестный код возвращается как есть. */
    public static String labelOf(String status) {
        if (status == null) return NEW.label;
        try {
            return valueOf(status).label;
        } catch (IllegalArgumentException e) {
            return status;
        }
    }

    public static boolean isKnown(String status) {
        if (status == null) return false;
        try {
            valueOf(status);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
