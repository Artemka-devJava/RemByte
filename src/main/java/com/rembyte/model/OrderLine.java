package com.rembyte.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.persistence.*;

import java.math.BigDecimal;

/**
 * Строка заказа — одна позиция (услуга или разовая работа).
 * <p>
 * Хранит снимок названия и цену на момент добавления, поэтому переименование
 * или удаление услуги в справочнике не меняет историю заказов. Ссылка на
 * {@link RepairService} остаётся справочной и может быть пустой (разовая позиция).
 */
@JsonIgnoreProperties({"hibernateLazyInitializer", "handler", "order"})
@Entity
@Table(name = "order_lines", indexes = @Index(name = "idx_order_lines_part_item", columnList = "part_item_id"))
public class OrderLine {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "order_id", nullable = false)
    @JsonIgnore
    private Order order;

    /**
     * Справочная услуга. null — разовая позиция, живущая только в этом заказе.
     * LAZY — тянется явным {@code @EntityGraph} в OrderRepository (заказ +
     * позиции + услуги одним запросом), а не втихую по одной услуге на строку,
     * как было с FetchType.EAGER.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "service_id")
    private RepairService service;

    /**
     * Деталь со склада «Комплектующие», поставленная в ремонт этой строкой.
     * null — обычная услуга/работа. Наружу — partItemId/partCost.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "part_item_id")
    @JsonIgnore
    private PartItem partItem;

    /** id детали из JSON формы (сервис превращает его в связь). */
    @Transient
    @JsonIgnore
    private Long partItemIdInput;

    /** Снимок названия на момент добавления. */
    @Column(nullable = false)
    private String name;

    @Column(nullable = false, precision = Money.PRECISION, scale = Money.SCALE)
    private BigDecimal unitPrice = Money.ZERO;

    @Column(nullable = false)
    private Integer quantity = 1;

    @Column(nullable = false)
    private Integer sortOrder = 0;

    public OrderLine() {}

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Order getOrder() { return order; }
    public void setOrder(Order order) { this.order = order; }

    public RepairService getService() { return service; }
    public void setService(RepairService service) { this.service = service; }

    public String getName() { return name; }
    public void setName(String name) { this.name = name; }

    public BigDecimal getUnitPrice() { return unitPrice; }
    public void setUnitPrice(BigDecimal unitPrice) { this.unitPrice = Money.nz(unitPrice); }

    public Integer getQuantity() { return quantity; }
    public void setQuantity(Integer quantity) {
        this.quantity = (quantity == null || quantity < 1) ? 1 : quantity;
    }

    public Integer getSortOrder() { return sortOrder; }
    public void setSortOrder(Integer sortOrder) { this.sortOrder = sortOrder == null ? 0 : sortOrder; }

    public PartItem getPartItem() { return partItem; }
    public void setPartItem(PartItem partItem) { this.partItem = partItem; }

    @JsonProperty("partItemId")
    public Long getPartItemId() { return partItem != null ? partItem.getId() : partItemIdInput; }
    @JsonProperty("partItemId")
    public void setPartItemId(Long id) { this.partItemIdInput = id; }

    /** Себестоимость детали в строке (закупочная цена × количество), иначе 0. */
    @Transient
    @JsonProperty("partCost")
    public BigDecimal getPartCost() {
        if (partItem == null) return Money.ZERO;
        int qty = quantity == null ? 1 : quantity;
        return Money.nz(partItem.getPurchasePrice()).multiply(BigDecimal.valueOf(qty));
    }

    /** Удобно для фронтенда: id связанной услуги без раскрытия всего объекта. */
    @JsonProperty("serviceId")
    public Long getServiceId() { return service != null ? service.getId() : null; }

    @Transient
    @JsonProperty("lineTotal")
    public BigDecimal getLineTotal() {
        int qty = quantity == null ? 1 : quantity;
        return Money.nz(unitPrice).multiply(BigDecimal.valueOf(qty));
    }
}
