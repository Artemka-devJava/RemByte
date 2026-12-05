package com.rembyte.service;

import com.rembyte.model.AppUser;
import com.rembyte.model.ClientDevice;
import com.rembyte.model.Money;
import com.rembyte.model.Order;
import com.rembyte.model.OrderEvent;
import com.rembyte.model.OrderLine;
import com.rembyte.model.OrderStatus;
import com.rembyte.model.PartItem;
import com.rembyte.model.Payment;
import com.rembyte.model.PaymentMethod;
import com.rembyte.model.RepairService;
import com.rembyte.repository.AppUserRepository;
import com.rembyte.repository.ClientDeviceRepository;
import com.rembyte.repository.OrderAttachmentRepository;
import com.rembyte.repository.OrderRepository;
import com.rembyte.repository.PaymentRepository;
import com.rembyte.repository.ReminderRepository;
import com.rembyte.repository.RepairServiceRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static com.rembyte.service.OrderHistoryService.changed;
import static com.rembyte.service.OrderHistoryService.date;
import static com.rembyte.service.OrderHistoryService.money;
import static com.rembyte.service.OrderHistoryService.text;

/**
 * Сервис для управления заказами и расчёта стоимости.
 * <p>
 * Состав заказа хранится в {@link OrderLine}: каждая строка — услуга из справочника,
 * разовая позиция или деталь со склада, со снимком названия, ценой и количеством.
 * Каждое изменение заказа пишется в историю ({@link OrderHistoryService}).
 */
@Service
@Transactional
public class OrderService {

    private static final Map<PaymentMethod, String> METHOD_LABELS = Map.of(
            PaymentMethod.CASH, "наличные",
            PaymentMethod.CARD, "карта",
            PaymentMethod.TRANSFER, "перевод",
            PaymentMethod.INSTALLMENT, "рассрочка");

    /** Максимальная длина комментария для клиента (он же показывается на /status). */
    private static final int MAX_PUBLIC_COMMENT = 500;

    private final OrderRepository orderRepository;
    private final OrderAttachmentRepository orderAttachmentRepository;
    private final RepairServiceRepository repairServiceRepository;
    private final PaymentRepository paymentRepository;
    private final ReminderRepository reminderRepository;
    private final OrderHistoryService history;
    private final PartsService partsService;
    private final AppUserRepository userRepository;
    private final ClientDeviceRepository deviceRepository;

    public OrderService(OrderRepository orderRepository,
                        OrderAttachmentRepository orderAttachmentRepository,
                        RepairServiceRepository repairServiceRepository,
                        PaymentRepository paymentRepository,
                        ReminderRepository reminderRepository,
                        OrderHistoryService history,
                        PartsService partsService,
                        AppUserRepository userRepository,
                        ClientDeviceRepository deviceRepository) {
        this.orderRepository = orderRepository;
        this.orderAttachmentRepository = orderAttachmentRepository;
        this.repairServiceRepository = repairServiceRepository;
        this.paymentRepository = paymentRepository;
        this.reminderRepository = reminderRepository;
        this.history = history;
        this.partsService = partsService;
        this.userRepository = userRepository;
        this.deviceRepository = deviceRepository;
    }

    /**
     * Создать новый заказ.
     */
    public Order createOrder(Order order) {
        if (order.getOrderNumber() == null || order.getOrderNumber().isEmpty()) {
            order.setOrderNumber(generateOrderNumber());
        }
        order.setStatus(OrderStatus.NEW.name());
        if (order.getPaidAmount() == null || order.getPaidAmount().signum() < 0) {
            order.setPaidAmount(Money.ZERO);
        }
        order.setAssignee(resolveAssignee(order.getAssigneeId()));
        order.setDevice(resolveDevice(order, order.getDeviceId()));
        applyLines(order, new ArrayList<>(order.getLines()), null);
        if (order.getWarrantyDays() == null) {
            order.setWarrantyDays(defaultWarrantyDays(order));
        }

        Order saved = orderRepository.save(order);
        syncParts(saved, Set.of());

        StringBuilder msg = new StringBuilder("Заказ создан");
        if (saved.getAssignee() != null) msg.append("; мастер: ").append(saved.getAssigneeName());
        if (saved.getDueDate() != null) msg.append("; срок: ").append(date(saved.getDueDate()));
        if (!saved.getLines().isEmpty()) msg.append("; сумма: ").append(money(saved.getTotalPrice()));
        history.record(saved.getId(), OrderEvent.Type.CREATED, msg.toString());
        return saved;
    }

    public Optional<Order> getOrderById(Long id) {
        return orderRepository.findById(id);
    }

    public List<Order> getAllOrders() {
        return orderRepository.findAll();
    }

    public List<Order> getClientOrders(Long clientId) {
        return orderRepository.findByClientId(clientId);
    }

    /**
     * Списочная страница заказов (таблица /orders) с серверными фильтрами
     * вместо загрузки всей таблицы в память — см. {@link OrderRepository#searchOrders}.
     */
    public Page<OrderListItem> getOrdersPage(String status, String q, Long assigneeId, boolean overdue,
                                             LocalDateTime from, LocalDateTime to, Pageable pageable) {
        String normalizedStatus = status == null ? "" : status.trim();
        String normalizedQ = q == null ? "" : q.trim();
        return orderRepository.searchOrders(normalizedStatus, normalizedQ, assigneeId, overdue,
                LocalDate.now(), from, to, pageable);
    }

    public Page<OrderListItem> getOrdersPage(String status, String q, Pageable pageable) {
        return getOrdersPage(status, q, null, false, null, null, pageable);
    }

    /** Все заказы под фильтром — для выгрузки в Excel (новые сверху). */
    @Transactional(readOnly = true)
    public List<OrderListItem> listForExport(String status, String q, Long assigneeId, boolean overdue,
                                             LocalDateTime from, LocalDateTime to) {
        return getOrdersPage(status, q, assigneeId, overdue, from, to,
                PageRequest.of(0, 100_000, Sort.by(Sort.Direction.DESC, "createdAt"))).getContent();
    }

    public Optional<Order> findByOrderNumber(String orderNumber) {
        return orderRepository.findByOrderNumber(orderNumber);
    }

    /** Поля заказа, которые меняет {@link #updateOrder}. */
    public static final Set<String> EDITABLE_FIELDS = Set.of(
            "deviceDescription", "notes", "materialCost", "assigneeId", "dueDate",
            "deviceId", "warrantyDays", "lines");

    /**
     * Обновить заказ целиком (все редактируемые поля — как в форме веб-CRM).
     */
    public Order updateOrder(Long id, Order data) {
        return updateOrder(id, data, EDITABLE_FIELDS);
    }

    /**
     * Обновить заказ: описание, заметки, расходники, состав, мастер, срок,
     * устройство, гарантия. Статус и оплата не трогаются — для них отдельные операции.
     * <p>
     * Меняются только поля из {@code present} (пришедшие в JSON запроса): мобильные
     * приложения шлют лишь заметки, описание и строки — без этого правка заказа с
     * телефона стирала бы мастера, срок, устройство, гарантию и расходники.
     */
    public Order updateOrder(Long id, Order data, Set<String> present) {
        Order order = requireOrder(id);

        String oldDescription = order.getDeviceDescription();
        String oldNotes = order.getNotes();
        BigDecimal oldMaterial = order.getMaterialCost();
        BigDecimal oldTotal = order.getTotalPrice();
        int oldLineCount = order.getLines().size();
        String oldAssignee = order.getAssigneeName();
        LocalDate oldDue = order.getDueDate();
        String oldDevice = order.getDeviceLabel();
        Integer oldWarranty = order.getWarrantyDays();
        Set<Long> partsBefore = partIds(order);

        if (present.contains("deviceDescription")) order.setDeviceDescription(data.getDeviceDescription());
        if (present.contains("notes")) order.setNotes(data.getNotes());
        if (present.contains("materialCost")) order.setMaterialCost(data.getMaterialCost());
        if (present.contains("assigneeId")) order.setAssignee(resolveAssignee(data.getAssigneeId()));
        if (present.contains("dueDate")) order.setDueDate(data.getDueDate());
        if (present.contains("deviceId")) order.setDevice(resolveDevice(order, data.getDeviceId()));
        if (present.contains("warrantyDays")) order.setWarrantyDays(data.getWarrantyDays());
        if (present.contains("lines")) applyLines(order, new ArrayList<>(data.getLines()), order.getId());
        order.setUpdatedAt(LocalDateTime.now());

        Order saved = orderRepository.save(order);
        syncParts(saved, partsBefore);

        List<String> changes = new ArrayList<>();
        if (changed(oldDescription, saved.getDeviceDescription()))
            changes.add("описание: «" + text(oldDescription) + "» → «" + text(saved.getDeviceDescription()) + "»");
        if (changed(oldNotes, saved.getNotes())) changes.add("заметки изменены");
        if (changed(oldMaterial, saved.getMaterialCost()))
            changes.add("расходники: " + money(oldMaterial) + " → " + money(saved.getMaterialCost()));
        if (changed(oldAssignee, saved.getAssigneeName()))
            changes.add("мастер: " + orDash(oldAssignee) + " → " + orDash(saved.getAssigneeName()));
        if (changed(oldDue, saved.getDueDate()))
            changes.add("срок: " + date(oldDue) + " → " + date(saved.getDueDate()));
        if (changed(oldDevice, saved.getDeviceLabel()))
            changes.add("устройство: " + orDash(oldDevice) + " → " + orDash(saved.getDeviceLabel()));
        if (changed(oldWarranty, saved.getWarrantyDays()))
            changes.add("гарантия: " + days(oldWarranty) + " → " + days(saved.getWarrantyDays()));
        if (changed(oldTotal, saved.getTotalPrice()) || oldLineCount != saved.getLines().size())
            changes.add("состав: " + oldLineCount + " поз. на " + money(oldTotal) + " → "
                    + saved.getLines().size() + " поз. на " + money(saved.getTotalPrice()));
        if (!changes.isEmpty()) {
            history.record(saved.getId(), OrderEvent.Type.EDITED, "Изменено — " + String.join("; ", changes));
        }
        return saved;
    }

    /**
     * Добавить одну позицию в существующий заказ (без открытия полной формы).
     * Позиция может быть деталью со склада ({@code partItemId}).
     */
    public Order addLine(Long orderId, OrderLine raw) {
        Order order = requireOrder(orderId);
        Set<Long> partsBefore = partIds(order);
        OrderLine line = normalizeLine(raw, order.getLines().size(), order.getId());
        if (line.getPartItem() != null && partsBefore.contains(line.getPartItem().getId())) {
            throw new IllegalArgumentException("Эта деталь уже есть в заказе");
        }
        order.addLine(line);
        order.setUpdatedAt(LocalDateTime.now());
        Order saved = orderRepository.save(order);
        syncParts(saved, partsBefore);

        history.record(orderId, line.getPartItem() != null ? OrderEvent.Type.PART : OrderEvent.Type.LINES,
                (line.getPartItem() != null ? "Поставлена деталь со склада: " : "Добавлена позиция: ")
                        + describeLine(line) + "; сумма заказа " + money(saved.getTotalPrice()));
        return saved;
    }

    /**
     * Изменить позицию заказа (название, цену, количество). У детали со склада
     * количество всегда 1.
     */
    public Order updateLine(Long orderId, Long lineId, OrderLine raw) {
        Order order = requireOrder(orderId);
        OrderLine target = order.getLines().stream()
                .filter(l -> l.getId() != null && l.getId().equals(lineId))
                .findFirst()
                .orElseThrow(() -> new RuntimeException("Строка заказа не найдена"));
        String before = describeLine(target);

        if (raw.getName() != null && !raw.getName().isBlank()) {
            target.setName(raw.getName().trim());
        }
        if (raw.getUnitPrice() != null && raw.getUnitPrice().signum() >= 0) {
            target.setUnitPrice(raw.getUnitPrice());
        }
        target.setQuantity(target.getPartItem() != null ? 1 : raw.getQuantity());
        order.recalcTotal();
        order.setUpdatedAt(LocalDateTime.now());
        Order saved = orderRepository.save(order);

        String after = describeLine(target);
        if (!before.equals(after)) {
            history.record(orderId, OrderEvent.Type.LINES, "Позиция изменена: " + before + " → " + after);
        }
        return saved;
    }

    /**
     * Удалить позицию из заказа. Деталь со склада возвращается на склад.
     */
    public Order removeLine(Long orderId, Long lineId) {
        Order order = requireOrder(orderId);
        OrderLine target = order.getLines().stream()
                .filter(l -> l.getId() != null && l.getId().equals(lineId))
                .findFirst()
                .orElseThrow(() -> new RuntimeException("Строка заказа не найдена"));
        Set<Long> partsBefore = partIds(order);
        String described = describeLine(target);
        boolean wasPart = target.getPartItem() != null;

        order.removeLine(lineId);
        order.setUpdatedAt(LocalDateTime.now());
        Order saved = orderRepository.save(order);
        syncParts(saved, partsBefore);

        history.record(orderId, wasPart ? OrderEvent.Type.PART : OrderEvent.Type.LINES,
                (wasPart ? "Деталь возвращена на склад: " : "Убрана позиция: ") + described
                        + "; сумма заказа " + money(saved.getTotalPrice()));
        return saved;
    }

    public Order updateOrderStatus(Long orderId, String status) {
        return updateOrderStatus(orderId, status, null);
    }

    /**
     * Сменить статус заказа и, если передан, текст комментария для клиента.
     * <p>
     * {@code publicComment == null} — комментарий не трогаем (смена статуса из
     * старого клиента/скрипта); пустая строка — очистить. Текст виден клиенту
     * на странице «Статус ремонта» после проверки номера заказа и телефона.
     */
    public Order updateOrderStatus(Long orderId, String status, String publicComment) {
        if (!OrderStatus.isKnown(status)) {
            throw new IllegalArgumentException("Неизвестный статус: " + status);
        }
        Order order = requireOrder(orderId);
        String old = order.getStatus();
        order.setStatus(status);
        order.setUpdatedAt(LocalDateTime.now());
        if (OrderStatus.COMPLETED.name().equals(status) && !status.equals(old)) {
            order.setCompletedAt(LocalDateTime.now());
        }
        boolean commentChanged = false;
        if (publicComment != null) {
            String normalized = normalizePublicComment(publicComment);
            commentChanged = !Objects.equals(normalized, order.getPublicComment());
            order.setPublicComment(normalized);
        }
        Order saved = orderRepository.save(order);
        if (!status.equals(old)) {
            history.record(orderId, OrderEvent.Type.STATUS,
                    "Статус: " + OrderStatus.labelOf(old) + " → " + OrderStatus.labelOf(status));
        }
        if (commentChanged) {
            history.record(orderId, OrderEvent.Type.EDITED,
                    order.getPublicComment() == null
                            ? "Комментарий для клиента очищен"
                            : "Комментарий для клиента: " + order.getPublicComment());
        }
        return saved;
    }

    private static String normalizePublicComment(String raw) {
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) return null;
        return text.length() > MAX_PUBLIC_COMMENT ? text.substring(0, MAX_PUBLIC_COMMENT) : text;
    }

    /**
     * Внести оплату по заказу: приплюсовать к {@link Order#getPaidAmount()}
     * (быстрый бегущий итог — используется в списках/статистике без похода
     * в {@code payments}) и параллельно завести запись {@link Payment} —
     * историю (дата, способ) для карточки заказа.
     */
    public Order addPayment(Long orderId, BigDecimal amount, PaymentMethod method) {
        if (!Money.isPositive(amount)) {
            throw new IllegalArgumentException("Сумма оплаты должна быть больше нуля");
        }
        Order order = requireOrder(orderId);
        BigDecimal value = Money.scale(amount);
        PaymentMethod m = method == null ? PaymentMethod.CASH : method;

        order.setPaidAmount(Money.nz(order.getPaidAmount()).add(value));
        order.setUpdatedAt(LocalDateTime.now());
        orderRepository.save(order);

        Payment payment = new Payment(order, value);
        payment.setMethod(m);
        paymentRepository.save(payment);

        history.record(orderId, OrderEvent.Type.PAYMENT,
                "Оплата +" + money(value) + " (" + METHOD_LABELS.getOrDefault(m, m.name()) + "); оплачено "
                        + money(order.getPaidAmount()) + " из " + money(order.getTotalPrice()));
        return order;
    }

    /** История платежей по заказу, новые сверху. */
    public List<Payment> getPayments(Long orderId) {
        return paymentRepository.findByOrderIdOrderByPaymentDateDesc(orderId);
    }

    /**
     * Удалить ошибочно внесённый платёж: снимает его сумму с
     * {@link Order#getPaidAmount()} и удаляет саму запись.
     */
    public Order deletePayment(Long orderId, Long paymentId) {
        Order order = requireOrder(orderId);
        Payment payment = paymentRepository.findById(paymentId)
                .filter(p -> orderId.equals(p.getOrder().getId()))
                .orElseThrow(() -> new RuntimeException("Платёж не найден"));

        order.setPaidAmount(Money.nonNegative(Money.nz(order.getPaidAmount()).subtract(Money.nz(payment.getAmount()))));
        order.setUpdatedAt(LocalDateTime.now());
        orderRepository.save(order);
        paymentRepository.delete(payment);

        history.record(orderId, OrderEvent.Type.PAYMENT,
                "Удалён платёж " + money(payment.getAmount()) + "; оплачено " + money(order.getPaidAmount()));
        return order;
    }

    public Order addAttachmentUrls(Long orderId, List<String> photoUrls, List<String> videoUrls, List<String> fileUrls) {
        Order order = requireOrder(orderId);
        order.addPhotoUrls(photoUrls);
        order.addVideoUrls(videoUrls);
        order.addFileUrls(fileUrls);
        order.setUpdatedAt(LocalDateTime.now());
        Order saved = orderRepository.save(order);
        int count = size(photoUrls) + size(videoUrls) + size(fileUrls);
        if (count > 0) {
            history.record(orderId, OrderEvent.Type.ATTACHMENT, "Добавлено вложений: " + count);
        }
        return saved;
    }

    public Order removeAttachmentUrl(Long orderId, String attachmentUrl) {
        Order order = requireOrder(orderId);
        boolean removed = order.removeAttachmentUrl(attachmentUrl);
        if (!removed) {
            throw new RuntimeException("Вложение не найдено в заказе");
        }
        order.setUpdatedAt(LocalDateTime.now());
        Order saved = orderRepository.save(order);
        String name = attachmentUrl.substring(attachmentUrl.lastIndexOf('/') + 1);
        history.record(orderId, OrderEvent.Type.ATTACHMENT, "Удалено вложение: " + name);
        return saved;
    }

    /**
     * Итоги за период. Суммы считает БД (SUM/COUNT), заказы в память не грузятся.
     */
    @Transactional(readOnly = true)
    public OrderStatistics getStatistics(LocalDateTime from, LocalDateTime to) {
        Object[] row = Agg.row(orderRepository.periodTotals(from, to), 5);
        long count = Agg.count(row[0]);
        BigDecimal revenue = Agg.money(row[1]);
        BigDecimal paid = Agg.money(row[2]);
        BigDecimal material = Agg.money(row[3]);
        long completed = Agg.count(row[4]);
        BigDecimal partsCost = Money.nz(orderRepository.partsCostBetween(from, to));

        OrderStatistics stats = new OrderStatistics();
        stats.setTotalOrders(count);
        stats.setCompletedOrders(completed);
        stats.setTotalRevenue(revenue);
        stats.setTotalPaid(paid);
        stats.setAverageOrderPrice(Money.divide(revenue, count));
        stats.setTotalMaterialCost(material);
        stats.setTotalPartsCost(partsCost);
        stats.setNetProfit(revenue.subtract(material).subtract(partsCost));

        List<OrderStatistics.AssigneeStats> byAssignee = new ArrayList<>();
        for (Object[] r : orderRepository.statsByAssignee(from, to)) {
            Long uid = r[0] == null ? null : ((Number) r[0]).longValue();
            String name = uid == null ? "Без мастера"
                    : (r[1] != null && !r[1].toString().isBlank() ? r[1].toString() : String.valueOf(r[2]));
            byAssignee.add(new OrderStatistics.AssigneeStats(uid, name, Agg.count(r[3]), Agg.count(r[4]),
                    Agg.money(r[5]), Agg.money(r[6])));
        }
        byAssignee.sort((a, b) -> b.revenue().compareTo(a.revenue()));
        stats.setByAssignee(byAssignee);

        List<OrderStatistics.MethodStats> byMethod = new ArrayList<>();
        BigDecimal received = Money.ZERO;
        for (Object[] r : paymentRepository.totalsByMethod(from, to)) {
            PaymentMethod m = r[0] instanceof PaymentMethod pm ? pm : PaymentMethod.valueOf(String.valueOf(r[0]));
            BigDecimal amount = Agg.money(r[2]);
            received = received.add(amount);
            String label = METHOD_LABELS.getOrDefault(m, m.name());
            byMethod.add(new OrderStatistics.MethodStats(m.name(),
                    Character.toUpperCase(label.charAt(0)) + label.substring(1), Agg.count(r[1]), amount));
        }
        byMethod.sort((a, b) -> b.amount().compareTo(a.amount()));
        stats.setByPaymentMethod(byMethod);
        stats.setPaymentsReceived(received);
        return stats;
    }

    public void deleteOrder(Long id) {
        orderRepository.findById(id).ifPresent(order -> {
            for (Long partId : partIds(order)) {
                partsService.releaseFromOrder(partId);
            }
        });
        paymentRepository.deleteByOrderId(id);
        reminderRepository.deleteByOrderId(id);
        orderAttachmentRepository.deleteByOrderId(id);
        history.deleteForOrder(id);
        orderRepository.deleteById(id);
    }

    // ===== Гарантия =====

    /**
     * Оформить гарантийный случай: новый заказ того же клиента и устройства со
     * ссылкой на исходный. Цена — по факту (обычно 0), состав пустой.
     */
    public Order createWarrantyClaim(Long parentOrderId) {
        Order parent = requireOrder(parentOrderId);
        if (parent.getWarrantyParentId() != null) {
            throw new IllegalArgumentException("Это уже гарантийный заказ — оформите случай по исходному заказу");
        }
        Order claim = new Order(generateOrderNumber(), parent.getClient());
        claim.setStatus(OrderStatus.NEW.name());
        claim.setDevice(parent.getDevice());
        claim.setAssignee(parent.getAssignee());
        claim.setWarrantyParentId(parent.getId());
        claim.setDeviceDescription("Гарантийный случай по заказу № " + parent.getOrderNumber()
                + (parent.isWarrantyActive() ? "" : " (срок гарантии истёк)")
                + ". " + Objects.toString(parent.getDeviceDescription(), ""));
        Order saved = orderRepository.save(claim);

        history.record(saved.getId(), OrderEvent.Type.WARRANTY,
                "Гарантийный случай по заказу № " + parent.getOrderNumber()
                        + (parent.getWarrantyUntil() != null ? " (гарантия до " + date(parent.getWarrantyUntil()) + ")" : ""));
        history.record(parent.getId(), OrderEvent.Type.WARRANTY,
                "Оформлен гарантийный случай: заказ № " + saved.getOrderNumber());
        return saved;
    }

    public List<OrderEvent> getHistory(Long orderId) {
        return history.forOrder(orderId);
    }

    private String generateOrderNumber() {
        return "ФБ-" + System.currentTimeMillis();
    }

    // ===== Связи из формы =====

    private Order requireOrder(Long id) {
        return orderRepository.findById(id).orElseThrow(() -> new RuntimeException("Заказ не найден"));
    }

    private AppUser resolveAssignee(Long userId) {
        if (userId == null) return null;
        return userRepository.findById(userId)
                .orElseThrow(() -> new IllegalArgumentException("Мастер не найден"));
    }

    /** Устройство должно принадлежать клиенту заказа. */
    private ClientDevice resolveDevice(Order order, Long deviceId) {
        if (deviceId == null) return null;
        ClientDevice device = deviceRepository.findById(deviceId)
                .orElseThrow(() -> new IllegalArgumentException("Устройство не найдено"));
        Long clientId = order.getClient() != null ? order.getClient().getId() : null;
        if (clientId == null || device.getClient() == null || !clientId.equals(device.getClient().getId())) {
            throw new IllegalArgumentException("Устройство принадлежит другому клиенту");
        }
        return device;
    }

    /** Гарантия по умолчанию — наибольшая из гарантий услуг справочника в заказе. */
    private Integer defaultWarrantyDays(Order order) {
        return order.getLines().stream()
                .map(OrderLine::getService)
                .filter(Objects::nonNull)
                .map(RepairService::getWarrantyDays)
                .filter(Objects::nonNull)
                .max(Integer::compareTo)
                .orElse(null);
    }

    // ===== Работа с составом заказа =====

    /**
     * Полностью заменить состав заказа нормализованными строками.
     * @param orderId id заказа (null — заказ ещё не сохранён)
     */
    private void applyLines(Order order, List<OrderLine> rawLines, Long orderId) {
        List<OrderLine> normalized = new ArrayList<>();
        Set<Long> seenParts = new HashSet<>();
        if (rawLines != null) {
            int i = 0;
            for (OrderLine raw : rawLines) {
                if (raw == null) continue;
                OrderLine line = normalizeLine(raw, i++, orderId);
                if (line.getPartItem() != null && !seenParts.add(line.getPartItem().getId())) {
                    throw new IllegalArgumentException("Деталь «" + line.getPartItem().getTitle() + "» указана в заказе дважды");
                }
                normalized.add(line);
            }
        }
        order.setLines(normalized);
    }

    /**
     * Привести пришедшую с фронта строку к сохраняемому виду:
     * подтянуть управляемую сущность услуги или детали, зафиксировать снимок названия и цену.
     */
    private OrderLine normalizeLine(OrderLine raw, int index, Long orderId) {
        OrderLine line = new OrderLine();
        line.setSortOrder(index);
        line.setQuantity(raw.getQuantity());

        if (raw.getPartItemId() != null) {
            PartItem item = partsService.requireItemForOrder(raw.getPartItemId());
            boolean freeInStock = PartsService.STATUS_IN_STOCK.equals(item.getStatus()) && item.getLot() == null;
            boolean alreadyHere = orderId != null && PartsService.STATUS_USED.equals(item.getStatus())
                    && orderId.equals(item.getUsedOrderId());
            if (!freeInStock && !alreadyHere) {
                throw new IllegalArgumentException("Деталь «" + item.getTitle() + "» недоступна: "
                        + (item.getLot() != null ? "входит в лот" : "уже не на складе"));
            }
            line.setPartItem(item);
            line.setQuantity(1);
            String name = raw.getName() != null && !raw.getName().isBlank() ? raw.getName().trim() : item.getTitle();
            line.setName(name);
            BigDecimal price = raw.getUnitPrice();
            line.setUnitPrice(price == null || price.signum() < 0 ? item.getPurchasePrice() : price);
            return line;
        }

        RepairService ref = null;
        if (raw.getService() != null && raw.getService().getId() != null) {
            ref = repairServiceRepository.findById(raw.getService().getId()).orElse(null);
        }
        line.setService(ref);

        String name = raw.getName() != null && !raw.getName().isBlank()
                ? raw.getName().trim()
                : (ref != null ? ref.getName() : null);
        line.setName(name == null || name.isBlank() ? "Позиция" : name);

        BigDecimal price = raw.getUnitPrice();
        if ((price == null || price.signum() < 0) && ref != null) {
            price = ref.getBasePrice();
        }
        line.setUnitPrice(price == null || price.signum() < 0 ? Money.ZERO : price);

        return line;
    }

    /**
     * Привести статусы деталей склада к составу заказа: новые — «в заказе»,
     * убранные — обратно на склад.
     */
    private void syncParts(Order saved, Set<Long> before) {
        Set<Long> after = partIds(saved);
        for (Long id : before) {
            if (!after.contains(id)) partsService.releaseFromOrder(id);
        }
        for (Long id : after) {
            if (!before.contains(id)) partsService.useInOrder(id, saved.getId());
        }
    }

    private static Set<Long> partIds(Order order) {
        return order.getLines().stream()
                .map(OrderLine::getPartItem)
                .filter(Objects::nonNull)
                .map(PartItem::getId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static String describeLine(OrderLine l) {
        int qty = l.getQuantity() == null ? 1 : l.getQuantity();
        return "«" + l.getName() + "»" + (qty > 1 ? " × " + qty : "") + " — " + money(l.getLineTotal());
    }

    private static String orDash(String s) {
        return s == null || s.isBlank() ? "—" : s;
    }

    private static String days(Integer d) {
        return d == null ? "нет" : d + " дн.";
    }

    private static int size(List<?> l) {
        return l == null ? 0 : l.size();
    }
}
