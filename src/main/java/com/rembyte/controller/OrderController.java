package com.rembyte.controller;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.rembyte.model.Order;
import com.rembyte.model.OrderEvent;
import com.rembyte.model.OrderLine;
import com.rembyte.model.Payment;
import com.rembyte.model.PaymentMethod;
import com.rembyte.service.AcceptanceActService;
import com.rembyte.service.AppUserService;
import com.rembyte.service.FileStorageService;
import com.rembyte.service.OrderListItem;
import com.rembyte.service.OrderService;
import com.rembyte.service.OrderStatistics;
import com.rembyte.service.WarrantyCardService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.web.PageableDefault;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * REST контроллер для управления заказами
 */
@RestController
@RequestMapping("/api/orders")
@CrossOrigin(origins = "*")
public class OrderController {
    private final OrderService orderService;
    private final FileStorageService fileStorageService;
    private final AcceptanceActService acceptanceActService;
    private final WarrantyCardService warrantyCardService;
    private final AppUserService userService;
    private final ObjectMapper objectMapper;

    public OrderController(OrderService orderService,
                          FileStorageService fileStorageService,
                          AcceptanceActService acceptanceActService,
                          WarrantyCardService warrantyCardService,
                          AppUserService userService,
                          ObjectMapper objectMapper) {
        this.orderService = orderService;
        this.fileStorageService = fileStorageService;
        this.acceptanceActService = acceptanceActService;
        this.warrantyCardService = warrantyCardService;
        this.userService = userService;
        this.objectMapper = objectMapper;
    }

    @PostMapping
    public ResponseEntity<?> createOrder(@RequestBody Order order) {
        return handle(() -> ResponseEntity.status(HttpStatus.CREATED).body(orderService.createOrder(order)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Order> getOrder(@PathVariable Long id) {
        return orderService.getOrderById(id)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    @GetMapping
    public ResponseEntity<List<Order>> getAllOrders() {
        return ResponseEntity.ok(orderService.getAllOrders());
    }

    /**
     * Списочная страница заказов (таблица /orders): пагинация + фильтры на
     * сервере, а не загрузка всей таблицы в браузер.
     *
     * @param assignee {@code me} — мои заказы, число — id мастера, пусто — все
     * @param overdue  только просроченные (срок прошёл, заказ в работе)
     */
    @GetMapping("/page")
    public ResponseEntity<Page<OrderListItem>> getOrdersPage(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String assignee,
            @RequestParam(defaultValue = "false") boolean overdue,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to,
            @PageableDefault(size = 20, sort = "createdAt", direction = org.springframework.data.domain.Sort.Direction.DESC) Pageable pageable) {
        return ResponseEntity.ok(orderService.getOrdersPage(status, q, resolveAssignee(assignee), overdue, from, to, pageable));
    }

    @GetMapping("/client/{clientId}")
    public ResponseEntity<List<Order>> getClientOrders(@PathVariable Long clientId) {
        return ResponseEntity.ok(orderService.getClientOrders(clientId));
    }

    @GetMapping("/number/{orderNumber}")
    public ResponseEntity<Order> getOrderByNumber(@PathVariable String orderNumber) {
        return orderService.findByOrderNumber(orderNumber)
                .map(ResponseEntity::ok)
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Частичное обновление: меняются только поля, присланные в JSON. Веб-форма
     * шлёт все поля; мобильные приложения — только заметки, описание и строки,
     * и их правка не должна стирать мастера, срок, устройство и гарантию.
     */
    @PutMapping("/{id}")
    public ResponseEntity<?> updateOrder(@PathVariable Long id, @RequestBody JsonNode body) {
        return handle(() -> {
            Order orderData;
            try {
                orderData = objectMapper.treeToValue(body, Order.class);
            } catch (JsonProcessingException e) {
                throw new IllegalArgumentException("Некорректные данные заказа: " + e.getOriginalMessage());
            }
            Set<String> present = new HashSet<>();
            body.fieldNames().forEachRemaining(present::add);
            return ResponseEntity.ok(orderService.updateOrder(id, orderData, present));
        });
    }

    @PutMapping("/{id}/status")
    public ResponseEntity<?> updateOrderStatus(@PathVariable Long id,
                                               @RequestParam String status,
                                               @RequestParam(required = false) String comment) {
        return handle(() -> ResponseEntity.ok(orderService.updateOrderStatus(id, status, comment)));
    }

    /** Добавить позицию: услугу, разовую работу или деталь со склада ({@code partItemId}). */
    @PostMapping("/{id}/lines")
    public ResponseEntity<?> addLine(@PathVariable Long id, @RequestBody OrderLine line) {
        return handle(() -> ResponseEntity.ok(orderService.addLine(id, line)));
    }

    @PutMapping("/{id}/lines/{lineId}")
    public ResponseEntity<?> updateLine(@PathVariable Long id,
                                       @PathVariable Long lineId,
                                       @RequestBody OrderLine line) {
        return handle(() -> ResponseEntity.ok(orderService.updateLine(id, lineId, line)));
    }

    @DeleteMapping("/{id}/lines/{lineId}")
    public ResponseEntity<?> deleteLine(@PathVariable Long id, @PathVariable Long lineId) {
        return handle(() -> ResponseEntity.ok(orderService.removeLine(id, lineId)));
    }

    @PostMapping("/{id}/payment")
    public ResponseEntity<?> addPayment(@PathVariable Long id, @RequestParam BigDecimal amount,
                                        @RequestParam(required = false) PaymentMethod method) {
        return handle(() -> ResponseEntity.ok(orderService.addPayment(id, amount, method)));
    }

    @GetMapping("/{id}/payments")
    public ResponseEntity<List<Payment>> getPayments(@PathVariable Long id) {
        return ResponseEntity.ok(orderService.getPayments(id));
    }

    /** Удаление платежа меняет деньги задним числом — только администратору. */
    @PreAuthorize("hasRole('ADMIN')")
    @DeleteMapping("/{id}/payments/{paymentId}")
    public ResponseEntity<?> deletePayment(@PathVariable Long id, @PathVariable Long paymentId) {
        return handle(() -> ResponseEntity.ok(orderService.deletePayment(id, paymentId)));
    }

    /** История изменений заказа, новые сверху. */
    @GetMapping("/{id}/history")
    public ResponseEntity<List<OrderEvent>> getHistory(@PathVariable Long id) {
        return ResponseEntity.ok(orderService.getHistory(id));
    }

    @PostMapping(value = "/{id}/attachments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<?> uploadAttachments(@PathVariable Long id,
                                               @RequestParam("files") MultipartFile[] files) {
        try {
            FileStorageService.UploadResult uploaded = fileStorageService.saveOrderAttachments(id, files);
            return ResponseEntity.ok(orderService.addAttachmentUrls(id, uploaded.photoUrls(), uploaded.videoUrls(), uploaded.fileUrls()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (RuntimeException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("Заказ не найден");
        }
    }

    @DeleteMapping("/{id}/attachments")
    public ResponseEntity<?> deleteAttachment(@PathVariable Long id,
                                              @RequestParam("url") String attachmentUrl) {
        try {
            fileStorageService.deleteOrderAttachment(id, attachmentUrl);
            return ResponseEntity.ok(orderService.removeAttachmentUrl(id, attachmentUrl));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(e.getMessage());
        } catch (RuntimeException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(e.getMessage());
        }
    }

    /**
     * Акт приёма оборудования в ремонт (PDF). Формируется по актуальным данным
     * заказа и сохраняется в заказ как вложение (одна копия, перезаписывается).
     */
    @GetMapping("/{id}/act")
    public ResponseEntity<byte[]> acceptanceAct(@PathVariable Long id) {
        try {
            byte[] pdf = acceptanceActService.renderAndStore(id);
            return pdfResponse(pdf, "acceptance-act.pdf");
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        }
    }

    /** Гарантийный талон (PDF) по завершённому заказу с указанным сроком гарантии. */
    @GetMapping("/{id}/warranty")
    public ResponseEntity<?> warrantyCard(@PathVariable Long id) {
        try {
            return pdfResponse(warrantyCardService.renderAndStore(id), "warranty-card.pdf");
        } catch (IllegalArgumentException e) {
            return ResponseEntity.notFound().build();
        } catch (IllegalStateException e) {
            return ResponseEntity.status(HttpStatus.CONFLICT)
                    .contentType(MediaType.TEXT_PLAIN)
                    .body(e.getMessage());
        }
    }

    /** Оформить гарантийный случай: новый заказ со ссылкой на этот. */
    @PostMapping("/{id}/warranty-claim")
    public ResponseEntity<?> warrantyClaim(@PathVariable Long id) {
        return handle(() -> ResponseEntity.status(HttpStatus.CREATED).body(orderService.createWarrantyClaim(id)));
    }

    @GetMapping("/statistics")
    public ResponseEntity<OrderStatistics> getStatistics(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to) {
        return ResponseEntity.ok(orderService.getStatistics(from, to));
    }

    /** Удаление заказа (с платежами и историей) — только администратору. */
    @PreAuthorize("hasRole('ADMIN')")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> deleteOrder(@PathVariable Long id) {
        orderService.deleteOrder(id);
        return ResponseEntity.noContent().build();
    }

    // ── вспомогательное ──

    /** {@code me} → id текущего пользователя; число → id; пусто → без фильтра. */
    private Long resolveAssignee(String assignee) {
        return userService.resolveAssigneeFilter(assignee);
    }

    /**
     * Ошибки валидации (деталь недоступна, чужое устройство, неизвестный статус)
     * — 400 с текстом для пользователя; «не найдено» — 404.
     */
    private static ResponseEntity<?> handle(Supplier<ResponseEntity<?>> action) {
        try {
            return action.get();
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
        } catch (RuntimeException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", String.valueOf(e.getMessage())));
        }
    }

    private static ResponseEntity<byte[]> pdfResponse(byte[] pdf, String filename) {
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, "inline; filename=\"" + filename + "\"")
                .body(pdf);
    }
}
