package com.rembyte.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Стартовый бюджет модуля «Комплектующие» — одна строка настроек.
 * Текущий баланс не хранится: он всегда пересчитывается как
 * startingAmount − сумма закупок + сумма продаж (см. PartsService.getStatistics).
 */
@JsonIgnoreProperties(value = {"hibernateLazyInitializer", "handler"}, ignoreUnknown = true)
@Entity
@Table(name = "parts_budget")
public class PartsBudget {

    @Id
    private Long id = 1L;

    @Column(nullable = false, precision = Money.PRECISION, scale = Money.SCALE)
    private BigDecimal startingAmount = Money.ZERO;

    @Column(nullable = false)
    private LocalDateTime updatedAt = LocalDateTime.now();

    public PartsBudget() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public BigDecimal getStartingAmount() { return startingAmount; }
    public void setStartingAmount(BigDecimal startingAmount) { this.startingAmount = Money.nz(startingAmount); }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
