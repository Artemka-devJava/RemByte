package com.rembyte.model;

import jakarta.persistence.*;

import java.time.LocalDateTime;

/**
 * Запись в истории заказа: кто, когда и что изменил (статус, оплата, состав,
 * мастер, срок…). Только добавляется — не редактируется и не удаляется
 * (кроме удаления самого заказа).
 */
@Entity
@Table(name = "order_events", indexes = @Index(name = "idx_order_events_order", columnList = "order_id, created_at"))
public class OrderEvent {

    /** Категории событий — для иконок в интерфейсе и фильтров. */
    public enum Type { CREATED, EDITED, STATUS, PAYMENT, LINES, ATTACHMENT, PART, WARRANTY, DELETED }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_id", nullable = false)
    private Long orderId;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt = LocalDateTime.now();

    /** Логин пользователя; "system" — фоновые операции. */
    @Column(nullable = false, length = 100)
    private String username;

    /**
     * Строкой через конвертер, а не {@code @Enumerated}: иначе Hibernate создаёт
     * в MariaDB колонку ENUM('...'), и новое значение Type потом ломает вставку.
     */
    @Convert(converter = TypeConverter.class)
    @Column(nullable = false, length = 20)
    private Type type;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String message;

    public OrderEvent() {}

    public OrderEvent(Long orderId, String username, Type type, String message) {
        this.orderId = orderId;
        this.username = username;
        this.type = type;
        this.message = message;
    }

    public Long getId() { return id; }
    public Long getOrderId() { return orderId; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public String getUsername() { return username; }
    public Type getType() { return type; }
    public String getMessage() { return message; }

    @Converter
    public static class TypeConverter implements AttributeConverter<Type, String> {
        @Override
        public String convertToDatabaseColumn(Type t) {
            return t == null ? null : t.name();
        }

        @Override
        public Type convertToEntityAttribute(String s) {
            if (s == null) return null;
            try {
                return Type.valueOf(s);
            } catch (IllegalArgumentException e) {
                return Type.EDITED; // неизвестное значение из будущей версии — не роняем чтение
            }
        }
    }
}
