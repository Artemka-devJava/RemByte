package com.rembyte.repository;

import com.rembyte.model.AppUser;
import com.rembyte.model.Client;
import com.rembyte.model.ClientDevice;
import com.rembyte.model.Money;
import com.rembyte.model.Order;
import com.rembyte.service.OrderListItem;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.autoconfigure.orm.jpa.TestEntityManager;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Проверяет постраничные JPQL-запросы (Order/Client) на реальной БД (H2), а не
 * на моках — сюда, например, попала бы ошибка приоритета AND/OR в WHERE
 * (найдена и исправлена при разработке {@link ClientRepository#searchPage}).
 */
@DataJpaTest
@ActiveProfiles("test")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class ListPaginationRepositoryTest {

    @Autowired private TestEntityManager em;
    @Autowired private OrderRepository orderRepository;
    @Autowired private ClientRepository clientRepository;

    private Client persistClient(String name, String phone, boolean archived) {
        Client c = new Client(name, phone);
        if (archived) c.setArchivedAt(LocalDateTime.now());
        return em.persistFlushFind(c);
    }

    private Order persistOrder(String number, Client client, String status, String device) {
        Order o = new Order(number, client);
        o.setStatus(status);
        o.setDeviceDescription(device);
        o.setTotalPrice(Money.of(1000.0));
        o.setPaidAmount(Money.of(500.0));
        return em.persistFlushFind(o);
    }

    // ── Client.searchPage: приоритет AND/OR в mode+q ──────────

    @Test
    void clientSearchPage_activeMode_stillAppliesQueryFilter() {
        persistClient("Иван Петров", "+79990000001", false);
        persistClient("Сергей Иванов", "+79990000002", false);
        persistClient("Мария Сидорова", "+79990000003", true); // архивная — не должна попасть

        Page<Client> page = clientRepository.searchPage("active", "иван", PageRequest.of(0, 20));

        assertThat(page.getContent()).extracting(Client::getName).containsExactlyInAnyOrder("Иван Петров", "Сергей Иванов");
    }

    @Test
    void clientSearchPage_archivedMode_onlyReturnsArchived() {
        persistClient("Активный", "+79990000011", false);
        Client archived = persistClient("Архивный", "+79990000012", true);

        Page<Client> page = clientRepository.searchPage("archived", "", PageRequest.of(0, 20));

        assertThat(page.getContent()).extracting(Client::getId).containsExactly(archived.getId());
    }

    @Test
    void clientSearchPage_allMode_ignoresArchivedFlagButStillFilters() {
        persistClient("Ольга Кузнецова", "+79990000021", false);
        persistClient("Пётр Кузнецов", "+79990000022", true);
        persistClient("Не совпадает", "+79990000023", false);

        Page<Client> page = clientRepository.searchPage("all", "кузнец", PageRequest.of(0, 20));

        assertThat(page.getContent()).extracting(Client::getName)
                .containsExactlyInAnyOrder("Ольга Кузнецова", "Пётр Кузнецов");
        assertThat(page.getTotalElements()).isEqualTo(2);
    }

    @Test
    void clientSearchPage_respectsPageSize() {
        for (int i = 0; i < 5; i++) persistClient("Клиент " + i, "+7999000" + (1000 + i), false);

        Page<Client> page = clientRepository.searchPage("active", "", PageRequest.of(0, 2));

        assertThat(page.getContent()).hasSize(2);
        assertThat(page.getTotalElements()).isEqualTo(5);
        assertThat(page.getTotalPages()).isEqualTo(3);
    }

    // ── Order.searchOrders: статус + поиск + без коллекции lines ──

    private Page<OrderListItem> search(String status, String q) {
        return orderRepository.searchOrders(status, q, null, false, LocalDate.now(), null, null, PageRequest.of(0, 20));
    }

    @Test
    void orderSearchOrders_filtersByStatusAndSearchText() {
        Client client = persistClient("Алексей Смирнов", "+79990000031", false);
        persistOrder("ФБ-100", client, "NEW", "Ноутбук");
        persistOrder("ФБ-101", client, "COMPLETED", "Телефон");

        assertThat(search("COMPLETED", "").getContent()).extracting(OrderListItem::orderNumber).containsExactly("ФБ-101");
        assertThat(search("", "смирнов").getContent()).hasSize(2);
        assertThat(search("", "фб-100").getContent()).extracting(OrderListItem::orderNumber).containsExactly("ФБ-100");
    }

    @Test
    void orderSearchOrders_projectionCarriesClientAndMoneyFields() {
        Client client = persistClient("Дарья Волкова", "+79990000041", false);
        persistOrder("ФБ-200", client, "NEW", "ПК");

        OrderListItem item = search("", "").getContent().get(0);

        assertThat(item.clientId()).isEqualTo(client.getId());
        assertThat(item.clientName()).isEqualTo("Дарья Волкова");
        assertThat(item.clientPhone()).isEqualTo("+79990000041");
        assertThat(item.totalPrice()).isEqualByComparingTo("1000");
        assertThat(item.paidAmount()).isEqualByComparingTo("500");
        assertThat(item.balance()).isEqualByComparingTo("500");
    }

    // ── новые фильтры: мастер, просрочка, период, поиск по устройству ──

    @Test
    void orderSearchOrders_filtersByAssigneeOverdueAndPeriod() {
        AppUser master = em.persistFlushFind(new AppUser("master1", "{noop}x", "OPERATOR", "Мастер Петя"));
        Client client = persistClient("Клиент Фильтров", "+79990000051", false);

        Order mine = persistOrder("ФБ-301", client, "IN_PROGRESS", "Мой, просрочен");
        mine.setAssignee(master);
        mine.setDueDate(LocalDate.now().minusDays(2));
        em.persistAndFlush(mine);

        Order lateButReady = persistOrder("ФБ-302", client, "READY", "Готов, срок прошёл");
        lateButReady.setDueDate(LocalDate.now().minusDays(5));
        em.persistAndFlush(lateButReady);

        Order old = persistOrder("ФБ-303", client, "NEW", "Старый");
        old.setCreatedAt(LocalDateTime.now().minusYears(1));
        em.persistAndFlush(old);

        Page<OrderListItem> byMaster = orderRepository.searchOrders("", "", master.getId(), false,
                LocalDate.now(), null, null, PageRequest.of(0, 20));
        assertThat(byMaster.getContent()).extracting(OrderListItem::orderNumber).containsExactly("ФБ-301");
        assertThat(byMaster.getContent().get(0).assigneeName()).isEqualTo("Мастер Петя");

        Page<OrderListItem> overdue = orderRepository.searchOrders("", "", null, true,
                LocalDate.now(), null, null, PageRequest.of(0, 20));
        assertThat(overdue.getContent()).extracting(OrderListItem::orderNumber)
                .as("готовый заказ с прошедшим сроком — не просрочка").containsExactly("ФБ-301");
        assertThat(overdue.getContent().get(0).overdue()).isTrue();

        Page<OrderListItem> lastMonth = orderRepository.searchOrders("", "клиент фильтров", null, false,
                LocalDate.now(), LocalDateTime.now().minusMonths(1), null, PageRequest.of(0, 20));
        assertThat(lastMonth.getContent()).extracting(OrderListItem::orderNumber)
                .containsExactlyInAnyOrder("ФБ-301", "ФБ-302");

        assertThat(orderRepository.findOverdue(LocalDate.now(), PageRequest.of(0, 10)))
                .extracting(OrderListItem::orderNumber).containsExactly("ФБ-301");
    }

    @Test
    void orderSearchOrders_findsByDeviceSerialAndModel() {
        Client client = persistClient("Владелец Ноутбука", "+79990000061", false);
        ClientDevice device = new ClientDevice();
        device.setClient(client);
        device.setKind("Ноутбук");
        device.setModel("ThinkPad T480");
        device.setSerialNumber("PF-1A2B3C");
        device = em.persistFlushFind(device);

        Order o = persistOrder("ФБ-401", client, "NEW", "Не заряжается");
        o.setDevice(device);
        em.persistAndFlush(o);
        persistOrder("ФБ-402", client, "NEW", "Другой");

        assertThat(search("", "pf-1a2b").getContent()).extracting(OrderListItem::orderNumber).containsExactly("ФБ-401");
        assertThat(search("", "thinkpad").getContent()).extracting(OrderListItem::orderNumber).containsExactly("ФБ-401");
    }

    // ── агрегаты статистики и дашборда (считает БД) ──

    @Test
    void aggregates_periodTotalsByAssigneeUnpaidAndClients() {
        AppUser master = em.persistFlushFind(new AppUser("master2", "{noop}x", "OPERATOR", null));
        Client client = persistClient("Агрегат", "+79990000071", false);

        Order a = persistOrder("ФБ-501", client, "COMPLETED", "a"); // 1000 / 500
        a.setAssignee(master);
        a.setMaterialCost(Money.of(100));
        em.persistAndFlush(a);
        Order b = persistOrder("ФБ-502", client, "NEW", "b");        // без мастера
        b.setTotalPrice(Money.of("0.10"));
        b.setPaidAmount(Money.of("0.20"));                          // 0.10 / 0.20 — переплата, не долг
        em.persistAndFlush(b);

        LocalDateTime from = LocalDateTime.now().minusDays(1);
        LocalDateTime to = LocalDateTime.now().plusDays(1);

        Object[] totals = orderRepository.periodTotals(from, to).get(0);
        assertThat(((Number) totals[0]).longValue()).isEqualTo(2);
        assertThat(new java.math.BigDecimal(totals[1].toString())).isEqualByComparingTo("1000.10");
        assertThat(new java.math.BigDecimal(totals[2].toString())).isEqualByComparingTo("500.20");
        assertThat(new java.math.BigDecimal(totals[3].toString())).isEqualByComparingTo("100");
        assertThat(((Number) totals[4]).longValue()).isEqualTo(1);

        assertThat(orderRepository.statsByAssignee(from, to)).hasSize(2); // мастер + «без мастера»

        assertThat(orderRepository.findUnpaid(PageRequest.of(0, 5)))
                .extracting(OrderListItem::orderNumber).containsExactly("ФБ-501");

        Object[] byClient = orderRepository.totalsByClient().stream()
                .filter(r -> ((Number) r[0]).longValue() == client.getId()).findFirst().orElseThrow();
        assertThat(((Number) byClient[1]).longValue()).isEqualTo(2);
        assertThat(new java.math.BigDecimal(byClient[3].toString())).as("долг без учёта переплаты")
                .isEqualByComparingTo("500");

        assertThat(orderRepository.countByStatus()).isNotEmpty();
        assertThat(orderRepository.partsCostBetween(from, to)).isNull(); // деталей нет — SUM пустой
    }
}
