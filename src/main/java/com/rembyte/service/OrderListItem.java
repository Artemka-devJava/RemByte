package com.rembyte.service;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.rembyte.model.Money;
import com.rembyte.model.OrderStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Строка списка заказов (/api/orders/page, выгрузка CSV, дашборд). Не тянет
 * {@code lines} — список их не показывает (см. orders.js), полный заказ
 * подгружается отдельно при открытии карточки через /api/orders/{id}.
 */
public record OrderListItem(
        Long id,
        String orderNumber,
        Long clientId,
        String clientName,
        String status,
        String deviceDescription,
        BigDecimal totalPrice,
        BigDecimal paidAmount,
        BigDecimal materialCost,
        LocalDateTime createdAt,
        LocalDate dueDate,
        Long assigneeId,
        String assigneeName,
        String clientPhone
) {
    /** Остаток к оплате (не меньше нуля). */
    @JsonProperty("balance")
    public BigDecimal balance() {
        return Money.nonNegative(Money.nz(totalPrice).subtract(Money.nz(paidAmount)));
    }

    /** Срок готовности прошёл, а заказ ещё в работе. */
    @JsonProperty("overdue")
    public boolean overdue() {
        return dueDate != null && dueDate.isBefore(LocalDate.now()) && OrderStatus.isActive(status);
    }
}
