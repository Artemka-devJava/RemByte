package com.rembyte.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * Одна купленная деталь ПК (комплектующее), купленная на перепродажу.
 * Может продаваться отдельно или быть частью сборного {@link PartLot}.
 */
@JsonIgnoreProperties(value = {"hibernateLazyInitializer", "handler"}, ignoreUnknown = true)
@Entity
@Table(name = "part_items")
public class PartItem {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String title;

    private String category;
    private String source;

    @Column(nullable = false, precision = Money.PRECISION, scale = Money.SCALE)
    private BigDecimal purchasePrice = Money.ZERO;

    @Column(nullable = false)
    private LocalDateTime purchaseDate = LocalDateTime.now();

    @Column(precision = Money.PRECISION, scale = Money.SCALE)
    private BigDecimal salePrice;
    private LocalDateTime saleDate;

    /**
     * IN_STOCK — на складе; SOLD — продана (отдельно или в лоте);
     * USED — поставлена в ремонт по заказу клиента ({@link #usedOrderId}),
     * передана в заказ по себестоимости.
     */
    @Column(nullable = false, length = 20)
    private String status = "IN_STOCK";

    /** Заказ, в ремонт по которому ушла деталь (status = USED). */
    @Column(name = "used_order_id")
    private Long usedOrderId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "lot_id")
    @JsonIgnore
    private PartLot lot;

    @Column(columnDefinition = "TEXT")
    private String notes;

    /** URL первого фото детали (заполняется сервисом) — для превью в карточке списка. */
    @Transient
    private String previewUrl;

    @Column(nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    public PartItem() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }

    public BigDecimal getPurchasePrice() { return purchasePrice; }
    public void setPurchasePrice(BigDecimal purchasePrice) { this.purchasePrice = Money.nz(purchasePrice); }

    public LocalDateTime getPurchaseDate() { return purchaseDate; }
    public void setPurchaseDate(LocalDateTime purchaseDate) { this.purchaseDate = purchaseDate == null ? LocalDateTime.now() : purchaseDate; }

    public BigDecimal getSalePrice() { return salePrice; }
    public void setSalePrice(BigDecimal salePrice) { this.salePrice = Money.scale(salePrice); }

    public Long getUsedOrderId() { return usedOrderId; }
    public void setUsedOrderId(Long usedOrderId) { this.usedOrderId = usedOrderId; }

    public LocalDateTime getSaleDate() { return saleDate; }
    public void setSaleDate(LocalDateTime saleDate) { this.saleDate = saleDate; }

    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status == null || status.isBlank() ? "IN_STOCK" : status; }

    public PartLot getLot() { return lot; }
    public void setLot(PartLot lot) { this.lot = lot; }

    @Transient
    @JsonProperty("lotId")
    public Long getLotId() { return lot != null ? lot.getId() : null; }

    @Transient
    @JsonProperty("lotTitle")
    public String getLotTitle() { return lot != null ? lot.getTitle() : null; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    @JsonProperty("previewUrl")
    public String getPreviewUrl() { return previewUrl; }
    @JsonProperty("previewUrl")
    public void setPreviewUrl(String previewUrl) { this.previewUrl = previewUrl; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }

    /** Прибыль по этой детали: цена продажи минус цена закупки. null, пока не продана. */
    @Transient
    @JsonProperty("profit")
    public BigDecimal getProfit() {
        if (salePrice == null) return null;
        return Money.nz(salePrice).subtract(Money.nz(purchasePrice));
    }
}
