package com.rembyte.controller;

import com.rembyte.service.FileStorageService;
import com.rembyte.service.PublicOrderStatusService;
import com.rembyte.service.PublicPhotoLinkService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Публичный API страницы «Статус ремонта» (/status). Без входа в систему.
 */
@RestController
public class PublicOrderStatusController {

    private final PublicOrderStatusService service;
    private final PublicPhotoLinkService photoLinks;
    private final FileStorageService fileStorage;

    public PublicOrderStatusController(PublicOrderStatusService service,
                                       PublicPhotoLinkService photoLinks,
                                       FileStorageService fileStorage) {
        this.service = service;
        this.photoLinks = photoLinks;
        this.fileStorage = fileStorage;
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

    /**
     * Фото заказа для клиента. Доступно только по подписанной ссылке, которую
     * выдаёт {@link #lookup} после проверки номера заказа и телефона — сам по
     * себе {@code /uploads/orders/**} остаётся закрытым.
     */
    @GetMapping("/public/order-photo/{orderId}/{storedName}")
    public ResponseEntity<byte[]> photo(@PathVariable Long orderId,
                                        @PathVariable String storedName,
                                        @RequestParam(required = false) Long exp,
                                        @RequestParam(required = false) String sig,
                                        HttpServletRequest request) {
        if (!photoLinks.verify(orderId, storedName, exp, sig)) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        try {
            FileStorageService.StoredAttachment attachment =
                    fileStorage.loadOrderAttachment(orderId, storedName);
            return HttpCaching.respond(request, storedName,
                    resolveMediaType(attachment.contentType()), attachment.content());
        } catch (RuntimeException e) {
            return ResponseEntity.notFound().build();
        }
    }

    private static MediaType resolveMediaType(String contentType) {
        try {
            return MediaType.parseMediaType(contentType);
        } catch (Exception ignored) {
            return MediaType.APPLICATION_OCTET_STREAM;
        }
    }
}
