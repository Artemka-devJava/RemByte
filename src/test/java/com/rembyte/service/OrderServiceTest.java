package com.rembyte.service;

import com.rembyte.model.AppUser;
import com.rembyte.model.Client;
import com.rembyte.model.ClientDevice;
import com.rembyte.model.Money;
import com.rembyte.model.Order;
import com.rembyte.model.OrderEvent;
import com.rembyte.model.OrderLine;
import com.rembyte.model.PartItem;
import com.rembyte.model.PartLot;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OrderServiceTest {

    @Mock OrderRepository orderRepository;
    @Mock OrderAttachmentRepository orderAttachmentRepository;
    @Mock RepairServiceRepository repairServiceRepository;
    @Mock PaymentRepository paymentRepository;
    @Mock ReminderRepository reminderRepository;
    @Mock OrderHistoryService history;
    @Mock PartsService partsService;
    @Mock AppUserRepository userRepository;
    @Mock ClientDeviceRepository deviceRepository;

    OrderService service;

    @BeforeEach
    void setUp() {
        service = new OrderService(orderRepository, orderAttachmentRepository, repairServiceRepository,
                paymentRepository, reminderRepository, history, partsService, userRepository, deviceRepository);
        lenient().when(orderRepository.save(any(Order.class))).thenAnswer(i -> i.getArgument(0));
    }

    private static OrderLine rawLine(String name, Double price, Integer qty) {
        OrderLine l = new OrderLine();
        l.setName(name);
        if (price != null) l.setUnitPrice(Money.of(price));
        if (qty != null) l.setQuantity(qty);
        return l;
    }

    private static Client client(long id) {
        Client c = new Client("Клиент " + id, "+7999000000" + id);
        c.setId(id);
        return c;
    }

    private static PartItem part(long id, String status) {
        PartItem p = new PartItem();
        p.setId(id);
        p.setTitle("SSD " + id);
        p.setPurchasePrice(Money.of(1500));
        p.setStatus(status);
        return p;
    }

    // ── создание ──

    @Test
    void createOrder_generatesNumberForcesNewStatusAndClampsPaid() {
        Order in = new Order();
        in.setPaidAmount(Money.of(-100.0));

        Order out = service.createOrder(in);

        assertThat(out.getOrderNumber()).startsWith("ФБ-");
        assertThat(out.getStatus()).isEqualTo("NEW");
        assertThat(out.getPaidAmount()).isEqualByComparingTo("0");
        verify(history).record(any(), eq(OrderEvent.Type.CREATED), contains("Заказ создан"));
    }

    @Test
    void createOrder_keepsCallerSuppliedOrderNumber() {
        Order in = new Order();
        in.setOrderNumber("ФБ-CUSTOM-1");

        assertThat(service.createOrder(in).getOrderNumber()).isEqualTo("ФБ-CUSTOM-1");
    }

    @Test
    void createOrder_normalizesLinesAndComputesTotal() {
        Order in = new Order();
        in.getLines().add(rawLine("Диагностика", 500.0, 2));
        in.getLines().add(rawLine("Пайка", 1000.0, 1));

        Order out = service.createOrder(in);

        assertThat(out.getLines()).extracting(OrderLine::getSortOrder).containsExactly(0, 1);
        assertThat(out.getTotalPrice()).isEqualByComparingTo("2000");
    }

    @Test
    void createOrder_lineWithoutNameFallsBackToServiceNameAndBasePrice() {
        RepairService svc = new RepairService("Замена экрана", Money.of(3000), "Экран");
        svc.setId(42L);
        when(repairServiceRepository.findById(42L)).thenReturn(Optional.of(svc));

        OrderLine raw = new OrderLine();
        raw.setService(svc);                    // id present, no explicit name / price
        raw.setUnitPrice(Money.of(-1.0));       // treated as "not provided"
        raw.setQuantity(1);
        Order in = new Order();
        in.getLines().add(raw);

        Order out = service.createOrder(in);

        assertThat(out.getLines()).hasSize(1);
        assertThat(out.getLines().get(0).getName()).isEqualTo("Замена экрана");
        assertThat(out.getLines().get(0).getUnitPrice()).isEqualByComparingTo("3000");
        assertThat(out.getLines().get(0).getService()).isSameAs(svc);
    }

    @Test
    void createOrder_blankLineNameWithoutServiceBecomesPlaceholder() {
        OrderLine raw = new OrderLine();
        raw.setName("   ");
        raw.setUnitPrice(Money.of(0.0));
        Order in = new Order();
        in.getLines().add(raw);

        Order out = service.createOrder(in);

        assertThat(out.getLines().get(0).getName()).isEqualTo("Позиция");
    }

    @Test
    void createOrder_warrantyDefaultsToLongestServiceWarranty() {
        RepairService a = new RepairService("Чистка", Money.of(500), "Обслуживание");
        a.setId(1L);
        a.setWarrantyDays(14);
        RepairService b = new RepairService("Замена матрицы", Money.of(5000), "Экран");
        b.setId(2L);
        b.setWarrantyDays(90);
        when(repairServiceRepository.findById(1L)).thenReturn(Optional.of(a));
        when(repairServiceRepository.findById(2L)).thenReturn(Optional.of(b));

        Order in = new Order();
        for (RepairService s : List.of(a, b)) {
            OrderLine l = new OrderLine();
            l.setService(s);
            in.getLines().add(l);
        }

        assertThat(service.createOrder(in).getWarrantyDays()).isEqualTo(90);
    }

    @Test
    void createOrder_resolvesAssigneeAndOwnDevice() {
        AppUser master = new AppUser("petya", "{noop}x", "OPERATOR", "Петя");
        master.setId(5L);
        when(userRepository.findById(5L)).thenReturn(Optional.of(master));
        ClientDevice device = new ClientDevice();
        device.setId(8L);
        device.setClient(client(1));
        when(deviceRepository.findById(8L)).thenReturn(Optional.of(device));

        Order in = new Order();
        in.setClient(client(1));
        in.setAssigneeId(5L);
        in.setDeviceId(8L);
        in.setDueDate(LocalDate.of(2026, 12, 10));

        Order out = service.createOrder(in);

        assertThat(out.getAssignee()).isSameAs(master);
        assertThat(out.getAssigneeName()).isEqualTo("Петя");
        assertThat(out.getDevice()).isSameAs(device);
        assertThat(out.getDueDate()).isEqualTo(LocalDate.of(2026, 12, 10));
        verify(history).record(any(), eq(OrderEvent.Type.CREATED), contains("мастер: Петя"));
    }

    @Test
    void createOrder_rejectsDeviceOfAnotherClient() {
        ClientDevice foreign = new ClientDevice();
        foreign.setId(8L);
        foreign.setClient(client(2));
        when(deviceRepository.findById(8L)).thenReturn(Optional.of(foreign));

        Order in = new Order();
        in.setClient(client(1));
        in.setDeviceId(8L);

        assertThatThrownBy(() -> service.createOrder(in))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("другому клиенту");
        verify(orderRepository, never()).save(any());
    }

    // ── детали со склада ──

    @Test
    void createOrder_withStockPart_marksItUsedAfterSave() {
        when(partsService.requireItemForOrder(5L)).thenReturn(part(5, PartsService.STATUS_IN_STOCK));
        OrderLine raw = new OrderLine();
        raw.setPartItemId(5L);
        raw.setUnitPrice(Money.of(2500));
        raw.setQuantity(3); // для детали всегда 1

        Order in = new Order();
        in.getLines().add(raw);
        Order out = service.createOrder(in);

        OrderLine line = out.getLines().get(0);
        assertThat(line.getName()).isEqualTo("SSD 5");
        assertThat(line.getQuantity()).isEqualTo(1);
        assertThat(out.getTotalPrice()).isEqualByComparingTo("2500");
        assertThat(out.getPartsCost()).isEqualByComparingTo("1500");
        verify(partsService).useInOrder(eq(5L), any());
    }

    @Test
    void addLine_rejectsPartThatIsNoLongerInStock() {
        Order order = new Order();
        order.setId(1L);
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        PartItem sold = part(5, PartsService.STATUS_SOLD);
        when(partsService.requireItemForOrder(5L)).thenReturn(sold);

        OrderLine raw = new OrderLine();
        raw.setPartItemId(5L);

        assertThatThrownBy(() -> service.addLine(1L, raw))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("недоступна");
    }

    @Test
    void addLine_rejectsPartInsideALot() {
        Order order = new Order();
        order.setId(1L);
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        PartItem inLot = part(5, PartsService.STATUS_IN_STOCK);
        inLot.setLot(new PartLot("Сборка"));
        when(partsService.requireItemForOrder(5L)).thenReturn(inLot);

        OrderLine raw = new OrderLine();
        raw.setPartItemId(5L);

        assertThatThrownBy(() -> service.addLine(1L, raw)).hasMessageContaining("лот");
    }

    @Test
    void removeLine_returnsPartToStockAndRecordsHistory() {
        PartItem used = part(5, PartsService.STATUS_USED);
        used.setUsedOrderId(1L);
        OrderLine line = rawLine("SSD", 2500.0, 1);
        line.setId(10L);
        line.setPartItem(used);
        Order order = new Order();
        order.setId(1L);
        order.setLines(new ArrayList<>(List.of(line)));
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        service.removeLine(1L, 10L);

        verify(partsService).releaseFromOrder(5L);
        verify(history).record(eq(1L), eq(OrderEvent.Type.PART), contains("возвращена на склад"));
    }

    @Test
    void updateOrder_droppingPartLineReleasesIt_keptPartStaysWithoutReuse() {
        PartItem kept = part(5, PartsService.STATUS_USED);
        kept.setUsedOrderId(1L);
        PartItem dropped = part(6, PartsService.STATUS_USED);
        dropped.setUsedOrderId(1L);
        OrderLine l1 = rawLine("SSD 5", 2000.0, 1);
        l1.setPartItem(kept);
        OrderLine l2 = rawLine("SSD 6", 2000.0, 1);
        l2.setPartItem(dropped);
        Order order = new Order();
        order.setId(1L);
        order.setClient(client(1));
        order.setLines(new ArrayList<>(List.of(l1, l2)));
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        when(partsService.requireItemForOrder(5L)).thenReturn(kept);

        Order data = new Order();
        OrderLine keepRaw = new OrderLine();
        keepRaw.setPartItemId(5L);
        keepRaw.setUnitPrice(Money.of(2000));
        data.getLines().add(keepRaw);

        service.updateOrder(1L, data);

        verify(partsService).releaseFromOrder(6L);
        verify(partsService, never()).releaseFromOrder(5L);
        verify(partsService, never()).useInOrder(eq(5L), any());
    }

    @Test
    void deleteOrder_releasesPartsAndCascades() {
        PartItem used = part(5, PartsService.STATUS_USED);
        OrderLine line = rawLine("SSD", 2500.0, 1);
        line.setPartItem(used);
        Order order = new Order();
        order.setLines(new ArrayList<>(List.of(line)));
        when(orderRepository.findById(7L)).thenReturn(Optional.of(order));

        service.deleteOrder(7L);

        verify(partsService).releaseFromOrder(5L);
        verify(paymentRepository).deleteByOrderId(7L);
        verify(reminderRepository).deleteByOrderId(7L);
        verify(orderAttachmentRepository).deleteByOrderId(7L);
        verify(history).deleteForOrder(7L);
        verify(orderRepository).deleteById(7L);
    }

    // ── статус, оплата, история ──

    @Test
    void updateOrderStatus_setsCompletedAtOnlyForCompletedAndRecordsHistory() {
        Order order = new Order();
        order.setId(1L);
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        service.updateOrderStatus(1L, "IN_PROGRESS");
        assertThat(order.getCompletedAt()).isNull();

        service.updateOrderStatus(1L, "COMPLETED");
        assertThat(order.getCompletedAt()).isNotNull();
        assertThat(order.getStatus()).isEqualTo("COMPLETED");
        verify(history).record(eq(1L), eq(OrderEvent.Type.STATUS), eq("Статус: В работе → Завершен"));
    }

    @Test
    void updateOrderStatus_rejectsUnknownStatus() {
        assertThatThrownBy(() -> service.updateOrderStatus(1L, "LOL"))
                .isInstanceOf(IllegalArgumentException.class);
        verify(orderRepository, never()).save(any());
    }

    @Test
    void updateOrderStatus_sameStatusWritesNoHistory() {
        Order order = new Order();
        order.setStatus("READY");
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        service.updateOrderStatus(1L, "READY");

        verify(history, never()).record(any(), any(), any());
    }

    @Test
    void updateOrderStatus_savesTrimmedPublicCommentAndRecordsIt() {
        Order order = new Order();
        order.setStatus("IN_PROGRESS");
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        service.updateOrderStatus(1L, "READY", "  Готово, заберите до 18:00  ");

        assertThat(order.getStatus()).isEqualTo("READY");
        assertThat(order.getPublicComment()).isEqualTo("Готово, заберите до 18:00");
        verify(history).record(eq(1L), eq(OrderEvent.Type.STATUS), anyString());
        verify(history).record(eq(1L), eq(OrderEvent.Type.EDITED),
                eq("Комментарий для клиента: Готово, заберите до 18:00"));
    }

    @Test
    void updateOrderStatus_blankCommentClearsPreviousText() {
        Order order = new Order();
        order.setPublicComment("Старый текст");
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        service.updateOrderStatus(1L, "READY", "   ");

        assertThat(order.getPublicComment()).isNull();
        verify(history).record(eq(1L), eq(OrderEvent.Type.EDITED), eq("Комментарий для клиента очищен"));
    }

    @Test
    void updateOrderStatus_withoutCommentKeepsExistingText() {
        Order order = new Order();
        order.setPublicComment("Остаётся как было");
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        service.updateOrderStatus(1L, "READY");

        assertThat(order.getPublicComment()).isEqualTo("Остаётся как было");
        verify(history, never()).record(any(), eq(OrderEvent.Type.EDITED), any());
    }

    @Test
    void addPayment_accumulatesOntoPaidAmountAndRecordsHistory() {
        Order order = new Order();
        order.setPaidAmount(Money.of(100.0));
        order.setId(1L);
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        service.addPayment(1L, Money.of(250), PaymentMethod.CARD);

        assertThat(order.getPaidAmount()).isEqualByComparingTo("350");
        ArgumentCaptor<Payment> captor = ArgumentCaptor.forClass(Payment.class);
        verify(paymentRepository).save(captor.capture());
        assertThat(captor.getValue().getAmount()).isEqualByComparingTo("250");
        assertThat(captor.getValue().getMethod()).isEqualTo(PaymentMethod.CARD);
        assertThat(captor.getValue().getOrder()).isSameAs(order);
        verify(history).record(eq(1L), eq(OrderEvent.Type.PAYMENT), contains("Оплата +250 ₽ (карта)"));
    }

    @Test
    void addPayment_keepsKopecksExact() {
        Order order = new Order();
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        service.addPayment(1L, new BigDecimal("0.10"), null);
        service.addPayment(1L, new BigDecimal("0.20"), null);

        assertThat(order.getPaidAmount()).isEqualTo(new BigDecimal("0.30"));
    }

    @Test
    void addPayment_defaultsMethodToCashWhenOmitted() {
        Order order = new Order();
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        service.addPayment(1L, Money.of(100), null);

        ArgumentCaptor<Payment> captor = ArgumentCaptor.forClass(Payment.class);
        verify(paymentRepository).save(captor.capture());
        assertThat(captor.getValue().getMethod()).isEqualTo(PaymentMethod.CASH);
    }

    @Test
    void addPayment_rejectsZeroOrNegativeAmount() {
        assertThatThrownBy(() -> service.addPayment(1L, Money.ZERO, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.addPayment(1L, Money.of(-5), null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.addPayment(1L, null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deletePayment_subtractsFromPaidAmountAndRemovesRecord() {
        Order order = new Order();
        order.setId(1L);
        order.setPaidAmount(Money.of(300.0));
        Payment payment = new Payment(order, Money.of(120));
        payment.setId(9L);
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        when(paymentRepository.findById(9L)).thenReturn(Optional.of(payment));

        service.deletePayment(1L, 9L);

        assertThat(order.getPaidAmount()).isEqualByComparingTo("180");
        verify(paymentRepository).delete(payment);
        verify(history).record(eq(1L), eq(OrderEvent.Type.PAYMENT), contains("Удалён платёж"));
    }

    @Test
    void deletePayment_clampsPaidAmountAtZero() {
        Order order = new Order();
        order.setId(1L);
        order.setPaidAmount(Money.of(50.0));
        Payment payment = new Payment(order, Money.of(200));
        payment.setId(9L);
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));
        when(paymentRepository.findById(9L)).thenReturn(Optional.of(payment));

        service.deletePayment(1L, 9L);

        assertThat(order.getPaidAmount()).isEqualByComparingTo("0");
    }

    @Test
    void deletePayment_rejectsPaymentBelongingToAnotherOrder() {
        Order thisOrder = new Order();
        thisOrder.setId(1L);
        Order otherOrder = new Order();
        otherOrder.setId(2L);
        Payment payment = new Payment(otherOrder, Money.of(100));
        payment.setId(9L);
        when(orderRepository.findById(1L)).thenReturn(Optional.of(thisOrder));
        when(paymentRepository.findById(9L)).thenReturn(Optional.of(payment));

        assertThatThrownBy(() -> service.deletePayment(1L, 9L)).isInstanceOf(RuntimeException.class);
    }

    @Test
    void getPayments_delegatesToRepositoryOrderedByDateDesc() {
        List<Payment> expected = List.of(new Payment(new Order(), Money.of(10)));
        when(paymentRepository.findByOrderIdOrderByPaymentDateDesc(1L)).thenReturn(expected);

        assertThat(service.getPayments(1L)).isSameAs(expected);
    }

    @Test
    void mutatingOperationsOnMissingOrderThrow() {
        when(orderRepository.findById(77L)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.updateOrderStatus(77L, "NEW")).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.addPayment(77L, Money.of(10), null)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.deletePayment(77L, 1L)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> service.addLine(77L, new OrderLine())).isInstanceOf(RuntimeException.class);
    }

    @Test
    void updateOrder_recordsWhatChanged() {
        Order order = new Order();
        order.setId(1L);
        order.setClient(client(1));
        order.setDeviceDescription("Не включается");
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        Order data = new Order();
        data.setDeviceDescription("Не включается после залития");
        data.setDueDate(LocalDate.of(2026, 12, 20));
        data.setWarrantyDays(30);

        service.updateOrder(1L, data);

        ArgumentCaptor<String> msg = ArgumentCaptor.forClass(String.class);
        verify(history).record(eq(1L), eq(OrderEvent.Type.EDITED), msg.capture());
        assertThat(msg.getValue())
                .contains("описание: «Не включается» → «Не включается после залития»")
                .contains("срок: не задан → 20.12.2026")
                .contains("гарантия: нет → 30 дн.")
                .doesNotContain("мастер");
    }

    /**
     * Мобильные приложения шлют в PUT только заметки, описание и строки —
     * мастер, срок, устройство, гарантия и расходники не должны стираться.
     */
    @Test
    void updateOrder_partialPayloadKeepsFieldsItDidNotSend() {
        AppUser master = new AppUser("petya", "{noop}x", "OPERATOR", "Петя");
        master.setId(5L);
        ClientDevice device = new ClientDevice();
        device.setId(8L);
        device.setClient(client(1));
        Order order = new Order();
        order.setId(1L);
        order.setClient(client(1));
        order.setAssignee(master);
        order.setDevice(device);
        order.setDueDate(LocalDate.of(2026, 12, 20));
        order.setWarrantyDays(90);
        order.setMaterialCost(Money.of(300));
        order.setDeviceDescription("Старое описание");
        when(orderRepository.findById(1L)).thenReturn(Optional.of(order));

        Order data = new Order();
        data.setNotes("Заявка (моб. приложение)");
        data.getLines().add(rawLine("Предварительная оценка", 2000.0, 1));

        service.updateOrder(1L, data, java.util.Set.of("notes", "lines"));

        assertThat(order.getAssignee()).isSameAs(master);
        assertThat(order.getDevice()).isSameAs(device);
        assertThat(order.getDueDate()).isEqualTo(LocalDate.of(2026, 12, 20));
        assertThat(order.getWarrantyDays()).isEqualTo(90);
        assertThat(order.getMaterialCost()).isEqualByComparingTo("300");
        assertThat(order.getDeviceDescription()).as("описание не прислали — не трогаем").isEqualTo("Старое описание");
        assertThat(order.getNotes()).isEqualTo("Заявка (моб. приложение)");
        assertThat(order.getTotalPrice()).isEqualByComparingTo("2000");
    }

    // ── гарантийный случай ──

    @Test
    void createWarrantyClaim_copiesClientDeviceAndLinksParent() {
        ClientDevice device = new ClientDevice();
        device.setId(3L);
        Order parent = new Order("ФБ-100", client(1));
        parent.setId(1L);
        parent.setDevice(device);
        parent.setDeviceDescription("Замена матрицы");
        parent.setWarrantyDays(90);
        parent.setCompletedAt(LocalDateTime.now().minusDays(10));
        when(orderRepository.findById(1L)).thenReturn(Optional.of(parent));

        Order claim = service.createWarrantyClaim(1L);

        assertThat(claim.getWarrantyParentId()).isEqualTo(1L);
        assertThat(claim.getClient()).isSameAs(parent.getClient());
        assertThat(claim.getDevice()).isSameAs(device);
        assertThat(claim.getStatus()).isEqualTo("NEW");
        assertThat(claim.getDeviceDescription()).startsWith("Гарантийный случай по заказу № ФБ-100.");
        verify(history).record(eq(1L), eq(OrderEvent.Type.WARRANTY), contains("Оформлен гарантийный случай"));
    }

    @Test
    void createWarrantyClaim_refusesClaimOnAClaim() {
        Order claim = new Order("ФБ-200", client(1));
        claim.setWarrantyParentId(1L);
        when(orderRepository.findById(2L)).thenReturn(Optional.of(claim));

        assertThatThrownBy(() -> service.createWarrantyClaim(2L)).isInstanceOf(IllegalArgumentException.class);
    }

    // ── список и статистика ──

    @Test
    void getOrdersPage_normalizesNullStatusAndTrimsQuery() {
        Pageable pageable = PageRequest.of(0, 20);
        Page<OrderListItem> page = new PageImpl<>(List.of());
        when(orderRepository.searchOrders(eq(""), eq("фб-1"), isNull(), eq(false), any(), isNull(), isNull(), eq(pageable)))
                .thenReturn(page);

        Page<OrderListItem> result = service.getOrdersPage(null, "  фб-1  ", pageable);

        assertThat(result).isSameAs(page);
    }

    @Test
    void getOrdersPage_passesAssigneeAndOverdueFilters() {
        Pageable pageable = PageRequest.of(0, 20);
        when(orderRepository.searchOrders(any(), any(), any(), eq(true), any(), any(), any(), any()))
                .thenReturn(new PageImpl<>(List.of()));

        service.getOrdersPage("COMPLETED", null, 5L, true, null, null, pageable);

        verify(orderRepository).searchOrders(eq("COMPLETED"), eq(""), eq(5L), eq(true), eq(LocalDate.now()),
                isNull(), isNull(), eq(pageable));
    }

    @Test
    void getStatistics_usesDatabaseAggregates() {
        when(orderRepository.periodTotals(any(), any())).thenReturn(List.<Object[]>of(
                new Object[]{2L, new BigDecimal("4000.00"), new BigDecimal("1500.00"), new BigDecimal("300.00"), 1L}));
        when(orderRepository.partsCostBetween(any(), any())).thenReturn(new BigDecimal("700.00"));
        when(orderRepository.statsByAssignee(any(), any())).thenReturn(List.of(
                new Object[]{5L, "Петя", "petya", 1L, 1L, new BigDecimal("1000.00"), new BigDecimal("1000.00")},
                new Object[]{null, null, null, 1L, 0L, new BigDecimal("3000.00"), new BigDecimal("500.00")}));

        OrderStatistics stats = service.getStatistics(LocalDateTime.now().minusDays(30), LocalDateTime.now());

        assertThat(stats.getTotalOrders()).isEqualTo(2);
        assertThat(stats.getCompletedOrders()).isEqualTo(1);
        assertThat(stats.getTotalRevenue()).isEqualByComparingTo("4000");
        assertThat(stats.getTotalPaid()).isEqualByComparingTo("1500");
        assertThat(stats.getAverageOrderPrice()).isEqualByComparingTo("2000");
        assertThat(stats.getTotalPartsCost()).isEqualByComparingTo("700");
        assertThat(stats.getNetProfit()).isEqualByComparingTo("3000"); // 4000 − 300 − 700
        assertThat(stats.getByAssignee()).extracting(OrderStatistics.AssigneeStats::name)
                .containsExactly("Без мастера", "Петя"); // по выручке
    }

    @Test
    void getStatistics_groupsPaymentsByMethodLargestFirst() {
        when(orderRepository.periodTotals(any(), any())).thenReturn(List.<Object[]>of(new Object[]{0L, null, null, null, null}));
        when(paymentRepository.totalsByMethod(any(), any())).thenReturn(List.of(
                new Object[]{PaymentMethod.CASH, 2L, new BigDecimal("1500.50")},
                new Object[]{PaymentMethod.CARD, 1L, new BigDecimal("3000.00")}));

        OrderStatistics stats = service.getStatistics(LocalDateTime.now().minusDays(1), LocalDateTime.now());

        assertThat(stats.getByPaymentMethod()).extracting(OrderStatistics.MethodStats::label)
                .containsExactly("Карта", "Наличные");
        assertThat(stats.getPaymentsReceived()).isEqualByComparingTo("4500.50");
    }

    @Test
    void getStatistics_emptyPeriodIsAllZeros() {
        when(orderRepository.periodTotals(any(), any())).thenReturn(List.<Object[]>of(new Object[]{0L, null, null, null, null}));

        OrderStatistics stats = service.getStatistics(LocalDateTime.now().minusDays(1), LocalDateTime.now());

        assertThat(stats.getTotalOrders()).isZero();
        assertThat(stats.getTotalRevenue()).isEqualByComparingTo("0");
        assertThat(stats.getAverageOrderPrice()).isEqualByComparingTo("0");
        assertThat(stats.getNetProfit()).isEqualByComparingTo("0");
    }
}
