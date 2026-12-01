package com.rembyte.service;

import com.rembyte.model.Money;
import com.rembyte.model.OrderEvent;
import com.rembyte.repository.OrderEventRepository;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * История изменений заказа: кто и когда менял статус, оплату, состав и т.д.
 * Пишется в той же транзакции, что и само изменение.
 */
@Service
@Transactional
public class OrderHistoryService {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private final OrderEventRepository repository;

    public OrderHistoryService(OrderEventRepository repository) {
        this.repository = repository;
    }

    public OrderEvent record(Long orderId, OrderEvent.Type type, String message) {
        if (orderId == null || message == null || message.isBlank()) return null;
        return repository.save(new OrderEvent(orderId, currentUsername(), type, message.trim()));
    }

    @Transactional(readOnly = true)
    public List<OrderEvent> forOrder(Long orderId) {
        return repository.findByOrderIdOrderByCreatedAtDescIdDesc(orderId);
    }

    public void deleteForOrder(Long orderId) {
        repository.deleteByOrderId(orderId);
    }

    /** Логин текущего пользователя; вне HTTP-запроса — "system". */
    public static String currentUsername() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(String.valueOf(auth.getPrincipal()))) {
            return "system";
        }
        return auth.getName();
    }

    // ── форматирование значений для сообщений ──

    static String money(BigDecimal v) {
        DecimalFormatSymbols sym = new DecimalFormatSymbols(Locale.forLanguageTag("ru"));
        sym.setGroupingSeparator(' ');
        DecimalFormat f = new DecimalFormat("#,##0.##", sym);
        return f.format(Money.nz(v)) + " ₽";
    }

    static String date(LocalDate d) {
        return d == null ? "не задан" : d.format(DATE);
    }

    static String text(String s) {
        if (s == null || s.isBlank()) return "—";
        String t = s.trim().replaceAll("\\s+", " ");
        return t.length() > 80 ? t.substring(0, 77) + "…" : t;
    }

    static boolean changed(Object a, Object b) {
        if (a instanceof BigDecimal x && b instanceof BigDecimal y) return x.compareTo(y) != 0;
        return !Objects.equals(a, b);
    }
}
