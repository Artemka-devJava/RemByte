package com.rembyte.service;

import com.rembyte.model.CompanySettings;
import com.rembyte.model.Money;
import com.rembyte.model.Order;
import com.rembyte.model.OrderStatus;
import com.rembyte.repository.OrderRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Deque;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Публичная проверка статуса ремонта: клиент вводит номер заказа и последние
 * 4 цифры телефона — без входа в систему.
 * <p>
 * Безопасность: на неверный номер и неверный телефон — один и тот же ответ
 * (нельзя перебором узнать, какие заказы существуют); неудачные попытки с
 * одного IP ограничены; наружу — только статус, срок, суммы и гарантия
 * (без имени клиента, заметок, себестоимости и мастера).
 */
@Service
public class PublicOrderStatusService {

    public static final String NOT_FOUND = "Заказ не найден или телефон не совпадает";

    private static final Map<String, String> HINTS = Map.of(
            "NEW", "Заказ принят, скоро возьмём в работу.",
            "IN_PROGRESS", "Мастер работает над вашим устройством.",
            "WAITING_FOR_PARTS", "Ждём поступления деталей для ремонта.",
            "READY", "Ремонт завершён — можно забирать!",
            "COMPLETED", "Заказ выдан. Спасибо, что выбрали нас!",
            "CANCELLED", "Заказ отменён.");

    private final OrderRepository orderRepository;
    private final CompanySettingsService companySettings;
    private final int maxFailures;
    private final Duration window;
    private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();

    public PublicOrderStatusService(OrderRepository orderRepository,
                                    CompanySettingsService companySettings,
                                    @Value("${fixbyte.public-status.max-failures:10}") int maxFailures,
                                    @Value("${fixbyte.public-status.window-minutes:15}") int windowMinutes) {
        this.orderRepository = orderRepository;
        this.companySettings = companySettings;
        this.maxFailures = maxFailures;
        this.window = Duration.ofMinutes(windowMinutes);
    }

    public record Company(String name, String phone, String address) {}

    public record StatusView(
            String orderNumber,
            String status,
            String statusLabel,
            String statusHint,
            String device,
            LocalDateTime createdAt,
            LocalDate dueDate,
            LocalDateTime completedAt,
            BigDecimal total,
            BigDecimal paid,
            BigDecimal balance,
            LocalDate warrantyUntil,
            boolean warrantyActive,
            Company company
    ) {}

    /** Слишком много неудачных попыток с этого адреса. */
    public static class TooManyAttemptsException extends RuntimeException {
        public TooManyAttemptsException() {
            super("Слишком много попыток. Попробуйте через несколько минут.");
        }
    }

    @Transactional(readOnly = true)
    public Optional<StatusView> lookup(String number, String phone, String clientKey) {
        if (isBlocked(clientKey)) throw new TooManyAttemptsException();

        Optional<Order> found = findOrder(number).filter(o -> phoneMatches(o, phone));
        if (found.isEmpty()) {
            recordFailure(clientKey);
            return Optional.empty();
        }
        return found.map(this::toView);
    }

    private Optional<Order> findOrder(String raw) {
        if (raw == null) return Optional.empty();
        String number = raw.trim();
        if (number.isEmpty() || number.length() > 64) return Optional.empty();
        Optional<Order> exact = orderRepository.findByOrderNumber(number);
        if (exact.isPresent()) return exact;
        // Номер вводят как угодно: «ФБ 123», «фб-123», «123».
        String digits = number.replaceAll("\\D", "");
        if (digits.isEmpty()) return Optional.empty();
        return orderRepository.findByOrderNumber("ФБ-" + digits);
    }

    /** Совпадают последние 4 цифры телефона (формат ввода не важен: +7/8, скобки, пробелы). */
    static boolean phoneMatches(Order order, String phoneInput) {
        if (order.getClient() == null || order.getClient().getPhone() == null || phoneInput == null) return false;
        String given = phoneInput.replaceAll("\\D", "");
        String stored = order.getClient().getPhone().replaceAll("\\D", "");
        if (given.length() < 4 || stored.length() < 4) return false;
        return stored.endsWith(given.substring(given.length() - 4));
    }

    private StatusView toView(Order o) {
        CompanySettings c = companySettings.current();
        String device = o.getDevice() != null ? o.getDevice().getLabel() : shorten(o.getDeviceDescription());
        return new StatusView(
                o.getOrderNumber(),
                o.getStatus(),
                OrderStatus.labelOf(o.getStatus()),
                HINTS.getOrDefault(o.getStatus(), ""),
                device,
                o.getCreatedAt(),
                o.getDueDate(),
                o.getCompletedAt(),
                Money.nz(o.getTotalPrice()),
                Money.nz(o.getPaidAmount()),
                o.getBalance(),
                o.getWarrantyUntil(),
                o.isWarrantyActive(),
                new Company(c.getName(), c.getPhone(), c.getAddress()));
    }

    private static String shorten(String s) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim();
        return t.length() > 120 ? t.substring(0, 117) + "…" : t;
    }

    // ── ограничение перебора ──

    boolean isBlocked(String key) {
        Deque<Instant> q = failures.get(key);
        if (q == null) return false;
        prune(q);
        return q.size() >= maxFailures;
    }

    private void recordFailure(String key) {
        Deque<Instant> q = failures.computeIfAbsent(key, k -> new ConcurrentLinkedDeque<>());
        q.addLast(Instant.now());
        prune(q);
        if (failures.size() > 10_000) {
            failures.entrySet().removeIf(e -> { prune(e.getValue()); return e.getValue().isEmpty(); });
        }
    }

    private void prune(Deque<Instant> q) {
        Instant limit = Instant.now().minus(window);
        while (true) {
            Instant head = q.peekFirst();
            if (head == null || !head.isBefore(limit)) break;
            q.pollFirst();
        }
    }
}
