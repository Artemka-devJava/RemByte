package com.rembyte.controller;

import com.rembyte.service.PublicOrderStatusService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Публичный API страницы «Статус ремонта» (/status). Без входа в систему.
 */
@RestController
public class PublicOrderStatusController {

    private final PublicOrderStatusService service;

    public PublicOrderStatusController(PublicOrderStatusService service) {
        this.service = service;
    }

    public record LookupRequest(String number, String phone) {}

    @PostMapping("/public/order-status")
    public ResponseEntity<?> lookup(@RequestBody LookupRequest body, HttpServletRequest request) {
        try {
            return service.lookup(body.number(), body.phone(), request.getRemoteAddr())
                    .<ResponseEntity<?>>map(ResponseEntity::ok)
                    .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND)
                            .body(Map.of("error", PublicOrderStatusService.NOT_FOUND)));
        } catch (PublicOrderStatusService.TooManyAttemptsException e) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(Map.of("error", e.getMessage()));
        }
    }
}
