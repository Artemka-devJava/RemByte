package com.rembyte.service;

import com.rembyte.model.Client;
import com.rembyte.model.Money;
import com.rembyte.model.OrderStatus;
import com.rembyte.repository.ClientRepository;
import com.rembyte.repository.OrderRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Выгрузка в Excel (CSV): заказы под текущими фильтрами, клиенты, статистика за период.
 */
@Service
@Transactional(readOnly = true)
public class ExportService {

    private static final Map<String, String> CLIENT_TYPES = Map.of(
            "INDIVIDUAL", "Физлицо", "COMPANY", "Организация");

    private final OrderService orderService;
    private final OrderRepository orderRepository;
    private final ClientRepository clientRepository;
    private final PartsService partsService;

    public ExportService(OrderService orderService, OrderRepository orderRepository,
                         ClientRepository clientRepository, PartsService partsService) {
        this.orderService = orderService;
        this.orderRepository = orderRepository;
        this.clientRepository = clientRepository;
        this.partsService = partsService;
    }

    public byte[] orders(String status, String q, Long assigneeId, boolean overdue,
                         LocalDateTime from, LocalDateTime to) {
        CsvWriter csv = new CsvWriter().row("№ заказа", "Дата", "Клиент", "Телефон", "Устройство / проблема",
                "Статус", "Мастер", "Срок", "Просрочен", "Сумма", "Оплачено", "Остаток", "Расходники");
        for (OrderListItem o : orderService.listForExport(status, q, assigneeId, overdue, from, to)) {
            csv.row(o.orderNumber(), o.createdAt(), o.clientName(), o.clientPhone(), o.deviceDescription(),
                    OrderStatus.labelOf(o.status()), o.assigneeName(), o.dueDate(), o.overdue(),
                    Money.nz(o.totalPrice()), Money.nz(o.paidAmount()), o.balance(), Money.nz(o.materialCost()));
        }
        return csv.toBytes();
    }

    public byte[] clients(String mode, String q) {
        Map<Long, Object[]> totals = new HashMap<>();
        for (Object[] r : orderRepository.totalsByClient()) {
            totals.put(((Number) r[0]).longValue(), r);
        }
        List<Client> clients = clientRepository.searchPage(
                mode == null || mode.isBlank() ? "all" : mode.trim(),
                q == null ? "" : q.trim(),
                PageRequest.of(0, 100_000, Sort.by("name"))).getContent();

        CsvWriter csv = new CsvWriter().row("Имя / организация", "Телефон", "Email", "Адрес", "Тип", "Источник",
                "Метки", "Канал связи", "Реквизиты", "Создан", "В архиве", "Заказов", "Оборот", "Долг",
                "Согласие ПДн", "Согласие на рассылку");
        for (Client c : clients) {
            Object[] t = totals.get(c.getId());
            csv.row(c.getName(), c.getPhone(), c.getEmail(), c.getAddress(),
                    CLIENT_TYPES.getOrDefault(String.valueOf(c.getType()), c.getType()),
                    c.getSource(), c.getTags(), c.getPreferredChannel(), c.getCompanyDetails(),
                    c.getCreatedAt(), c.getArchivedAt() != null,
                    t == null ? 0 : Agg.count(t[1]),
                    t == null ? Money.ZERO : Agg.money(t[2]),
                    t == null ? Money.ZERO : Agg.money(t[3]),
                    c.getConsentPdnAt(), c.getConsentMarketingAt());
        }
        return csv.toBytes();
    }

    public byte[] statistics(LocalDateTime from, LocalDateTime to) {
        OrderStatistics s = orderService.getStatistics(from, to);
        PartsStatistics p = partsService.getStatistics(from, to);

        CsvWriter csv = new CsvWriter()
                .row("Статистика FixByte CRM")
                .row("Период", from, to)
                .blank()
                .row("Заказы", "Значение")
                .row("Заказов создано", s.getTotalOrders())
                .row("Завершено", s.getCompletedOrders())
                .row("Выручка (сумма заказов)", s.getTotalRevenue())
                .row("Оплачено", s.getTotalPaid())
                .row("Средний чек", s.getAverageOrderPrice())
                .row("Расходники", s.getTotalMaterialCost())
                .row("Детали со склада в заказах", s.getTotalPartsCost())
                .row("Чистая прибыль", s.getNetProfit())
                .blank()
                .row("По мастерам", "Заказов", "Завершено", "Выручка", "Оплачено");
        for (OrderStatistics.AssigneeStats a : s.getByAssignee()) {
            csv.row(a.name(), a.orders(), a.completed(), a.revenue(), a.paid());
        }
        csv.blank()
                .row("Поступления по способам оплаты (по дате платежа)", "Платежей", "Сумма");
        for (OrderStatistics.MethodStats m : s.getByPaymentMethod()) {
            csv.row(m.label(), m.payments(), m.amount());
        }
        csv.row("Итого поступило", "", s.getPaymentsReceived());
        csv.blank()
                .row("Комплектующие (перепродажа)", "Значение")
                .row("Закуплено, шт.", p.getPurchasedCount())
                .row("Закуплено на сумму", p.getPurchasedSum())
                .row("Продано (детали и лоты), шт.", p.getSoldCount())
                .row("Выручка от продаж", p.getRevenueSum())
                .row("Прибыль от продаж", p.getProfitSum())
                .row("Поставлено в ремонты, шт.", p.getUsedCount())
                .row("Поставлено в ремонты, по себестоимости", p.getUsedSum())
                .row("Склад сейчас (по закупке)", p.getInventoryValue())
                .row("Баланс бюджета сейчас", p.getCurrentBalance());
        return csv.toBytes();
    }
}
