package com.rembyte.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.util.UriUtils;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;

/**
 * Подписанные ссылки на фото заказа для публичной страницы «Статус ремонта».
 * <p>
 * Клиент не входит в систему, поэтому отдавать {@code /uploads/orders/**} без
 * авторизации нельзя: id заказов последовательные, и любой мог бы перебрать
 * чужие фото. Вместо этого после успешной проверки «номер заказа + 4 цифры
 * телефона» сервер выдаёт ссылки вида
 * {@code /public/order-photo/{id}/{файл}?exp=...&sig=...}, где {@code sig} —
 * HMAC-SHA256 от id, имени файла и срока действия.
 * <p>
 * Ссылка живёт ограниченное время ({@code fixbyte.public-status.photo-link-minutes},
 * по умолчанию 2 часа). Секрет можно задать переменной
 * {@code FIXBYTE_PUBLIC_PHOTO_SECRET}; если не задан — генерируется случайно при
 * старте (тогда после перезапуска старые ссылки перестают работать, что
 * безопасно: клиент просто обновит страницу).
 */
@Service
public class PublicPhotoLinkService {

    private static final String HMAC_ALGORITHM = "HmacSHA256";
    private static final int DEFAULT_TTL_MINUTES = 120;

    private final long ttlSeconds;
    private final byte[] secret;

    public PublicPhotoLinkService(
            @Value("${fixbyte.public-status.photo-link-minutes:120}") long ttlMinutes,
            @Value("${fixbyte.public-status.photo-secret:}") String configuredSecret) {
        this.ttlSeconds = Math.max(1, ttlMinutes > 0 ? ttlMinutes : DEFAULT_TTL_MINUTES) * 60;
        this.secret = secretBytes(configuredSecret);
    }

    private static byte[] secretBytes(String configured) {
        if (configured != null && !configured.isBlank()) {
            return configured.getBytes(StandardCharsets.UTF_8);
        }
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        return random;
    }

    /** Готовая ссылка на фото (путь, без хоста) — вставляется в ответ публичного API. */
    public String link(long orderId, String storedName) {
        long expiresAt = Instant.now().getEpochSecond() + ttlSeconds;
        return "/public/order-photo/" + orderId + "/"
                + UriUtils.encodePathSegment(storedName, StandardCharsets.UTF_8)
                + "?exp=" + expiresAt + "&sig=" + sign(orderId, storedName, expiresAt);
    }

    /** Проверка ссылки: срок не истёк и подпись совпадает. */
    public boolean verify(long orderId, String storedName, Long expiresAt, String signature) {
        return verify(orderId, storedName, expiresAt, signature, Instant.now().getEpochSecond());
    }

    /** То же с явным «текущим временем» — чтобы тесты могли проверить истечение без ожидания. */
    boolean verify(long orderId, String storedName, Long expiresAt, String signature, long nowEpochSeconds) {
        if (expiresAt == null || signature == null || signature.isBlank()) return false;
        if (storedName == null || storedName.isBlank()) return false;
        if (nowEpochSeconds > expiresAt) return false;
        String expected = sign(orderId, storedName, expiresAt);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.US_ASCII),
                signature.getBytes(StandardCharsets.US_ASCII));
    }

    private String sign(long orderId, String storedName, long expiresAt) {
        try {
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secret, HMAC_ALGORITHM));
            byte[] payload = (orderId + ":" + storedName + ":" + expiresAt)
                    .getBytes(StandardCharsets.UTF_8);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(payload));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Не удалось подписать ссылку на фото", e);
        }
    }
}
