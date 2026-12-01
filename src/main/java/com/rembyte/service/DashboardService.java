package com.rembyte.service;

import com.rembyte.model.OrderStatus;
import com.rembyte.repository.ClientRepository;
import com.rembyte.repository.OrderRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Сводка для панели управления одним запросом. Раньше дашборд каждые 30 секунд
 * загружал ВСЕХ клиентов и ВСЕ заказы со строками и считал всё в браузере —
 * с ростом базы это главный источник тормозов. Теперь считает БД.
 */
@Service
@Transactional(readOnly = true)
public class DashboardService {

    private static final int LIST_LIMIT = 5;
    private static final int OVERDUE_LIMIT = 10;

    private final OrderRepository orderRepository;
    private final ClientRepository clientRepository;

    public DashboardService(OrderRepository orderRepository, ClientRepository clientRepository) {
        this.orderRepository = orderRepository;
        this.clientRepository = clientRepository;
    }

    public record NamedCount(String name, long count) {}

    public record Summary(
            long totalClients,
            long activeOrders,
            Map<String, Long> statusCounts,
            List<OrderListItem> recentOrders,
            List<OrderListItem> unpaidOrders,
            List<OrderListItem> overdueOrders,
            long overdueCount,
            List<NamedCount> popularServices
    ) {}

    public Summary summary() {
        Map<String, Long> statusCounts = new LinkedHashMap<>();
        for (OrderStatus s : OrderStatus.values()) statusCounts.put(s.name(), 0L);
        for (Object[] row : orderRepository.countByStatus()) {
            statusCounts.put(String.valueOf(row[0]), Agg.count(row[1]));
        }
        long active = statusCounts.entrySet().stream()
                .filter(e -> !OrderStatus.COMPLETED.name().equals(e.getKey())
                        && !OrderStatus.CANCELLED.name().equals(e.getKey()))
                .mapToLong(Map.Entry::getValue)
                .sum();

        List<OrderListItem> recent = orderRepository.searchOrders("", "", null, false, LocalDate.now(), null, null,
                PageRequest.of(0, LIST_LIMIT, Sort.by(Sort.Direction.DESC, "createdAt"))).getContent();

        LocalDate today = LocalDate.now();
        List<OrderListItem> overdue = orderRepository.findOverdue(today, PageRequest.of(0, OVERDUE_LIMIT));
        long overdueCount = orderRepository.searchOrders("", "", null, true, today, null, null,
                PageRequest.of(0, 1)).getTotalElements();

        List<NamedCount> popular = new ArrayList<>();
        for (Object[] row : orderRepository.popularLineNames(PageRequest.of(0, LIST_LIMIT))) {
            popular.add(new NamedCount(String.valueOf(row[0]), Agg.count(row[1])));
        }

        return new Summary(
                clientRepository.count(),
                active,
                statusCounts,
                recent,
                orderRepository.findUnpaid(PageRequest.of(0, LIST_LIMIT)),
                overdue,
                overdueCount,
                popular);
    }
}
