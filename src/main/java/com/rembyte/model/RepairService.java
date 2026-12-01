package com.rembyte.model;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.*;

import java.math.BigDecimal;

@JsonIgnoreProperties({"hibernateLazyInitializer", "handler"})
@Entity
@Table(name = "services")
public class RepairService {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String name;

    @Column(columnDefinition = "TEXT")
    private String description;

    @Column(nullable = false, precision = Money.PRECISION, scale = Money.SCALE)
    private BigDecimal basePrice;

    @Column(nullable = false)
    private String category;

    private Boolean isActive = true;

    /**
     * Гарантия на работу, дней. Подставляется в заказ по умолчанию (берётся
     * максимум по услугам заказа). {@code null} — без гарантии.
     */
    @Column(name = "warranty_days")
    private Integer warrantyDays;

    public RepairService() {}
    public RepairService(String name, BigDecimal basePrice, String category) {
        this.name = name;
        this.basePrice = Money.scale(basePrice);
        this.category = category;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }

    public BigDecimal getBasePrice() { return basePrice; }
    public void setBasePrice(BigDecimal basePrice) { this.basePrice = Money.scale(basePrice); }

    public Integer getWarrantyDays() { return warrantyDays; }
    public void setWarrantyDays(Integer warrantyDays) {
        this.warrantyDays = warrantyDays == null || warrantyDays <= 0 ? null : warrantyDays;
    }

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    public Boolean getIsActive() { return isActive; }
    public void setIsActive(Boolean isActive) { this.isActive = isActive; }

    @Override
    public String toString() {
        return String.format("%s (%s₽)", name, basePrice == null ? "0" : basePrice.stripTrailingZeros().toPlainString());
    }
}

