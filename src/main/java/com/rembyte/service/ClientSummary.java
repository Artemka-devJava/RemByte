package com.rembyte.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/** Финансовая и историческая сводка по клиенту для его карточки. */
public record ClientSummary(
        long ordersCount,
        BigDecimal revenue,
        BigDecimal debt,
        LocalDateTime lastOrderAt
) {}
