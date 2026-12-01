package com.rembyte;

import com.rembyte.model.AppUser;
import com.rembyte.model.Client;
import com.rembyte.model.ClientDevice;
import com.rembyte.model.Money;
import com.rembyte.model.Order;
import com.rembyte.model.PartItem;
import com.rembyte.model.PartLot;
import com.rembyte.repository.AppUserRepository;
import com.rembyte.repository.ClientDeviceRepository;
import com.rembyte.repository.ClientRepository;
import com.rembyte.repository.OrderRepository;
import com.rembyte.repository.PartItemRepository;
import com.rembyte.repository.PartLotRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.LocalDateTime;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.anonymous;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Смок-тест поверх реального Spring-контекста (не моки): бьёт по ключевым
 * GET-эндпоинтам после создания настоящих данных через репозитории.
 * <p>
 * Цель — ловить то, что обычные Mockito-тесты сервисов принципиально не
 * видят: ошибки при СЕРИАЛИЗАЦИИ ответа в JSON, когда транзакция уже
 * закрыта ({@code spring.jpa.open-in-view=false} — см. class-level javadoc
 * в {@code GlobalExceptionHandler} и историю в памяти проекта: без entity
 * graph на LAZY-связь, которую читает незащищённый {@code @JsonIgnore}
 * геттер, это 400/500 "LazyInitializationException" на живом сервере,
 * а 184 существующих юнит-теста этого не замечают, потому что мок не
 * воспроизводит реальное закрытие Hibernate-сессии).
 * <p>
 * Намеренно НЕ {@code @Transactional} — тестовая транзакция держала бы
 * сессию открытой на весь метод теста, включая вызовы MockMvc, и маскировала
 * бы ровно тот баг, для которого этот тест написан. Данные остаются в
 * H2 in-memory базе до конца контекста — не страшно, БД разовая для теста.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@WithMockUser(roles = "ADMIN")
class ApiSmokeTest {

    @Autowired MockMvc mockMvc;
    @Autowired ClientRepository clientRepository;
    @Autowired OrderRepository orderRepository;
    @Autowired PartItemRepository partItemRepository;
    @Autowired PartLotRepository partLotRepository;
    @Autowired AppUserRepository userRepository;
    @Autowired ClientDeviceRepository deviceRepository;

    @Test
    void ordersClientsAndPartsListingsSerializeWithoutError() throws Exception {
        Client client = new Client("Smoke Client", "+79995550011");
        client = clientRepository.save(client);

        Order order = new Order();
        order.setOrderNumber("SMOKE-1");
        order.setClient(client);
        order = orderRepository.save(order);

        PartLot lot = new PartLot("Smoke Lot");
        lot = partLotRepository.save(lot);
        PartItem item = new PartItem();
        item.setTitle("Smoke Part");
        item.setLot(lot);
        partItemRepository.save(item);

        mockMvc.perform(get("/api/clients")).andExpect(status().isOk());
        mockMvc.perform(get("/api/clients/page")).andExpect(status().isOk());
        mockMvc.perform(get("/api/clients/{id}", client.getId())).andExpect(status().isOk());

        mockMvc.perform(get("/api/orders")).andExpect(status().isOk());
        mockMvc.perform(get("/api/orders/page")).andExpect(status().isOk());
        mockMvc.perform(get("/api/orders/{id}", order.getId())).andExpect(status().isOk());

        // Основной регресс, ради которого написан весь этот тест: деталь
        // в лоте должна сериализоваться и в списках, и по отдельности.
        mockMvc.perform(get("/api/parts")).andExpect(status().isOk());
        mockMvc.perform(get("/api/parts/{id}", item.getId())).andExpect(status().isOk());
        mockMvc.perform(get("/api/parts?status=IN_STOCK")).andExpect(status().isOk());
        mockMvc.perform(get("/api/parts/lots")).andExpect(status().isOk());
        mockMvc.perform(get("/api/parts/lots/{id}", lot.getId())).andExpect(status().isOk());
    }

    /**
     * Заказ со всеми новыми связями (мастер, устройство, деталь со склада)
     * сериализуется во всех ответах; новые эндпоинты отвечают на реальном контексте.
     */
    @Test
    @WithMockUser(username = "admin", roles = "ADMIN")
    void fullWorkflowEndpointsSerializeWithLazyRelations() throws Exception {
        Client client = clientRepository.save(new Client("Smoke Workflow", "+7 (999) 555-12-34"));
        AppUser master = userRepository.findByUsername("admin").orElseThrow();

        ClientDevice device = new ClientDevice();
        device.setClient(client);
        device.setKind("Ноутбук");
        device.setModel("Smoke Book");
        device.setSerialNumber("SMK-001");
        device = deviceRepository.save(device);

        PartItem ssd = new PartItem();
        ssd.setTitle("Smoke SSD");
        ssd.setPurchasePrice(Money.of(1500));
        ssd = partItemRepository.save(ssd);

        String created = mockMvc.perform(post("/api/orders").contentType(MediaType.APPLICATION_JSON).content("""
                {"client":{"id":%d},"deviceDescription":"Не включается","assigneeId":%d,"deviceId":%d,
                 "dueDate":"%s","warrantyDays":30,
                 "lines":[{"name":"Диагностика","unitPrice":500,"quantity":1},{"partItemId":%d,"unitPrice":2500}]}
                """.formatted(client.getId(), master.getId(), device.getId(), LocalDate.now().minusDays(1), ssd.getId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.assigneeId").value(master.getId()))
                .andExpect(jsonPath("$.deviceLabel").value("Ноутбук · Smoke Book · S/N SMK-001"))
                .andExpect(jsonPath("$.totalPrice").value(3000.0))
                .andExpect(jsonPath("$.partsCost").value(1500.0))
                .andExpect(jsonPath("$.overdue").value(true))
                .andReturn().getResponse().getContentAsString();
        long orderId = ((Number) com.jayway.jsonpath.JsonPath.read(created, "$.id")).longValue();
        String number = com.jayway.jsonpath.JsonPath.read(created, "$.orderNumber");

        // деталь ушла со склада
        mockMvc.perform(get("/api/parts/{id}", ssd.getId())).andExpect(jsonPath("$.status").value("USED"));

        // все представления заказа сериализуются без LazyInitializationException
        mockMvc.perform(get("/api/orders/{id}", orderId)).andExpect(status().isOk())
                .andExpect(jsonPath("$.assigneeName").exists())
                .andExpect(jsonPath("$.lines[1].partItemId").value(ssd.getId()));
        mockMvc.perform(get("/api/orders/number/{n}", number)).andExpect(status().isOk());
        mockMvc.perform(get("/api/orders/client/{id}", client.getId())).andExpect(status().isOk());
        mockMvc.perform(get("/api/orders")).andExpect(status().isOk());
        mockMvc.perform(get("/api/orders/page?assignee=me&overdue=true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].orderNumber").value(number));
        mockMvc.perform(get("/api/orders/page?q=smk-001")).andExpect(jsonPath("$.totalElements").value(1));

        mockMvc.perform(post("/api/orders/{id}/payment?amount=1000.10&method=CARD", orderId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.paidAmount").value(1000.1));
        mockMvc.perform(put("/api/orders/{id}/status?status=COMPLETED", orderId)).andExpect(status().isOk());
        mockMvc.perform(put("/api/orders/{id}/status?status=NOPE", orderId)).andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/orders/{id}/history", orderId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].type").value("STATUS"))
                .andExpect(jsonPath("$[0].username").value("admin"));

        mockMvc.perform(get("/api/orders/{id}/warranty", orderId))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF));
        mockMvc.perform(post("/api/orders/{id}/warranty-claim", orderId))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.warrantyParentId").value(orderId));

        LocalDateTime from = LocalDateTime.now().minusDays(1);
        LocalDateTime to = LocalDateTime.now().plusDays(1);
        mockMvc.perform(get("/api/orders/statistics").param("from", from.toString()).param("to", to.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalPartsCost").value(1500.0));
        mockMvc.perform(get("/api/dashboard/summary")).andExpect(status().isOk());
        mockMvc.perform(get("/api/reminders")).andExpect(status().isOk()).andExpect(jsonPath("$.overdueOrders").isArray());
        mockMvc.perform(get("/api/staff")).andExpect(status().isOk()).andExpect(jsonPath("$[0].password").doesNotExist());
        mockMvc.perform(get("/api/users")).andExpect(status().isOk())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("password"))));

        mockMvc.perform(get("/api/export/orders.csv")).andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith("text/csv"));
        mockMvc.perform(get("/api/export/clients.csv")).andExpect(status().isOk());
        mockMvc.perform(get("/api/export/statistics.csv").param("from", from.toString()).param("to", to.toString()))
                .andExpect(status().isOk());

        // убрать деталь из заказа — вернётся на склад
        long partLineId = ((Number) com.jayway.jsonpath.JsonPath.read(
                mockMvc.perform(get("/api/orders/{id}", orderId)).andReturn().getResponse().getContentAsString(),
                "$.lines[1].id")).longValue();
        mockMvc.perform(delete("/api/orders/{id}/lines/{lineId}", orderId, partLineId)).andExpect(status().isOk());
        mockMvc.perform(get("/api/parts/{id}", ssd.getId())).andExpect(jsonPath("$.status").value("IN_STOCK"));

        // публичная проверка статуса — без входа
        mockMvc.perform(post("/public/order-status").with(anonymous()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"phone\":\"1234\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.statusLabel").value("Завершен"))
                .andExpect(jsonPath("$.warrantyActive").value(true))
                .andExpect(jsonPath("$.clientName").doesNotExist());
        mockMvc.perform(post("/public/order-status").with(anonymous()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"phone\":\"0000\"}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/status").with(anonymous())).andExpect(status().isOk());
    }

    /**
     * CSRF: браузерный запрос (есть Origin/Sec-Fetch-Site) без токена — 403, с
     * токеном — проходит; нативное приложение (без этих заголовков) — проходит
     * как раньше.
     */
    @Test
    void csrfRequiredForBrowserApiRequestsButNotForNativeClients() throws Exception {
        String body = "{\"text\":\"Перезвонить\"}";

        mockMvc.perform(post("/api/reminders").contentType(MediaType.APPLICATION_JSON).content(body)
                        .header("Origin", "https://evil.example").header("Sec-Fetch-Site", "cross-site"))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/reminders").contentType(MediaType.APPLICATION_JSON).content(body)
                        .header("Origin", "http://localhost").header("Sec-Fetch-Site", "same-origin")
                        .with(csrf()))
                .andExpect(status().isCreated());

        // мобильное приложение: ни Origin, ни Sec-Fetch-* — токен не нужен
        mockMvc.perform(post("/api/reminders").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());

        // формы и админка вне /api — токен нужен всегда (восстановление бэкапа и т.п.)
        mockMvc.perform(post("/admin/backup/store")).andExpect(status().isForbidden());
    }

    /** Удалять клиентов, заказы и платежи может только администратор. */
    @Test
    @WithMockUser(username = "operator", roles = "OPERATOR")
    void operatorCannotDeleteOrdersPaymentsOrClients() throws Exception {
        Client client = clientRepository.save(new Client("Не удалять", "+79995550099"));
        Order order = new Order();
        order.setOrderNumber("SMOKE-ROLE-1");
        order.setClient(client);
        order = orderRepository.save(order);

        mockMvc.perform(delete("/api/orders/{id}", order.getId())).andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/orders/{id}/payments/{p}", order.getId(), 1L)).andExpect(status().isForbidden());
        mockMvc.perform(delete("/api/clients/{id}", client.getId())).andExpect(status().isForbidden());
        mockMvc.perform(get("/h2-console/")).andExpect(status().isForbidden());
        // а работать с заказом оператор может
        mockMvc.perform(get("/api/orders/{id}", order.getId())).andExpect(status().isOk());
        org.assertj.core.api.Assertions.assertThat(orderRepository.findById(order.getId())).isPresent();
    }

    /** Корень сайта ведёт на панель управления (отдельная «Главная» убрана). */
    @Test
    void rootRedirectsToDashboard() throws Exception {
        mockMvc.perform(get("/"))
                .andExpect(status().is3xxRedirection())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl("/dashboard"));
    }
}
