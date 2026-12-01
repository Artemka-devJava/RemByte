package com.rembyte.controller;

import com.rembyte.service.AppUserService;
import com.rembyte.service.ExportService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Выгрузка в Excel (CSV с BOM и «;» — открывается двойным щелчком в русском Excel).
 */
@RestController
@RequestMapping("/api/export")
public class ExportController {

    private static final MediaType CSV = new MediaType("text", "csv", java.nio.charset.StandardCharsets.UTF_8);

    private final ExportService exportService;
    private final AppUserService userService;

    public ExportController(ExportService exportService, AppUserService userService) {
        this.exportService = exportService;
        this.userService = userService;
    }

    /** Заказы под теми же фильтрами, что и таблица /orders. */
    @GetMapping("/orders.csv")
    public ResponseEntity<byte[]> orders(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String assignee,
            @RequestParam(defaultValue = "false") boolean overdue,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to) {
        return csv("orders", exportService.orders(status, q, resolveAssignee(assignee), overdue, from, to));
    }

    @GetMapping("/clients.csv")
    public ResponseEntity<byte[]> clients(@RequestParam(required = false) String mode,
                                          @RequestParam(required = false) String q) {
        return csv("clients", exportService.clients(mode, q));
    }

    @GetMapping("/statistics.csv")
    public ResponseEntity<byte[]> statistics(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) LocalDateTime to) {
        return csv("statistics", exportService.statistics(from, to));
    }

    private static ResponseEntity<byte[]> csv(String name, byte[] body) {
        String filename = name + "-" + LocalDate.now() + ".csv";
        return ResponseEntity.ok()
                .contentType(CSV)
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + filename + "\"")
                .body(body);
    }

    private Long resolveAssignee(String assignee) {
        return userService.resolveAssigneeFilter(assignee);
    }
}
